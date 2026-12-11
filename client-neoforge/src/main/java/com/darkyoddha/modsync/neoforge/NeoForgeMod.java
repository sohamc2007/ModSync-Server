package com.darkyoddha.modsync.neoforge;

import com.darkyoddha.modsync.client.DownloadHandler;
import com.darkyoddha.modsync.client.DumpHandler;
import com.darkyoddha.modsync.client.ModClient;
import com.darkyoddha.modsync.client.Platform;
import com.darkyoddha.modsync.networking.DownloadPayload;
import com.darkyoddha.modsync.networking.ModSyncPayload;
import com.darkyoddha.modsync.networking.UploadPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** NeoForge client entrypoint: installs the NeoForge platform and connects NeoForge's events to ModClient. */
@Mod(value = "modsync", dist = Dist.CLIENT)
public class NeoForgeMod {

    public NeoForgeMod(IEventBus modBus) {
        Platform.set(new NeoForgePlatform());
        modBus.addListener(NeoForgeMod::registerPayloads);
        modBus.addListener(NeoForgeMod::registerClientHandlers);
        modBus.addListener(NeoForgeMod::addReloadListener);
        modBus.addListener(NeoForgeMod::clientSetup);
    }

    private static void clientSetup(FMLClientSetupEvent event) {
        new ModClient().onInitializeClient();
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        // optional(): the server (Paper/Spigot plugin) is not a NeoForge server and may not have the channels
        PayloadRegistrar registrar = event.registrar("1").optional();
        registrar.playBidirectional(ModSyncPayload.TYPE, ModSyncPayload.CODEC, (payload, context) -> {
        });
        registrar.playBidirectional(UploadPayload.TYPE, UploadPayload.CODEC, (payload, context) -> {
        });
        registrar.playToClient(DownloadPayload.TYPE, DownloadPayload.CODEC);
    }

    private static void registerClientHandlers(RegisterClientPayloadHandlersEvent event) {
        event.register(ModSyncPayload.TYPE, (payload, context) -> ModClient.onPayload(payload));
        event.register(UploadPayload.TYPE, (payload, context) -> DumpHandler.onPayload(payload));
        event.register(DownloadPayload.TYPE, (payload, context) -> DownloadHandler.onPayload(payload));
    }

    private static void addReloadListener(AddClientReloadListenersEvent event) {
        // Resource packs changed: re-check them
        event.addListener(Identifier.fromNamespaceAndPath("modsync", "resource_pack_monitor"),
                (ResourceManagerReloadListener) manager -> ModClient.onResourcesReloaded());
    }
}
