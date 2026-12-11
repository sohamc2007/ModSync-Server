package com.ModSync;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.command.CommandSender;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class FileTransferManager implements PluginMessageListener {

    private final JavaPlugin plugin;
    private final DataManager dataManager;
    private final ModSyncLogger modSyncLogger;
    private final Map<UUID, UploadSession> sessions = new HashMap<>();
    private final Map<UUID, RequestMeta> pendingRequests = new HashMap<>();
    private final java.util.Set<UUID> forcedRequests = new java.util.HashSet<>();

    public FileTransferManager(JavaPlugin plugin, DataManager dataManager, ModSyncLogger modSyncLogger) {
        this.plugin = plugin;
        this.dataManager = dataManager;
        this.modSyncLogger = modSyncLogger;
    }

    public void requestFile(Player player, String type, String id, CommandSender requestor, boolean force) {
        // REQUEST|<Type>|<ID>
        String message = "REQUEST|" + type + "|" + id;
        sendPluginMessage(player, message);
        plugin.getLogger().info("Requested dump of " + type + ":" + id + " from " + player.getName());
        pendingRequests.put(player.getUniqueId(), new RequestMeta(requestor, type, id));
        if (force) {
            forcedRequests.add(player.getUniqueId());
        }
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!channel.equals("modsync:upload"))
            return;

        try (java.io.ByteArrayInputStream bais = new java.io.ByteArrayInputStream(message);
                java.io.DataInputStream dis = new java.io.DataInputStream(bais)) {

            String data = readString(dis);

            String[] parts = data.split("\\|");
            String command = parts[0];

            if (command.equals("PRE_UPLOAD")) {
                // PRE_UPLOAD|<FileName>|<Size>
                if (parts.length < 3) {
                    return;
                }
                String fileName = parts[1];
                long size = Long.parseLong(parts[2]);

                RequestMeta meta = pendingRequests.get(player.getUniqueId());
                if (meta == null || !isSafeFileName(fileName) || size < 0 || size > MAX_UPLOAD_BYTES) {
                    return;
                }

                CommandSender admin = meta.admin;
                if (forcedRequests.remove(player.getUniqueId())) {
                    // Admin already confirmed this large file
                    meta.approve(fileName, size);
                    sendPluginMessage(player, "PROCEED|" + fileName);
                    return;
                }

                int thresholdMB = plugin.getConfig().getInt("download-size-threshold-mb", 10);
                long thresholdBytes = thresholdMB * 1024L * 1024L;

                if (size <= thresholdBytes) {
                    // Small enough, proceed immediately
                    meta.approve(fileName, size);
                    sendPluginMessage(player, "PROCEED|" + fileName);
                } else {
                    // Too large, ask for confirmation
                    double sizeMB = size / (1024.0 * 1024.0);
                    admin.sendMessage(ChatColor.RED + "[ModSync] " + ChatColor.BOLD + "WARNING" + ChatColor.YELLOW
                            + ": Target file '" + ChatColor.WHITE + fileName
                            + ChatColor.RED + "' is " + ChatColor.BOLD + String.format("%.2f", sizeMB) + " MB"
                            + ChatColor.RESET + ChatColor.YELLOW + ".");
                    admin.sendMessage(ChatColor.YELLOW + "This large download could cause network lag on the server.");

                    if (admin instanceof Player) {
                        TextComponent confirm = new TextComponent("[CLICK HERE TO CONFIRM DOWNLOAD]");
                        confirm.setColor(net.md_5.bungee.api.ChatColor.RED);
                        confirm.setBold(true);
                        confirm.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                                "/modsync dump " + player.getName() + " " + meta.type.toLowerCase() + " " + meta.id + " confirm"));
                        confirm.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                new ComponentBuilder("Click to start download regardless of lag warning").create()));

                        ((Player) admin).spigot().sendMessage(confirm);
                    } else {
                        admin.sendMessage(ChatColor.RED + "Run '/modsync dump " + player.getName() + " "
                                + meta.type.toLowerCase() + " " + meta.id + " confirm' to proceed.");
                    }
                }

            } else if (command.equals("START")) {
                // START|<FileName>|<Size>
                if (parts.length < 3) {
                    return;
                }
                String fileName = parts[1];
                long size = Long.parseLong(parts[2]);

                // ANTI-EXPLOIT: Path Traversal Prevention (also blocks overwriting audit.log)
                if (!isSafeFileName(fileName)) {
                    plugin.getLogger().severe("SECURITY ALERT: " + player.getName()
                            + " sent an invalid upload file name: " + fileName);
                    player.kickPlayer("§cSecurity Violation: Invalid file name.");
                    return;
                }

                // ANTI-EXPLOIT: Must be explicitly requested by an admin, and match what was approved
                RequestMeta meta = pendingRequests.get(player.getUniqueId());
                if (meta == null) {
                    plugin.getLogger().warning("SECURITY ALERT: " + player.getName()
                            + " attempted to upload a file without an admin request!");
                    return;
                }
                boolean screenshot = meta.type.equals("SCREENSHOT") && fileName.startsWith("modsync_capture_")
                        && fileName.endsWith(".png") && size >= 0;
                if (screenshot && size > MAX_SCREENSHOT_BYTES) {
                    // A game screenshot is a few MB; much more suggests the file is not what it claims to be
                    pendingRequests.remove(player.getUniqueId());
                    flagLargeScreenshot(player, meta.admin, size);
                    return;
                }
                boolean approved = fileName.equals(meta.approvedName) && size == meta.approvedSize;
                if (!screenshot && !approved) {
                    plugin.getLogger().warning("SECURITY ALERT: " + player.getName()
                            + " tried to upload a file that was not approved: " + fileName + " (" + size + " bytes)");
                    return;
                }
                pendingRequests.remove(player.getUniqueId());

                verifySessionDir(player);
                File file = new File(getPlayerDumpDir(player), fileName);

                // Clear any existing session or file
                if (file.exists())
                    file.delete();
                file.createNewFile();

                UploadSession session = new UploadSession(file, size, meta.admin, meta.type);
                sessions.put(player.getUniqueId(), session);

                plugin.getLogger().info("Started receiving file: " + fileName + " from " + player.getName());
                if (session.admin != null) {
                    session.admin.sendMessage(
                            ChatColor.GREEN + "[ModSync] Starting download of " + fileName + ChatColor.GREEN + " ("
                                    + (size / 1024) + " KB)...");

                    boolean allowLocal = false;
                    if (session.type.equals("SCREENSHOT")) {
                        allowLocal = plugin.getConfig().getBoolean("allow-screenshot-local-download", true);
                    } else {
                        allowLocal = plugin.getConfig().getBoolean("allow-mod-pack-local-download", true);
                    }

                    if (session.admin instanceof Player && allowLocal) {
                        sendDownloadMessage((Player) session.admin, "DOWNLOAD_START|" + fileName + "|" + size);
                    }
                }

            } else if (command.equals("DATA")) {
                UploadSession session = sessions.get(player.getUniqueId());
                if (session == null)
                    return;

                String base64Data = parts[2];
                byte[] bytes = Base64.getDecoder().decode(base64Data);

                // ANTI-EXPLOIT: Prevent Disk Filling (Writing more than declared size or sane
                // limits)
                if (session.currentBytes + bytes.length > session.totalBytes) {
                    plugin.getLogger()
                            .warning("SECURITY ALERT: " + player.getName() + " exceeded requested file size!");
                    sessions.remove(player.getUniqueId());
                    session.file.delete(); // Delete the malicious file
                    return;
                }

                try (FileOutputStream fos = new FileOutputStream(session.file, true)) {
                    fos.write(bytes);
                }
                session.currentBytes += bytes.length;

                if (session.admin instanceof Player) {
                    boolean allowLocal = false;
                    if (session.type.equals("SCREENSHOT")) {
                        allowLocal = plugin.getConfig().getBoolean("allow-screenshot-local-download", true);
                    } else {
                        allowLocal = plugin.getConfig().getBoolean("allow-mod-pack-local-download", true);
                    }

                    if (allowLocal) {
                        sendDownloadMessage((Player) session.admin,
                                "DOWNLOAD_DATA|" + session.file.getName() + "|" + base64Data);
                    }
                }

            } else if (command.equals("END")) {
                UploadSession session = sessions.get(player.getUniqueId());
                if (session != null) {
                    plugin.getLogger()
                            .info("Finished receiving file from " + player.getName() + ": " + session.file.getName());
                    if (session.admin != null) {
                        session.admin.sendMessage(
                                ChatColor.GREEN + "[ModSync] Download Complete: " + session.file.getName());
                        logDownloadAudit(player, session.admin, session.file.getName());

                        boolean allowLocal = false;
                        if (session.type.equals("SCREENSHOT")) {
                            allowLocal = plugin.getConfig().getBoolean("allow-screenshot-local-download", true);
                        } else {
                            allowLocal = plugin.getConfig().getBoolean("allow-mod-pack-local-download", true);
                        }

                        if (session.admin instanceof Player && allowLocal) {
                            sendDownloadMessage((Player) session.admin,
                                    "DOWNLOAD_END|" + session.file.getName());
                        }
                    }
                    sessions.remove(player.getUniqueId());
                }
            } else if (command.equals("ERROR")) {
                String error = parts.length > 1 ? parts[1] : "Unknown client error";
                RequestMeta meta = pendingRequests.remove(player.getUniqueId());
                // If session exists, admin is in session
                UploadSession session = sessions.remove(player.getUniqueId());
                CommandSender admin = (meta != null) ? meta.admin : (session != null ? session.admin : null);

                plugin.getLogger().warning("Error receiving file from " + player.getName() + ": " + error);
                if (admin != null) {
                    admin.sendMessage(ChatColor.RED + "[ModSync] Download Failed: " + error);
                }
            }

        } catch (Exception e) {
            e.printStackTrace();
            plugin.getLogger().warning("Failed to handle upload packet from " + player.getName());
        }
    }

    private void sendPluginMessage(Player player, String message) {
        byte[] data = message.getBytes(StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream out = new java.io.DataOutputStream(b);
        try {
            writeVarInt(out, data.length);
            out.write(data);
            player.sendPluginMessage(plugin, "modsync:upload", b.toByteArray());
        } catch (java.io.IOException e) {
            e.printStackTrace();
        }
    }

    private void sendDownloadMessage(Player admin, String message) {
        byte[] data = message.getBytes(StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream out = new java.io.DataOutputStream(b);
        try {
            writeVarInt(out, data.length);
            out.write(data);
            admin.sendPluginMessage(plugin, "modsync:download", b.toByteArray());
        } catch (java.io.IOException e) {
            e.printStackTrace();
        }
    }

    private void writeVarInt(java.io.DataOutputStream out, int value) throws java.io.IOException {
        while ((value & -128) != 0) {
            out.writeByte(value & 127 | 128);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    private File getPlayerDumpDir(Player player) {
        String key = dataManager.getRegisteredInstanceId(player.getName());
        if (key == null || key.isEmpty()) {
            key = player.getUniqueId().toString();
        }
        return new File(plugin.getDataFolder(), "players/" + player.getName() + "-" + key);
    }

    private void verifySessionDir(Player player) {
        File dir = getPlayerDumpDir(player);
        if (!dir.exists())
            dir.mkdirs();
    }

    private static final long MAX_UPLOAD_BYTES = 1024L * 1024L * 1024L; // 1 GiB, also the client's limit
    private static final long MAX_SCREENSHOT_BYTES = 10L * 1024L * 1024L; // 10 MB

    private void flagLargeScreenshot(Player player, CommandSender admin, long size) {
        String sizeText = String.format("%.1f MB", size / (1024.0 * 1024.0));
        String msg = "Screenshot from " + player.getName() + " was refused: it is suspiciously large (" + sizeText
                + ", limit 10 MB). The client may be modified.";
        plugin.getLogger().warning(msg);
        if (modSyncLogger != null) {
            modSyncLogger.log("SUSPICIOUS: " + msg);
        }
        if (admin instanceof Player) {
            admin.sendMessage(ChatColor.RED + "[ModSync] " + ChatColor.YELLOW + "Screenshot from " + ChatColor.WHITE
                    + player.getName() + ChatColor.YELLOW + " is suspiciously large (" + ChatColor.RED + sizeText
                    + ChatColor.YELLOW + ", limit 10 MB) and was refused. Their client may be modified.");
        }
    }

    /** Plain file names only: no paths, "..", hidden files, control characters, or our own audit.log. */
    private static boolean isSafeFileName(String name) {
        if (name == null || name.isEmpty() || name.length() > 128 || name.startsWith(".")
                || name.equalsIgnoreCase("audit.log")) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 32 || c == 127 || "/\\:*?\"<>|".indexOf(c) >= 0) {
                return false;
            }
        }
        return true;
    }

    private static class RequestMeta {
        CommandSender admin;
        String type;
        String id;
        String approvedName; // set when the server sends PROCEED
        long approvedSize = -1;

        void approve(String name, long size) {
            this.approvedName = name;
            this.approvedSize = size;
        }

        public RequestMeta(CommandSender admin, String type, String id) {
            this.admin = admin;
            this.type = type;
            this.id = id;
        }
    }

    private void logDownloadAudit(Player targetPlayer, CommandSender admin, String fileName) {
        File auditFile = new File(getPlayerDumpDir(targetPlayer), "audit.log");
        String timestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
        String playerName = admin instanceof Player ? admin.getName() : "CONSOLE";

        String logEntry = String.format("[%s] Player: %s | Target: %s | File: %s\n", timestamp, playerName,
                targetPlayer.getName(), fileName);
                
        if (modSyncLogger != null) {
            modSyncLogger.log(String.format("Admin %s successfully downloaded file '%s' from %s", 
                    playerName, fileName, targetPlayer.getName()));
        }

        try (FileWriter fw = new FileWriter(auditFile, true);
                BufferedWriter bw = new BufferedWriter(fw)) {
            bw.write(logEntry);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write to audit log in " + auditFile.getPath());
            e.printStackTrace();
        }
    }

    private static class UploadSession {
        File file;
        long totalBytes;
        long currentBytes;
        CommandSender admin;
        String type;
        long lastUpdate;

        public UploadSession(File file, long totalBytes, CommandSender admin, String type) {
            this.file = file;
            this.totalBytes = totalBytes;
            this.admin = admin;
            this.type = type;
            this.currentBytes = 0;
            this.lastUpdate = 0;
        }
    }

    private String readString(java.io.DataInputStream dis) throws java.io.IOException {
        int len = readVarInt(dis);
        // The length comes from the client: never allocate more than the packet actually holds
        if (len < 0 || len > dis.available()) {
            throw new java.io.IOException("Invalid string length " + len);
        }
        byte[] bytes = new byte[len];
        dis.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private int readVarInt(java.io.DataInputStream dis) throws java.io.IOException {
        int numRead = 0;
        int result = 0;
        byte read;
        do {
            read = dis.readByte();
            int value = (read & 0b01111111);
            result |= (value << (7 * numRead));

            numRead++;
            if (numRead > 5) {
                throw new RuntimeException("VarInt is too big");
            }
        } while ((read & 0b10000000) != 0);

        return result;
    }
}
