package com.darkyoddha.modsync.neoforge;

import com.darkyoddha.modsync.client.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforgespi.language.IModInfo;
import net.neoforged.neoforgespi.locating.IModFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class NeoForgePlatform extends Platform {

    @Override
    public String loader() {
        return "neoforge";
    }

    @Override
    public String loaderName() {
        return "NeoForge";
    }

    @Override
    public List<ModInfo> mods() {
        List<IModInfo> all = ModList.get().getMods();
        // Jars that hold at least one mod themselves (not just wrappers around other jars)
        Set<IModFile> ownsMods = new HashSet<>();
        for (IModInfo mod : all) {
            try {
                ownsMods.add(mod.getOwningFile().getFile());
            } catch (Exception ignored) {
            }
        }
        List<ModInfo> out = new ArrayList<>();
        for (IModInfo mod : all) {
            List<Path> paths = List.of();
            boolean direct = false;
            try {
                IModFile file = mod.getOwningFile().getFile();
                IModFile top = outermost(file);
                if (top == file) {
                    Path path = file.getFilePath();
                    if (path != null) {
                        paths = List.of(path);
                        direct = Files.isRegularFile(path);
                    }
                } else if (!ownsMods.contains(top)) {
                    // Jar-in-jar inside a wrapper with no mod of its own (e.g. Sodium on NeoForge): the
                    // wrapper is the file the player installed and the one on Modrinth, so it counts as
                    // this mod's jar (integrity hash, file copies, Auto Adjust)
                    Path path = top.getFilePath();
                    if (path != null) {
                        paths = List.of(path);
                        direct = Files.isRegularFile(path);
                    }
                }
                // else: a library nested in another mod's jar; no file of its own (like Fabric)
            } catch (Exception ignored) {
            }
            out.add(new ModInfo(mod.getModId(), String.valueOf(mod.getVersion()), paths, direct));
        }
        return out;
    }

    private static IModFile outermost(IModFile file) {
        IModFile current = file;
        for (int i = 0; i < 16; i++) { // jar-in-jar depth; guards against a cycle
            IModFile parent = current.getDiscoveryAttributes() == null ? null
                    : current.getDiscoveryAttributes().parent();
            if (parent == null) {
                return current;
            }
            current = parent;
        }
        return current;
    }

    /** Extra jars NeoForge loads (jar-in-jar). Used by the anti-cheat; not published. */
    @Override
    public List<Path> extraKnownPaths() {
        // Implementation not published.
        return List.of();
    }

    @Override
    public Path gameDir() {
        return FMLPaths.GAMEDIR.get();
    }

    @Override
    public Path configDir() {
        return FMLPaths.CONFIGDIR.get();
    }

    @Override
    public boolean canSend(CustomPacketPayload.Type<?> type) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        return connection != null && connection.hasChannel(type);
    }

    @Override
    public void send(CustomPacketPayload payload) {
        ClientPacketDistributor.sendToServer(payload);
    }
}
