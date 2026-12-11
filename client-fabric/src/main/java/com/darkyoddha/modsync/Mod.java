package com.darkyoddha.modsync;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import com.darkyoddha.modsync.networking.ModSyncPayload;
import com.darkyoddha.modsync.networking.UploadPayload;
import com.darkyoddha.modsync.networking.DownloadPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Mod implements ModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("ModSync");

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.serverboundPlay().register(ModSyncPayload.TYPE, ModSyncPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ModSyncPayload.TYPE, ModSyncPayload.CODEC);

        PayloadTypeRegistry.serverboundPlay().register(UploadPayload.TYPE, UploadPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(UploadPayload.TYPE, UploadPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(DownloadPayload.TYPE, DownloadPayload.CODEC);

        LOGGER.info("ModSync initialized!");
    }
}
