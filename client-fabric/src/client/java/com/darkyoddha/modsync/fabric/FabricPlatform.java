package com.darkyoddha.modsync.fabric;

import com.darkyoddha.modsync.client.Platform;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

final class FabricPlatform extends Platform {

    @Override
    public String loader() {
        return "fabric";
    }

    @Override
    public String loaderName() {
        return "Fabric";
    }

    @Override
    public List<ModInfo> mods() {
        List<ModInfo> out = new ArrayList<>();
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            List<Path> paths;
            boolean direct;
            try {
                ModOrigin origin = mod.getOrigin();
                direct = origin.getKind() == ModOrigin.Kind.PATH;
                paths = direct ? List.copyOf(origin.getPaths()) : List.of(); // nested jars have no path
            } catch (Exception e) {
                paths = List.of();
                direct = false;
            }
            out.add(new ModInfo(mod.getMetadata().getId(), mod.getMetadata().getVersion().getFriendlyString(),
                    paths, direct));
        }
        return out;
    }

    @Override
    public Path gameDir() {
        return FabricLoader.getInstance().getGameDir();
    }

    @Override
    public Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public boolean canSend(CustomPacketPayload.Type<?> type) {
        return ClientPlayNetworking.canSend(type);
    }

    @Override
    public void send(CustomPacketPayload payload) {
        ClientPlayNetworking.send(payload);
    }
}
