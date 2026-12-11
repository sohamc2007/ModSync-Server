package com.darkyoddha.modsync.client;

import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

public class UpdateChecker {

    private static final Logger LOGGER = LoggerFactory.getLogger("ModSync-UpdateChecker");
    private final String url;
    private final String currentPluginVersion;
    private String latestPluginVersion = null;
    private boolean updateAvailable = false;

    public UpdateChecker(String url) {
        this.url = url;
        this.currentPluginVersion = Platform.get()
                .mod("modsync")
                .map(mod -> mod.version())
                .orElse("2.0");
    }

    public boolean isUpdateIgnored() {
        File configFile = new File(Platform.get().configDir().toFile(), "modsync/updates.properties");
        if (!configFile.exists())
            return false;
        try (FileReader reader = new FileReader(configFile)) {
            Properties props = new Properties();
            props.load(reader);
            return Boolean.parseBoolean(props.getProperty("ignore_updates", "false"));
        } catch (Exception e) {
            return false;
        }
    }

    public void setIgnoreUpdates(boolean ignore) {
        File configDir = new File(Platform.get().configDir().toFile(), "modsync");
        if (!configDir.exists())
            configDir.mkdirs();
        File configFile = new File(configDir, "updates.properties");
        try (FileWriter writer = new FileWriter(configFile)) {
            Properties props = new Properties();
            props.setProperty("ignore_updates", String.valueOf(ignore));
            props.store(writer, "ModSync Update Preferences");
        } catch (Exception e) {
            LOGGER.error("Could not save update preferences: " + e.getMessage());
        }
    }

    public void check() {
        if (isUpdateIgnored()) {
            LOGGER.info("Update check skipped (User chose 'Don't ask again')");
            return;
        }
        new Thread(() -> {
            try {
                // Minecraft version from the mod loader
                String mcVersion = Platform.get()
                        .mod("minecraft")
                        .map(mod -> mod.version())
                        .orElse("1.21.1");

                URL versionsUrl = java.net.URI.create(url).toURL();
                HttpURLConnection connection = (HttpURLConnection) versionsUrl.openConnection();
                connection.setRequestProperty("User-Agent", "ModSync-Client-UpdateChecker");
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                connection.setUseCaches(false);
                connection.setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate");
                connection.setRequestProperty("Pragma", "no-cache");

                StringBuilder content = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        content.append(line);
                    }
                }

                Map<String, String> versionsMap = parseJsonString(content.toString());

                String latestVersion = null;
                for (String range : versionsMap.keySet()) {
                    if (isVersionInRange(mcVersion, range)) {
                        latestVersion = versionsMap.get(range);
                        break;
                    }
                }

                if (latestVersion == null) {
                    String majorPrefix = mcVersion.split("\\.")[0] + ".";
                    for (String range : versionsMap.keySet()) {
                        if (range.startsWith(majorPrefix)) {
                            latestVersion = versionsMap.get(range);
                            break;
                        }
                    }
                }

                LOGGER.info("Update Check Debug: MC={}, Current={}, Latest={}", mcVersion, currentPluginVersion,
                        latestVersion);

                if (latestVersion == null) {
                    LOGGER.warn("Could not find a recommended version for Minecraft {}.", mcVersion);
                    return;
                }

                if (isNewerVersion(latestVersion, currentPluginVersion)) {
                    this.latestPluginVersion = latestVersion;
                    this.updateAvailable = true;
                    LOGGER.info("A new version of ModSync Client is available! ({})", latestVersion);

                    // If we are currently on the title screen, show the update screen immediately
                    Minecraft client = Minecraft.getInstance();
                    client.execute(() -> {
                        if (ModClient.currentScreen() instanceof net.minecraft.client.gui.screens.TitleScreen
                                && !ModClient.hasShownUpdateScreen()) {
                            ModClient.setShownUpdateScreen(true);
                            client.setScreenAndShow(new UpdateScreen(this.latestPluginVersion, this));
                        }
                    });
                } else {
                    LOGGER.info("You are running the latest version of ModSync Client ({}).", currentPluginVersion);
                }

            } catch (Exception e) {
                LOGGER.error("Could not check for updates. Error: " + e.getMessage());
            }
        }, "ModSync-UpdateChecker").start();
    }

    public boolean isUpdateAvailable() {
        return this.updateAvailable;
    }

    public String getLatestPluginVersion() {
        return this.latestPluginVersion;
    }

    private Map<String, String> parseJsonString(String jsonString) {
        Map<String, String> map = new HashMap<>();
        String content = jsonString.trim();
        if (content.startsWith("{") && content.endsWith("}")) {
            content = content.substring(1, content.length() - 1);
        }
        String[] pairs = content.split(",");
        for (String pair : pairs) {
            String[] keyValue = pair.trim().split(":");
            if (keyValue.length == 2) {
                String key = keyValue[0].trim().replace("\"", "");
                String value = keyValue[1].trim().replace("\"", "");
                map.put(key, value);
            }
        }
        return map;
    }

    private boolean isVersionInRange(String version, String range) {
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

    private boolean isNewerVersion(String newVersionString, String currentVersionString) {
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
