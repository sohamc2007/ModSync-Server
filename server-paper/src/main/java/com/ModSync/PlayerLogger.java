package com.ModSync;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.logging.Level;

public class PlayerLogger {

    private final JavaPlugin plugin;
    private final File playersFolder;

    public PlayerLogger(JavaPlugin plugin) {
        this.plugin = plugin;
        this.playersFolder = new File(plugin.getDataFolder(), "players");
        if (!playersFolder.exists()) {
            playersFolder.mkdirs();
        }
    }

    public void logPlayer(Player player, List<String> currentMods, List<String> activePacks, List<String> inactivePacks,
            String clientInstanceId) {
        File playerFile = new File(playersFolder, player.getName() + "-" + clientInstanceId + ".yml");
        YamlConfiguration config = YamlConfiguration.loadConfiguration(playerFile);

        currentMods = decodeList(currentMods);
        activePacks = decodeList(activePacks);
        inactivePacks = decodeList(inactivePacks);

        // Handle Mods
        List<String> oldMods = config.getStringList("currently-installed-mods");
        List<String> deletedMods = config.getStringList("deleted-mods");

        // Add newly missing mods to deleted listing if not already there
        for (String mod : oldMods) {
            if (!currentMods.contains(mod) && !deletedMods.contains(mod)) {
                deletedMods.add(mod);
            }
        }
        // Remove from deleted list if reinstalled
        deletedMods.removeIf(currentMods::contains);

        config.set("currently-installed-mods", currentMods);
        config.set("deleted-mods", deletedMods);

        // Handle Resource Packs
        List<String> oldActivePacks = config.getStringList("active-resourcepacks");
        List<String> oldInactivePacks = config.getStringList("inactive-resourcepacks");
        List<String> deletedPacks = config.getStringList("deleted-resourcepacks");

        // Create a combined list of all current packs (both active and inactive)
        java.util.Set<String> allCurrentPacks = new java.util.HashSet<>(activePacks);
        allCurrentPacks.addAll(inactivePacks);

        // A pack is "deleted" if it was previously active/inactive but is no longer in
        // the folder at all
        for (String pack : oldActivePacks) {
            if (!allCurrentPacks.contains(pack) && !deletedPacks.contains(pack)) {
                deletedPacks.add(pack);
            }
        }
        for (String pack : oldInactivePacks) {
            if (!allCurrentPacks.contains(pack) && !deletedPacks.contains(pack)) {
                deletedPacks.add(pack);
            }
        }

        // Remove from deleted list if reinstalled (either active or inactive)
        deletedPacks.removeIf(allCurrentPacks::contains);

        config.set("active-resourcepacks", activePacks);
        config.set("inactive-resourcepacks", inactivePacks);
        config.set("deleted-resourcepacks", deletedPacks);

        // Remove legacy key if exists
        config.set("currently-installed-resourcepacks", null);

        // Add timestamp
        String timestamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date());
        config.set("last-updated", timestamp);

        try {
            config.save(playerFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save player log for " + player.getName(), e);
        }
    }

    private List<String> decodeList(List<String> list) {
        if (list == null) return new java.util.ArrayList<>();
        return list.stream().map(s -> {
            try {
                return java.net.URLDecoder.decode(s, java.nio.charset.StandardCharsets.UTF_8.toString());
            } catch (Exception e) {
                return s;
            }
        }).collect(java.util.stream.Collectors.toList());
    }
}
