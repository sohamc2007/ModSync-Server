package com.ModSync;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Finds a download page for every jar in the required-mods folder.
 *
 * Order of precedence for each mod:
 * 1. A link in config.yml under "required-mod-links" (keyed by mod id or jar
 *    file name). Needed for mods that are only on CurseForge.
 * 2. Modrinth, looked up by the jar's SHA-512. This gives the exact version
 *    page for that file. Results are cached in modrinth-cache.yml.
 *
 * The server never sends mod files to clients; it only sends these links plus
 * the jar's SHA-512 so the client can verify what the player downloaded.
 */
public class ModrinthResolver {

    public static final class ModLink {
        public final String url;
        public final String title;

        ModLink(String url, String title) {
            this.url = url;
            this.title = title;
        }
    }

    private static final String API = "https://api.modrinth.com/v2";

    private final JavaPlugin plugin;
    private final File cacheFile;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    /** Links by {@link #key}: one per required jar (a mod can have a Fabric and a NeoForge jar) */
    private final Map<String, ModLink> linksByModId = new ConcurrentHashMap<>();
    private final AtomicInteger generation = new AtomicInteger();

    public ModrinthResolver(JavaPlugin plugin) {
        this.plugin = plugin;
        this.cacheFile = new File(plugin.getDataFolder(), "modrinth-cache.yml");
    }

    /** Returns the download page for a required mod jar, or null if none is known (yet). */
    public ModLink getLink(IntegrityManager.ModIntegrityInfo mod) {
        return linksByModId.get(key(mod));
    }

    private static String key(IntegrityManager.ModIntegrityInfo mod) {
        return mod.modId + "@" + mod.loader;
    }

