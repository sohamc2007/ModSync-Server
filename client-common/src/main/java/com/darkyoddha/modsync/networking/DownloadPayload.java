package com.darkyoddha.modsync.networking;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record DownloadPayload(String data) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<DownloadPayload> TYPE = new CustomPacketPayload.Type<>(net.minecraft.resources.Identifier.fromNamespaceAndPath("modsync", "download"));

    public static final StreamCodec<FriendlyByteBuf, DownloadPayload> CODEC = StreamCodec.of(
            (buf, payload) -> buf.writeUtf(payload.data, 1048576),
            buf -> new DownloadPayload(buf.readUtf(1048576)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
