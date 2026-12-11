package com.ModSync;

import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class Main extends JavaPlugin {

        /** Bump when config.yml changes; older files are renamed to config-old.yml and regenerated. */
        private static final int CONFIG_VERSION = 4;

        private ModSyncLogger modSyncLogger;
        private DataManager dataManager;
        private ProtectionManager protectionManager;
        private ThreadRegistry threadRegistry;

        @Override
        public void onEnable() {
                getLogger().info("ModSync enabled!");

                // Save default config
                saveDefaultConfig();
                // Merge new configuration options from the default config while preserving
                // existing settings
                updateConfig();

                // Initialize bStats Metrics
                new Metrics(this, 29164);

                // Initialize Loggers
                PlayerLogger playerLogger = new PlayerLogger(this);
                this.modSyncLogger = new ModSyncLogger(this);
                this.dataManager = new DataManager(this);

                // Check for updates (Initialize first to pass to ConnectionEstablisher)
                UpdateChecker updateChecker = new UpdateChecker(this,
                                "https://raw.githubusercontent.com/dark-yoddha/ModSync-Server/refs/heads/ModSync-Utility/server-versions.json");
                updateChecker.check();

                // Initialize File Transfer Manager
                FileTransferManager fileTransferManager = new FileTransferManager(this, dataManager, modSyncLogger);

                // Initialize Protection Manager
                this.protectionManager = new ProtectionManager(this);

                // Initialize Integrity Manager
                ModrinthResolver modrinthResolver = new ModrinthResolver(this);
                IntegrityManager integrityManager = new IntegrityManager(this, modrinthResolver);
                integrityManager.load();

                this.threadRegistry = new ThreadRegistry(this, modSyncLogger);

                ConnectionEstablisher connectionEstablisher = new ConnectionEstablisher(this, getLogger(), playerLogger,
                                modSyncLogger, dataManager, updateChecker, protectionManager, integrityManager,
                                modrinthResolver, threadRegistry);

                getServer().getPluginManager().registerEvents(
                                new JoinListener(this, connectionEstablisher, modSyncLogger, dataManager,
                                                protectionManager, threadRegistry),
                                this);

                // Register commands
                ModSyncCommand modSyncCommand = new ModSyncCommand(this, connectionEstablisher, dataManager,
                                modSyncLogger, fileTransferManager, integrityManager, threadRegistry);
                org.bukkit.command.PluginCommand command = getCommand("modsync");
                command.setExecutor(modSyncCommand);
                command.setTabCompleter(modSyncCommand);

                // Register the incoming channel
                this.getServer().getMessenger().registerIncomingPluginChannel(this, "modsync:connection",
                                connectionEstablisher);
                this.getServer().getMessenger().registerIncomingPluginChannel(this, "modsync:upload",
                                fileTransferManager);

                // Register the outgoing channel (optional, but good practice)
                this.getServer().getMessenger().registerOutgoingPluginChannel(this, "modsync:connection");
                this.getServer().getMessenger().registerOutgoingPluginChannel(this, "modsync:upload");
                this.getServer().getMessenger().registerOutgoingPluginChannel(this, "modsync:download");
        }

        @Override
        public void onDisable() {
                // Players still being verified would otherwise be saved at the verification spot,
                // frozen and with an empty inventory (Paper saves players after disabling plugins)
                if (protectionManager != null) {
                        protectionManager.liftAll();
                }
                if (threadRegistry != null) {
                        threadRegistry.save(); // entries still waiting for the delayed write
                }
                if (modSyncLogger != null) {
                        modSyncLogger.archiveLog();
                }
                if (dataManager != null) {
                        dataManager.closeAuth();
                }
                getLogger().info("ModSync disabled!");
        }

        private void updateConfig() {
                File configFile = new File(getDataFolder(), "config.yml");
                if (!configFile.exists()) {
                        return;
                }

                YamlConfiguration diskConfig = new YamlConfiguration();
                diskConfig.options().parseComments(true);
                try {
                        diskConfig.load(configFile);
                } catch (Exception e) {
                        getLogger().severe("Could not load config.yml for checking updates!");
                        e.printStackTrace();
                        return;
                }

                if (!diskConfig.contains("config-version") || diskConfig.getInt("config-version") < CONFIG_VERSION) {
                        getLogger().warning("======================================================");
                        getLogger().warning("Found an outdated or incompatible config.yml format.");
                        getLogger().warning("Renaming old config.yml to config-old.yml and generating a fresh one!");
                        getLogger().warning("Please re-apply your custom settings to the new config.yml");
                        getLogger().warning("======================================================");

                        File oldConfigFile = new File(getDataFolder(), "config-old.yml");
                        if (oldConfigFile.exists()) {
                                oldConfigFile.delete();
                        }
                        configFile.renameTo(oldConfigFile);

                        saveResource("config.yml", true);
                        reloadConfig();
                        return;
                }
        }
}