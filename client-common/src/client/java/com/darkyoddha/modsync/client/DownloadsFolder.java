package com.darkyoddha.modsync.client;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds the folder(s) where the player's browser saves downloads. */
public final class DownloadsFolder {

    private DownloadsFolder() {
    }

    /** All existing candidate folders, most likely first. */
    public static Set<File> candidates() {
        Set<File> dirs = new LinkedHashSet<>();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        File home = new File(System.getProperty("user.home"));

        if (os.contains("win")) {
            File fromRegistry = windowsDownloadsFolder();
            if (fromRegistry != null) {
                dirs.add(fromRegistry);
            }
        } else if (!os.contains("mac")) {
            File fromXdg = xdgDownloadsFolder(home);
            if (fromXdg != null) {
                dirs.add(fromXdg);
            }
        }
        dirs.add(new File(home, "Downloads"));

        dirs.removeIf(d -> !d.isDirectory());
        return dirs;
    }

    /** The folder to show the player when they click "Open Downloads". */
    public static File primary() {
        Set<File> dirs = candidates();
        return dirs.isEmpty() ? new File(System.getProperty("user.home"), "Downloads") : dirs.iterator().next();
    }

    /** Linux: XDG_DOWNLOAD_DIR from ~/.config/user-dirs.dirs (handles translated folder names). */
    private static File xdgDownloadsFolder(File home) {
        try {
            String configHome = System.getenv("XDG_CONFIG_HOME");
            File config = configHome != null && !configHome.isEmpty()
                    ? new File(configHome, "user-dirs.dirs")
                    : new File(home, ".config/user-dirs.dirs");
            if (!config.isFile()) {
                return null;
            }
            for (String line : Files.readAllLines(config.toPath(), StandardCharsets.UTF_8)) {
                line = line.trim();
                if (line.startsWith("XDG_DOWNLOAD_DIR=")) {
                    String value = line.substring("XDG_DOWNLOAD_DIR=".length()).replace("\"", "");
                    value = value.replace("$HOME", home.getAbsolutePath());
                    return new File(value);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Windows: the Downloads known folder (it can be moved to another drive). */
    private static File windowsDownloadsFolder() {
        try {
            Process process = new ProcessBuilder("reg", "query",
                    "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\User Shell Folders",
                    "/v", "{374DE290-123F-4565-9164-39C4925E467B}").redirectErrorStream(true).start();
            List<String> lines;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                lines = reader.lines().toList();
            }
            process.waitFor(3, TimeUnit.SECONDS);
            for (String line : lines) {
                Matcher m = Pattern.compile("REG_(?:EXPAND_)?SZ\\s+(.+)$").matcher(line.trim());
                if (m.find()) {
                    return new File(expandWindowsVariables(m.group(1).trim()));
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String expandWindowsVariables(String path) {
        Matcher m = Pattern.compile("%([^%]+)%").matcher(path);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String value = System.getenv(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(value != null ? value : m.group(0)));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