    /** Re-resolves links for the given required mods. Runs off the main thread. */
    public void resolve(List<IntegrityManager.ModIntegrityInfo> mods) {
        int myGeneration = generation.incrementAndGet();
        linksByModId.clear();
        if (mods.isEmpty()) {
            return;
        }

        // config.yml links are applied immediately (no network needed)
        Map<String, String> configLinks = readConfigLinks();
        List<IntegrityManager.ModIntegrityInfo> needLookup = new ArrayList<>();
        for (IntegrityManager.ModIntegrityInfo mod : mods) {
            String url = configLinks.get(mod.modId);
            if (url == null && mod.file != null) {
                url = configLinks.get(mod.file.getName());
            }
            if (url != null) {
                linksByModId.put(key(mod), new ModLink(url, mod.modId));
            } else if (mod.sha512 != null) {
                needLookup.add(mod);
            }
        }
        if (needLookup.isEmpty()) {
            return;
        }

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> lookUpOnModrinth(needLookup, myGeneration));
    }

    private Map<String, String> readConfigLinks() {
        Map<String, String> links = new HashMap<>();
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("required-mod-links");
        if (section == null) {
            return links;
        }
        for (String key : section.getKeys(false)) {
            String url = section.getString(key, "").trim();
            if (url.isEmpty()) {
                continue;
            }
            if (!LinkPolicy.isAllowed(url)) {
                plugin.getLogger().warning("Ignoring required-mod-links." + key + ": only https://modrinth.com/ and "
                        + "https://www.curseforge.com/minecraft/ links are allowed (got: " + url + ")");
                continue;
            }
            links.put(key, url);
        }
        return links;
    }

    private synchronized void lookUpOnModrinth(List<IntegrityManager.ModIntegrityInfo> mods, int myGeneration) {
        YamlConfiguration cache = YamlConfiguration.loadConfiguration(cacheFile);
        Map<String, IntegrityManager.ModIntegrityInfo> uncached = new HashMap<>();

        for (IntegrityManager.ModIntegrityInfo mod : mods) {
            String url = cache.getString(mod.sha512 + ".url");
            if (url != null && LinkPolicy.isAllowed(url)) {
                publish(myGeneration, key(mod), new ModLink(url, cache.getString(mod.sha512 + ".title", mod.modId)));
            } else {
                uncached.put(mod.sha512, mod);
            }
        }
        if (uncached.isEmpty()) {
            return;
        }

        try {
            // 1. hash -> version (one request for all jars)
            JsonObject body = new JsonObject();
            JsonArray hashes = new JsonArray();
            uncached.keySet().forEach(hashes::add);
            body.add("hashes", hashes);
            body.addProperty("algorithm", "sha512");
            JsonObject versions = JsonParser.parseString(post(API + "/version_files", body.toString()))
                    .getAsJsonObject();

            Map<String, String> versionIdByHash = new HashMap<>();
            Map<String, String> projectIdByHash = new HashMap<>();
            Set<String> projectIds = new LinkedHashSet<>();
            for (Map.Entry<String, JsonElement> e : versions.entrySet()) {
                JsonObject v = e.getValue().getAsJsonObject();
                versionIdByHash.put(e.getKey(), v.get("id").getAsString());
                projectIdByHash.put(e.getKey(), v.get("project_id").getAsString());
                projectIds.add(v.get("project_id").getAsString());
            }

            // 2. project id -> slug, type, title (one request for all projects)
            Map<String, JsonObject> projects = new HashMap<>();
            if (!projectIds.isEmpty()) {
                JsonArray ids = new JsonArray();
                projectIds.forEach(ids::add);
                String query = URLEncoder.encode(ids.toString(), StandardCharsets.UTF_8);
                for (JsonElement p : JsonParser.parseString(get(API + "/projects?ids=" + query)).getAsJsonArray()) {
                    JsonObject project = p.getAsJsonObject();
                    projects.put(project.get("id").getAsString(), project);
                }
            }

            // 3. build the exact version page URL
            for (Map.Entry<String, IntegrityManager.ModIntegrityInfo> e : uncached.entrySet()) {
                String hash = e.getKey();
                IntegrityManager.ModIntegrityInfo mod = e.getValue();
                JsonObject project = projects.get(projectIdByHash.get(hash));
                if (project == null) {
                    plugin.getLogger().warning("Required mod '" + mod.modId + "' (" + mod.file.getName()
                            + ") was not found on Modrinth. Add its CurseForge link to config.yml under "
                            + "required-mod-links, or players will have to install it manually.");
                    continue;
                }
                String url = "https://modrinth.com/" + project.get("project_type").getAsString() + "/"
                        + project.get("slug").getAsString() + "/version/" + versionIdByHash.get(hash);
                String title = project.get("title").getAsString();
                if (!LinkPolicy.isAllowed(url)) {
                    continue;
                }
                cache.set(hash + ".url", url);
                cache.set(hash + ".title", title);
                publish(myGeneration, key(mod), new ModLink(url, title));
                plugin.getLogger().info("Required mod '" + mod.modId + "' -> " + url);
            }
            cache.save(cacheFile);
        } catch (Exception e) {
            plugin.getLogger().warning("Could not look up required mods on Modrinth: " + e.getMessage()
                    + ". Players will see these mods without a download link until the next /modsync reload.");
        }
    }

    private void publish(int myGeneration, String key, ModLink link) {
        // Ignore results from an older resolve() if /modsync reload ran in between
        if (generation.get() == myGeneration) {
            linksByModId.put(key, link);
        }
    }

    private String userAgent() {
        return "dark-yoddha/ModSync/" + plugin.getDescription().getVersion() + " (https://modrinth.com/plugin/mod-sync)";
    }

    private String get(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("User-Agent", userAgent()).GET().build();
        return send(request);
    }

    private String post(String url, String json) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("User-Agent", userAgent()).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build();
        return send(request);
    }

    private String send(HttpRequest request) throws Exception {
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + response.statusCode() + " from " + request.uri().getHost());
        }
        return response.body();
    }
}
