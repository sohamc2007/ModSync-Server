package com.darkyoddha.modsync.client;

import com.darkyoddha.modsync.networking.UploadPayload;
import net.minecraft.client.Minecraft;
import java.io.File;
import java.io.FileInputStream;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public class DumpHandler {

    private static final Map<String, File> pendingFiles = new HashMap<>();

    /** A modsync:upload payload from the server (any thread). */
    public static void onPayload(UploadPayload payload) {
        String data = payload.data();
        // REQUEST|<Type>|<ID>
        if (data.startsWith("REQUEST|")) {
            String[] parts = data.split("\\|");
            if (parts.length >= 3) {
                String type = parts[1];
                String id = parts[2];
                Minecraft.getInstance().execute(() -> handleRequest(type, id));
            }
        } else if (data.startsWith("PROCEED|")) {
            String fileName = data.substring("PROCEED|".length());
            Minecraft.getInstance().execute(() -> {
                File file = pendingFiles.remove(fileName);
                if (file != null) {
                    uploadFile(file);
                }
            });
        }
    }

    private static void handleRequest(String type, String id) {
        if (!ModClient.hasConsent()) {
            System.out.println("[ModSync] Ignored a " + type + " request: privacy notice not accepted for this server.");
            return;
        }
        File targetFile = null;

        if (type.equals("MOD")) {
            System.out.println("[ModSync] Debug: Searching for MOD ID=" + id);

            // 1. Try by Mod ID
            Optional<Platform.ModInfo> mod = Platform.get().mod(id);
            if (mod.isPresent()) {
                try {
                    String originPath = mod.get().path().toString();
                    System.out.println("[ModSync] Debug: Found by ID. Path=" + originPath);
                    targetFile = new File(originPath);
                    if (!originPath.toLowerCase().endsWith(".jar")) {
                        targetFile = null; // only mod jars, never folders or other files
                    }
                } catch (Exception e) {
                    System.out.println("[ModSync] Debug: Error extracting path from ID match: " + e.getMessage());
                }
            }

            // 2. Fallback: Search by Filename (if ID match failed or file missing)
            if (targetFile == null || !targetFile.exists()) {
                System.out.println("[ModSync] Debug: ID match failed/missing. Searching all mods by filename: " + id);
                for (Platform.ModInfo mc : Platform.get().mods()) {
                    try {
                        if (mc.paths().isEmpty())
                            continue;
                        String p = mc.path().toString();
                        File f = new File(p);
                        String fName = f.getName();

                        if (fName.equalsIgnoreCase(id) || fName.equalsIgnoreCase(id + ".jar")) {
                            targetFile = f;
                            System.out.println("[ModSync] Debug: Found by Filename! " + fName);
                            break;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        } else if (type.equals("PACK")) {
            // Decode Pack ID: Reverse the safe encoding
            String idVal = ModClient.getLegacyInstanceID();
            String salt = idVal.length() >= 5 ? idVal.substring(0, 5) : idVal;

            String filename = decodeFilename(id, salt);
            File packDir = new File(Minecraft.getInstance().gameDirectory, "resourcepacks");

            // Only ever pick a file that is directly inside resourcepacks/, matched by exact name.
            // (Resolving the server's text as a path would let a server read any file via "../")
            File[] files = packDir.listFiles();
            if (files != null) {
                String wanted = stripColor(filename);
                for (File f : files) {
                    String name = f.getName();
                    String clean = stripColor(name);
                    if (name.equals(filename) || name.equals(filename + ".zip") || name.equals(id)
                            || name.equals(id + ".zip") || clean.equalsIgnoreCase(wanted)
                            || clean.equalsIgnoreCase(wanted + ".zip")) {
                        targetFile = f;
                        break;
                    }
                }
            }
        } else if (type.equals("SCREENSHOT")) {
            ScreenshotHandler.takeScreenshot();
            return;
        }

        if (targetFile != null && targetFile.exists()) {
            if (targetFile.isFile()) {
                String fileName = targetFile.getName();
                long size = targetFile.length();
                pendingFiles.put(fileName, targetFile);
                send("PRE_UPLOAD|" + fileName + "|" + size);
            } else if (targetFile.isDirectory()) {
                String msg = "Cannot dump '" + id
                        + "' because it is a Directory (likely running in Dev Environment).";
                System.out.println("[ModSync] " + msg);
                System.out.println("[ModSync] Path: " + targetFile.getAbsolutePath());
                sendError(msg);
            }
        } else {
            String msg = "Could not locate file for dump: " + type + " " + id;
            System.out.println("[ModSync] " + msg);
            sendError(msg);
        }
    }

    public static void uploadFile(File file) {
        uploadFile(file, false);
    }

    /** @param deleteAfter delete the file once sent (used for temporary screenshot files) */
    public static void uploadFile(File file, boolean deleteAfter) {
        new Thread(() -> {
            try {
                // 1. START|<FileName>|<Size>
                long fileSize = file.length();
                String startMsg = "START|" + file.getName() + "|" + fileSize;
                send(startMsg);

                // 2. DATA (Chunks)
                // Max payload 32KB safe limit. Base64 expands 4/3.
                // So safe input chunk is ~20KB.
                int bufferSize = 20 * 1024;
                byte[] buffer = new byte[bufferSize];

                try (FileInputStream fis = new FileInputStream(file)) {
                    int bytesRead;
                    int chunkIndex = 0;
                    while ((bytesRead = fis.read(buffer)) != -1) {
                        byte[] actualBytes = Arrays.copyOf(buffer, bytesRead);
                        String base64 = Base64.getEncoder().encodeToString(actualBytes);
                        // DATA|<Ind>|<Base64>
                        send("DATA|" + chunkIndex + "|" + base64);
                        chunkIndex++;
                        Thread.sleep(50); // Rate limit to prevent overflow
                    }
                }

                // 3. END
                send("END");
                System.out.println("[ModSync] Uploaded " + file.getName());

            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                if (deleteAfter) {
                    file.delete();
                }
            }
        }).start();
    }

    private static void send(String msg) {
        if (Platform.canSendPayload(UploadPayload.TYPE)) {
            Platform.sendPayload(new UploadPayload(msg));
        }
    }

    private static void sendError(String reason) {
        send("ERROR|" + reason);
    }

    private static String stripColor(String input) {
        return input.replaceAll("(?i)\\u00A7[0-9A-FK-OR]", "");
    }

    private static String decodeFilename(String encoded, String salt) {
        try {
            return java.net.URLDecoder.decode(encoded, java.nio.charset.StandardCharsets.UTF_8.toString());
        } catch (Exception e) {
            // Legacy fallback for old _S_ and _H_ formats
            String decoded = encoded;
            decoded = decoded.replace("_S" + salt + "_", "§");
            decoded = decoded.replace("_H" + salt + "_", "#");
            return decoded;
        }
    }
}
