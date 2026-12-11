package com.darkyoddha.modsync.fabric;

import com.darkyoddha.modsync.client.DownloadHandler;
import com.darkyoddha.modsync.client.DumpHandler;
import com.darkyoddha.modsync.client.ModClient;
import com.darkyoddha.modsync.client.Platform;
import com.darkyoddha.modsync.networking.DownloadPayload;
import com.darkyoddha.modsync.networking.ModSyncPayload;
import com.darkyoddha.modsync.networking.UploadPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;

/** Fabric client entrypoint: installs the Fabric platform and connects Fabric's events to ModClient. */
public class FabricClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        Platform.set(new FabricPlatform());
        new ModClient().onInitializeClient();

        ClientPlayNetworking.registerGlobalReceiver(ModSyncPayload.TYPE, (payload, context) -> ModClient.onPayload(payload));
        ClientPlayNetworking.registerGlobalReceiver(UploadPayload.TYPE, (payload, context) -> DumpHandler.onPayload(payload));
        ClientPlayNetworking.registerGlobalReceiver(DownloadPayload.TYPE,
                (payload, context) -> DownloadHandler.onPayload(payload));

        // Resource packs changed: re-check them
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES)
                .registerReloadListener(new SimpleSynchronousResourceReloadListener() {
                    @Override
                    public Identifier getFabricId() {
                        return Identifier.fromNamespaceAndPath("modsync", "resource_pack_monitor");
                    }

                    @Override
                    public void onResourceManagerReload(ResourceManager resourceManager) {
                        ModClient.onResourcesReloaded();
                    }
                });
    }
}
