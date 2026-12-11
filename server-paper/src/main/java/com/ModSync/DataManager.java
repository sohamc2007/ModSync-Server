package com.ModSync;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

public class DataManager {

    private final JavaPlugin plugin;
    private File file;
    private FileConfiguration config;
    private final java.util.Map<UUID, String> ignoredPlayers = new java.util.HashMap<>();

    public DataManager(JavaPlugin plugin) {
        this.plugin = plugin;
        load();
        loadAuth();
    }

    public void load() {
        file = new File(plugin.getDataFolder(), "ignoredplayers.yml");
        if (!file.exists()) {
            try {
                file.getParentFile().mkdirs();
                file.createNewFile();
                try (java.io.FileWriter writer = new java.io.FileWriter(file)) {
                    writer.write("# Ignored Players Config\n");
                    writer.write("# Players listed here will bypass ModSync verification entirely.\n");
                    writer.write("# Use the command '/modsync ignore <player>' to add them safely.\n");
                    writer.write("# \n");
                    writer.write("# Format:\n");
                    writer.write("# ignored-players:\n");
                    writer.write("#   <uuid>: <username>\n");
                    writer.write("# \n");
                    writer.write("# Example:\n");
                    writer.write("# ignored-players:\n");
                    writer.write("#   123e4567-e89b-12d3-a456-426614174000: Example_User\n");
                    writer.write("#   987fcdeb-51a2-43d7-9012-345678901234: Notch\n");
                    writer.write("ignored-players:\n");
                }
            } catch (IOException e) {
                plugin.getLogger().severe("Could not create ignoredplayers.yml!");
                e.printStackTrace();
            }
        }

        config = new YamlConfiguration();
        try {
            if (file.length() > 0) {
                config.load(file);
            }
        } catch (org.bukkit.configuration.InvalidConfigurationException e) {
            plugin.getLogger().warning("ignoredplayers.yml is empty or malformed. Resetting it.");
        } catch (Exception e) {
            plugin.getLogger().warning("Could not read ignoredplayers.yml: " + e.getMessage());
        }
        ignoredPlayers.clear();

        // Support legacy list format migration
        if (config.isList("ignored-players")) {
            List<String> list = config.getStringList("ignored-players");
            for (String s : list) {
                try {
                    ignoredPlayers.put(UUID.fromString(s), "Unknown");
                } catch (IllegalArgumentException e) {
                    // Ignore invalid UUIDs
                }
            }
            save(); // Save immediately to migrate to new format
            return;
        }

        // Load from configuration section
        org.bukkit.configuration.ConfigurationSection section = config.getConfigurationSection("ignored-players");
        if (section == null) {
            // Files created by ModSync <= 3.1 used "players:" in the template by mistake
            section = config.getConfigurationSection("players");
        }
        if (section != null) {
            for (String key : section.getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(key);
                    String name = section.getString(key);
                    ignoredPlayers.put(uuid, name);
                } catch (IllegalArgumentException e) {
                    // Ignore invalid UUIDs
                }
            }
        }
    }

    public void save() {
        if (config == null || file == null)
            return;

        // Clear existing to avoid potential conflicts/leftovers
        config.set("ignored-players", null);

        for (java.util.Map.Entry<UUID, String> entry : ignoredPlayers.entrySet()) {
            config.set("ignored-players." + entry.getKey().toString(), entry.getValue());
        }

        try {
            config.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save ignoredplayers.yml!");
            e.printStackTrace();
        }
    }

    public boolean isIgnored(UUID uuid) {
        return ignoredPlayers.containsKey(uuid);
    }

    public void addIgnored(UUID uuid, String name) {
        ignoredPlayers.put(uuid, name);
        save();
    }

    public void removeIgnored(UUID uuid) {
        ignoredPlayers.remove(uuid);
        save();
    }

    public java.util.Collection<String> getIgnoredNames() {
        return ignoredPlayers.values();
    }

    // Auto-Auth Handling
    private java.sql.Connection connection;
    private final Object lock = new Object();

    public void loadAuth() {
        try {
            Class.forName("org.sqlite.JDBC");
            File dbFile = new File(plugin.getDataFolder(), "modsync.db");
            if (!dbFile.getParentFile().exists()) {
                dbFile.getParentFile().mkdirs();
            }

            connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());

            try (java.sql.Statement stmt = connection.createStatement()) {
                stmt.execute("CREATE TABLE IF NOT EXISTS modsync_auth (" +
                        "username TEXT PRIMARY KEY, " +
                        "instance_id TEXT NOT NULL, " +
                        "last_seen LONG, " +
                        "bypass_auth INTEGER DEFAULT 0)");
                // Migrate older databases that are missing the bypass_auth column
                try {
                    stmt.execute("ALTER TABLE modsync_auth ADD COLUMN bypass_auth INTEGER DEFAULT 0");
                } catch (java.sql.SQLException ignored) {
                    // Column already exists — safe to ignore
                }
            }

            plugin.getLogger().info("Connected to SQLite database: modsync.db");

        } catch (Exception e) {
            plugin.getLogger().severe("Failed to initialize SQLite database!");
            e.printStackTrace();
        }
    }

    public void closeAuth() {
        try {
            if (connection != null && !connection.isClosed()) {
                connection.close();
            }
        } catch (java.sql.SQLException e) {
            e.printStackTrace();
        }
    }

    public boolean isRegistered(String username) {
        String query = "SELECT instance_id FROM modsync_auth WHERE username = ?";
        synchronized (lock) {
            try (java.sql.PreparedStatement pstmt = connection.prepareStatement(query)) {
                pstmt.setString(1, username);
                try (java.sql.ResultSet rs = pstmt.executeQuery()) {
                    return rs.next();
                }
            } catch (java.sql.SQLException e) {
                e.printStackTrace();
                return false;
            }
        }
    }

    public String getRegisteredInstanceId(String username) {
        String query = "SELECT instance_id FROM modsync_auth WHERE username = ?";
        synchronized (lock) {
            try (java.sql.PreparedStatement pstmt = connection.prepareStatement(query)) {
                pstmt.setString(1, username);
                try (java.sql.ResultSet rs = pstmt.executeQuery()) {
                    if (rs.next()) {
                        return rs.getString("instance_id");
                    }
                }
            } catch (java.sql.SQLException e) {
                e.printStackTrace();
            }
            return null;
        }
    }

    public boolean isInstanceIdRegistered(String instanceId) {
        String query = "SELECT username FROM modsync_auth WHERE instance_id = ?";
        synchronized (lock) {
            try (java.sql.PreparedStatement pstmt = connection.prepareStatement(query)) {
                pstmt.setString(1, instanceId);
                try (java.sql.ResultSet rs = pstmt.executeQuery()) {
                    return rs.next();
                }
            } catch (java.sql.SQLException e) {
                e.printStackTrace();
                return false;
            }
        }
    }

    public void registerPlayer(String username, String instanceId) {
        // Upsert that keeps bypass_auth (INSERT OR REPLACE used to reset it to 0)
        String query = "INSERT INTO modsync_auth(username, instance_id, last_seen) VALUES(?, ?, ?) "
                + "ON CONFLICT(username) DO UPDATE SET instance_id = excluded.instance_id, last_seen = excluded.last_seen";
        synchronized (lock) {
            try (java.sql.PreparedStatement pstmt = connection.prepareStatement(query)) {
                pstmt.setString(1, username);
                pstmt.setString(2, instanceId);
                pstmt.setLong(3, System.currentTimeMillis());
                pstmt.executeUpdate();
            } catch (java.sql.SQLException e) {
                plugin.getLogger().severe("Failed to register player " + username);
                e.printStackTrace();
            }
        }
    }

    public boolean resetAuth(String username) {
        String query = "DELETE FROM modsync_auth WHERE username = ?";
        synchronized (lock) {
            try (java.sql.PreparedStatement pstmt = connection.prepareStatement(query)) {
                pstmt.setString(1, username);
                int affected = pstmt.executeUpdate();
                return affected > 0;
            } catch (java.sql.SQLException e) {
                e.printStackTrace();
                return false;
            }
        }
    }

    public java.util.Set<String> getRegisteredUsernames() {
        java.util.Set<String> usernames = new java.util.HashSet<>();
        String query = "SELECT username FROM modsync_auth";
        synchronized (lock) {
            try (java.sql.Statement stmt = connection.createStatement();
                    java.sql.ResultSet rs = stmt.executeQuery(query)) {
                while (rs.next()) {
                    usernames.add(rs.getString("username"));
                }
            } catch (java.sql.SQLException e) {
                e.printStackTrace();
            }
        }
        return usernames;
    }

    /** Replaces an old client ID with a new one in every record (one-time 4.0 upgrade). */
    public int migrateInstanceId(String oldId, String newId) {
        String query = "UPDATE modsync_auth SET instance_id = ? WHERE instance_id = ?";
        synchronized (lock) {
            try (java.sql.PreparedStatement pstmt = connection.prepareStatement(query)) {
                pstmt.setString(1, newId);
                pstmt.setString(2, oldId);
                return pstmt.executeUpdate();
            } catch (java.sql.SQLException e) {
                e.printStackTrace();
                return 0;
            }
        }
    }

    /**
     * Returns true if the device (instance ID) linked to this username is marked
     * to bypass auto-auth, allowing it to join under any Minecraft username.
     */
    public boolean isAuthBypassed(String instanceId) {
        // Any username linked to this device may carry the bypass flag
        String query = "SELECT 1 FROM modsync_auth WHERE instance_id = ? AND bypass_auth = 1 LIMIT 1";
        synchronized (lock) {
            try (java.sql.PreparedStatement pstmt = connection.prepareStatement(query)) {
                pstmt.setString(1, instanceId);
                try (java.sql.ResultSet rs = pstmt.executeQuery()) {
                    return rs.next();
                }
            } catch (java.sql.SQLException e) {
                e.printStackTrace();
            }
        }
        return false;
    }

    /**
     * Enables auth bypass for the device (instance ID) that is currently linked to
     * the given username. Returns the instance ID that was bypassed, or null if the
     * username has no registered device.
     */
    public String enableAuthBypass(String username) {
        String instanceId = getRegisteredInstanceId(username);
        if (instanceId == null) {
            return null;
        }
        String query = "UPDATE modsync_auth SET bypass_auth = 1 WHERE instance_id = ?";
        synchronized (lock) {
            try (java.sql.PreparedStatement pstmt = connection.prepareStatement(query)) {
                pstmt.setString(1, instanceId);
                pstmt.executeUpdate();
            } catch (java.sql.SQLException e) {
                e.printStackTrace();
                return null;
            }
        }
        return instanceId;
    }

    /**
     * Disables auth bypass for the device linked to the given username.
     */
    public boolean disableAuthBypass(String username) {
        String instanceId = getRegisteredInstanceId(username);
        if (instanceId == null)
            return false;
        String query = "UPDATE modsync_auth SET bypass_auth = 0 WHERE instance_id = ?";
        synchronized (lock) {
            try (java.sql.PreparedStatement pstmt = connection.prepareStatement(query)) {
                pstmt.setString(1, instanceId);
                int affected = pstmt.executeUpdate();
                return affected > 0;
            } catch (java.sql.SQLException e) {
                e.printStackTrace();
                return false;
            }
        }
    }
}
