package com.ModSync;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;

public class UpdateChecker {

    private final JavaPlugin plugin;
    private final String url;
    private final String currentPluginVersion;
    private String latestPluginVersion = null; // Stores the latest version from the web
    private boolean updateAvailable = false; // Flag to indicate if an update is available

    public UpdateChecker(JavaPlugin plugin, String url) {
        this.plugin = plugin;
        this.url = url;
        // Get the current plugin version from the plugin.yml file
        this.currentPluginVersion = plugin.getDescription().getVersion();
    }

    private Map<String, String> compatibilityMap = new HashMap<>();

    public void check() {
        // Run the check on a new thread to avoid blocking the server
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                // Get the server's version string (e.g., "1.20.4" or "26.3")
                // "26.3-R0.1-SNAPSHOT" on Spigot, "26.3.build.242-stable" on Paper
                String serverVersion = Bukkit.getBukkitVersion().split("-")[0];
                if (serverVersion.contains(".build.")) {
                    serverVersion = serverVersion.split("\\.build\\.")[0];
                }

                // Create a connection to the URL
                URL versionsUrl = java.net.URI.create(url).toURL();
                HttpURLConnection connection = (HttpURLConnection) versionsUrl.openConnection();
                connection.setRequestProperty("User-Agent", "ModSync-UpdateChecker");
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                connection.setUseCaches(false);
                connection.setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate");
                connection.setRequestProperty("Pragma", "no-cache");

                // Read the file content into a String
                StringBuilder content = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        content.append(line);
                    }
                }

                // Parse the multi-block JSON manually
                parseMultiBlockJson(content.toString());

                // Update Check Logic (matching server version against ranges)
                String latestVersion = getLatestVersionForServer(serverVersion);

                if (latestVersion == null) {
                    plugin.getLogger().log(Level.WARNING, "Could not find a recommended version for Minecraft {0}.",
                            serverVersion);
                    return;
                }

                // Compare versions to see if an update is available
                if (isNewerVersion(latestVersion, currentPluginVersion)) {
                    this.latestPluginVersion = latestVersion;
                    this.updateAvailable = true;
                    plugin.getLogger().log(Level.INFO, "A new version of ModSync is available! ({0})", latestVersion);
                } else {
                    plugin.getLogger().log(Level.INFO, "You are running the latest version of ModSync ({0}).",
                            currentPluginVersion);
                }

            } catch (Exception e) {
                plugin.getLogger().log(Level.SEVERE, "Could not check for updates. Error: " + e.getMessage());
            }
        });
    }

    public boolean isUpdateAvailable() {
        return this.updateAvailable;
    }

    public String getLatestPluginVersion() {
        return this.latestPluginVersion;
    }

    public String getCompatibleModVersions(String pluginVersion) {
        // Try exact match first
        if (compatibilityMap.containsKey(pluginVersion)) {
            return compatibilityMap.get(pluginVersion);
        }
        // Try range match (e.g. key is "2.0-2.1")
        for (String range : compatibilityMap.keySet()) {
            if (isVersionInRange(pluginVersion, range)) {
                return compatibilityMap.get(range);
            }
        }
        return null;
    }

    private String getLatestVersionForServer(String serverVersion) {
        // We iterate through all keys to find a matching MC version range
        for (String range : compatibilityMap.keySet()) {
            if (range.contains(".") && isVersionInRange(serverVersion, range)) {
                return compatibilityMap.get(range);
            }
        }
        // Fallback: match by major prefix (e.g. "26." for 26.x)
        String majorPrefix = serverVersion.split("\\.")[0] + ".";
        for (String range : compatibilityMap.keySet()) {
            if (range.startsWith(majorPrefix)) {
                return compatibilityMap.get(range);
            }
        }
        return null;
    }

    private void parseMultiBlockJson(String json) {
        compatibilityMap.clear();
        String cleanedJson = json.replaceAll("\\s+", ""); // Remove all whitespace/newlines
        String[] blocks = cleanedJson.split("\\}\\{"); // Split contiguous objects
        for (String block : blocks) {
            Map<String, String> blockMap = parseJsonString(block);
            compatibilityMap.putAll(blockMap);
        }
    }

    private Map<String, String> parseJsonString(String jsonString) {
        Map<String, String> map = new HashMap<>();
        String content = jsonString.trim();
        if (content.startsWith("{") && content.endsWith("}")) {
            content = content.substring(1, content.length() - 1);
        } else {
            if (content.startsWith("{")) content = content.substring(1);
            if (content.endsWith("}")) content = content.substring(0, content.length() - 1);
        }

        String[] pairs = content.split(",");
        for (String pair : pairs) {
            String[] keyValue = pair.split(":");
            if (keyValue.length == 2) {
                String key = keyValue[0].replace("\"", "");
                String value = keyValue[1].replace("\"", "");
                map.put(key, value);
            }
        }
        return map;
    }

    /**
     * Checks if a given version string is within a specified range string.
     *
     * @param version The version string to check (e.g., "1.21.1").
     * @param range   The range string (e.g., "1.21-1.21.4").
     * @return true if the version is within the range, false otherwise.
     */
    public boolean isVersionInRange(String version, String range) {
        // Handle wildcard/prefix match (e.g., "26.+", "26.*", "2.6.x")
        if (range.endsWith(".+") || range.endsWith(".*") || range.endsWith(".x")) {
            String prefix = range.substring(0, range.length() - 2);
            return isPrefixMatch(version, prefix);
        }

        // Handle plus sign/greater than or equal to (e.g., "3.0+", "1.21.0+")
        if (range.endsWith("+")) {
            String minVersion = range.substring(0, range.length() - 1);
            return isPrefixMatch(version, minVersion) || !isNewerVersion(minVersion, version);
        }

        // Handle single version ranges (e.g., "1.21")
        if (!range.contains("-")) {
            return version.equalsIgnoreCase(range);
        }

        String[] parts = range.split("-");
        if (parts.length != 2) {
            return false;
        }

        String minVersion = parts[0];
        String maxVersion = parts[1];

        return !isNewerVersion(minVersion, version) && !isNewerVersion(version, maxVersion);
    }

    private boolean isPrefixMatch(String version, String prefix) {
        String[] versionParts = version.split("\\.");
        String[] prefixParts = prefix.split("\\.");
        if (versionParts.length < prefixParts.length) {
            return false;
        }
        for (int i = 0; i < prefixParts.length; i++) {
            String vPartStr = versionParts[i].replaceAll("[^0-9]", "");
            String pPartStr = prefixParts[i].replaceAll("[^0-9]", "");
            if (vPartStr.isEmpty() || pPartStr.isEmpty()) {
                if (!versionParts[i].equalsIgnoreCase(prefixParts[i])) {
                    return false;
                }
            } else {
                try {
                    if (Integer.parseInt(vPartStr) != Integer.parseInt(pPartStr)) {
                        return false;
                    }
                } catch (NumberFormatException e) {
                    if (!versionParts[i].equalsIgnoreCase(prefixParts[i])) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * Compares two version strings (e.g., "1.2.0" and "1.1.5") numerically.
     *
     * @param newVersionString     The version string to check against.
     * @param currentVersionString The current version string.
     * @return true if the new version is greater, false otherwise.
     */
    private boolean isNewerVersion(String newVersionString, String currentVersionString) {
        // Split versions by the dot
        String[] newParts = newVersionString.split("\\.");
        String[] currentParts = currentVersionString.split("\\.");

        int length = Math.max(newParts.length, currentParts.length);
        for (int i = 0; i < length; i++) {
            int newPart = 0;
            try {
                newPart = (i < newParts.length) ? Integer.parseInt(newParts[i].replaceAll("[^0-9]", "")) : 0;
            } catch (NumberFormatException ignored) {
            }

            int currentPart = 0;
            try {
                currentPart = (i < currentParts.length) ? Integer.parseInt(currentParts[i].replaceAll("[^0-9]", ""))
                        : 0;
            } catch (NumberFormatException ignored) {
            }

            if (newPart > currentPart) {
                return true;
            } else if (newPart < currentPart) {
                return false;
            }
        }
        return false;
    }
}
