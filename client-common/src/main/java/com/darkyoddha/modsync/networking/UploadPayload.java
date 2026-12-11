package com.darkyoddha.modsync.networking;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record UploadPayload(String data) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<UploadPayload> TYPE = new CustomPacketPayload.Type<>(net.minecraft.resources.Identifier.fromNamespaceAndPath("modsync", "upload"));

    public static final StreamCodec<FriendlyByteBuf, UploadPayload> CODEC = StreamCodec.of(
            (buf, payload) -> buf.writeUtf(payload.data, 1048576),
            buf -> new UploadPayload(buf.readUtf(1048576)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
