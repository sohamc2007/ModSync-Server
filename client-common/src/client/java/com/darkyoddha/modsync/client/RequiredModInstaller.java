package com.darkyoddha.modsync.client;


import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Watches the Downloads folder while the player downloads required mods in
 * their browser. A downloaded .jar is moved into the mods folder only if its
 * SHA-512 matches the jar the server has in its required-mods folder, so a
 * wrong version, a renamed file or a malicious file is never installed.
 */
public class RequiredModInstaller {

    private static final long POLL_MS = 1000;
    private static final long TIMEOUT_MS = 30 * 60 * 1000L; // stop watching after 30 minutes

    private final List<AdjustModsScreen.MissingMod> mods;
    private final Consumer<String> onMessage;
    private final Runnable onChange;
    private final long startedAt = System.currentTimeMillis();
    private final Set<String> checkedFiles = new HashSet<>();
    private volatile boolean running = false;
    private Thread thread;

    public RequiredModInstaller(List<AdjustModsScreen.MissingMod> mods, Consumer<String> onMessage,
            Runnable onChange) {
        this.mods = mods;
        this.onMessage = onMessage;
        this.onChange = onChange;
    }

    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        thread = new Thread(this::run, "ModSync-DownloadWatcher");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
    }

    public boolean isRunning() {
        return running;
    }

    private void run() {
        while (running && System.currentTimeMillis() - startedAt < TIMEOUT_MS) {
            try {
                scanOnce();
            } catch (Exception e) {
                e.printStackTrace();
            }
            if (allInstalled()) {
                break;
            }
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                break;
            }
        }
        running = false;
        onChange.run();
    }

    private boolean allInstalled() {
        for (AdjustModsScreen.MissingMod mod : mods) {
            if (mod.canAutoInstall() && !mod.installed) {
                return false;
            }
        }
        return true;
    }

    private void scanOnce() throws Exception {
        for (File dir : DownloadsFolder.candidates()) {
            File[] files = dir.listFiles();
            if (files == null) {
                continue;
            }
            for (File file : files) {
                if (!file.isFile() || !file.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                    continue;
                }
                // Skip files that are still being written (browsers grow the file while downloading)
                if (System.currentTimeMillis() - file.lastModified() < 1500) {
                    continue;
                }
                String key = file.getAbsolutePath() + "|" + file.length() + "|" + file.lastModified();
                if (!checkedFiles.add(key)) {
                    continue;
                }

                String hash = sha512(file);
                AdjustModsScreen.MissingMod match = null;
                for (AdjustModsScreen.MissingMod mod : mods) {
                    if (!mod.installed && mod.canAutoInstall() && mod.sha512.equalsIgnoreCase(hash)) {
                        match = mod;
                        break;
                    }
                }

                if (match != null) {
                    install(match, file);
                } else if (file.lastModified() >= startedAt) {
                    // Downloaded after the screen opened but matches no required mod
                    onMessage.accept("§c'" + file.getName() + "' is not the version this server needs. "
                            + "Download the exact file from the linked page.");
                    onChange.run();
                }
            }
        }
    }

    private void install(AdjustModsScreen.MissingMod mod, File downloaded) {
        try {
            Path modsDir = Platform.get().gameDir().resolve("mods");
            Files.createDirectories(modsDir);

            // Move any other installed version of this mod out of the way (same mod id twice crashes Fabric)
            AdjustModsScreen.disableInstalledJar(mod.modId);

            String name = downloaded.getName();
            Path target = modsDir.resolve(name);
            if (Files.exists(target)) {
                if (sha512(target.toFile()).equalsIgnoreCase(mod.sha512)) {
                    Files.delete(downloaded.toPath()); // identical copy already in mods
                    markInstalled(mod, name);
                    return;
                }
                String base = name.substring(0, name.length() - 4);
                target = modsDir.resolve(base + "-modsync.jar");
            }
            Files.move(downloaded.toPath(), target, StandardCopyOption.REPLACE_EXISTING);
            markInstalled(mod, target.getFileName().toString());
        } catch (Exception e) {
            mod.status = "§cCould not move " + downloaded.getName() + ": " + e.getMessage();
            onChange.run();
        }
    }

    private void markInstalled(AdjustModsScreen.MissingMod mod, String fileName) {
        mod.installed = true;
        mod.status = "§aInstalled (" + fileName + ")";
        onMessage.accept("§aInstalled " + mod.title + ".");
        onChange.run();
    }

    static String sha512(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-512");
        try (InputStream in = Files.newInputStream(file.toPath())) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }
}
