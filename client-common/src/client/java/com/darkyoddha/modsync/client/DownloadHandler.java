package com.darkyoddha.modsync.client;

import net.minecraft.client.Minecraft;
import com.darkyoddha.modsync.networking.DownloadPayload;
import net.minecraft.network.chat.Component;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Receives a local copy of a file an admin/moderator requested with
 * "/modsync dump" or "/modsync screenshot" (saved to ModSyncDownloads/).
 *
 * Safety rules, because the data comes from the server:
 * - only accepted if this client sent such a command recently (AdminRequestTracker)
 * - the file name is reduced to a plain name; anything with a path, ".." or
 *   reserved characters is refused, so nothing can be written outside ModSyncDownloads
 * - existing files are never overwritten or deleted
 * - the server can't send more bytes than it announced, and at most 1 GiB
 */
public class DownloadHandler {

    private static final long MAX_FILE_BYTES = 1024L * 1024L * 1024L;
    private static final Pattern WINDOWS_RESERVED = Pattern.compile("^(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?$");

    private static final Map<String, DownloadSession> activeDownloads = new HashMap<>();

    /** A modsync:download payload from the server (any thread). */
    public static void onPayload(DownloadPayload payload) {
        String data = payload.data();
        String[] parts = data.split("\\|");
        String command = parts[0];

        Minecraft.getInstance().execute(() -> {
            if (command.equals("DOWNLOAD_START") && parts.length >= 2) {
                long size;
                try {
                    size = parts.length > 2 ? Long.parseLong(parts[2]) : -1;
                } catch (NumberFormatException e) {
                    return;
                }
                handleStart(parts[1], size, Minecraft.getInstance().player);
            } else if (command.equals("DOWNLOAD_DATA") && parts.length >= 3) {
                handleData(parts[1], parts[2]);
            } else if (command.equals("DOWNLOAD_END") && parts.length >= 2) {
                handleEnd(parts[1], Minecraft.getInstance().player);
            }
        });
    }

    private static File downloadDir() {
        return new File(Platform.get().gameDir().toFile(), "ModSyncDownloads");
    }

    private static void handleStart(String fileName, long size, net.minecraft.client.player.LocalPlayer player) {
        if (!AdminRequestTracker.consume()) {
            System.out.println("[ModSync] Ignored a file copy from the server: you did not request one.");
            return;
        }
        String safeName = safeFileName(fileName);
        if (safeName == null || size < 0 || size > MAX_FILE_BYTES || activeDownloads.containsKey(fileName)) {
            System.out.println("[ModSync] Refused file copy with an invalid name or size: " + fileName);
            return;
        }

        File dir = downloadDir();
        dir.mkdirs();
        File target = uniqueFile(dir, safeName);
        Path dirPath = dir.toPath().toAbsolutePath().normalize();
        if (!target.toPath().toAbsolutePath().normalize().getParent().equals(dirPath)) {
            return; // defence in depth: never write outside ModSyncDownloads
        }

        try {
            if (!target.createNewFile()) {
                return;
            }
            activeDownloads.put(fileName, new DownloadSession(target, size));
            if (player != null) {
                player.sendSystemMessage(Component.literal("§6[ModSync] Receiving local copy: §f" + target.getName()));
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static void handleData(String fileName, String base64Data) {
        DownloadSession session = activeDownloads.get(fileName);
        if (session == null) {
            return;
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(base64Data);
            if (session.written + bytes.length > session.expectedSize) {
                abort(fileName, session, "server sent more data than announced");
                return;
            }
            try (FileOutputStream fos = new FileOutputStream(session.file, true)) {
                fos.write(bytes);
            }
            session.written += bytes.length;
        } catch (Exception e) {
            abort(fileName, session, e.getMessage());
        }
    }

    private static void handleEnd(String fileName, net.minecraft.client.player.LocalPlayer player) {
        DownloadSession session = activeDownloads.remove(fileName);
        if (session != null && player != null) {
            player.sendSystemMessage(
                    Component.literal("§6[ModSync] Local copy saved to ModSyncDownloads/§f" + session.file.getName()));
            ModClient.openPath(downloadDir().toPath());
        }
    }

    private static void abort(String fileName, DownloadSession session, String reason) {
        activeDownloads.remove(fileName);
        session.file.delete();
        System.out.println("[ModSync] Aborted file copy " + session.file.getName() + ": " + reason);
    }

    /** Returns a plain file name, or null if the name is unsafe. */
    static String safeFileName(String name) {
        if (name == null) {
            return null;
        }
        name = name.trim();
        if (name.isEmpty() || name.length() > 128 || name.startsWith(".") || name.endsWith(".")) {
            return null;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 32 || c == 127 || "/\\:*?\"<>|".indexOf(c) >= 0) {
                return null;
            }
        }
        if (WINDOWS_RESERVED.matcher(name.toLowerCase(Locale.ROOT)).matches()) {
            return null;
        }
        return name;
    }

    /** "file.jar" -> "file (1).jar" etc. if the name is taken. */
    private static File uniqueFile(File dir, String name) {
        File candidate = new File(dir, name);
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; candidate.exists(); i++) {
            candidate = new File(dir, base + " (" + i + ")" + ext);
        }
        return candidate;
    }

    private static class DownloadSession {
        final File file;
        final long expectedSize;
        long written = 0;

        DownloadSession(File file, long expectedSize) {
            this.file = file;
            this.expectedSize = expectedSize;
        }
    }
}
