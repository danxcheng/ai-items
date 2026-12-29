package com.danxcheng.aiitems.network;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.function.BiConsumer;
import java.util.function.Function;

/** 0.12 网络包：内容同步 / AI 私聊 / 交付卡片 / 演出状态。 */
public final class Payloads {
    private Payloads() {}

    private interface Codec<T> extends StreamCodec<RegistryFriendlyByteBuf, T> {}

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("ai_items", path);
    }

    private static <T> StreamCodec<RegistryFriendlyByteBuf, T> codec(BiConsumer<T, RegistryFriendlyByteBuf> enc,
                                                                     Function<RegistryFriendlyByteBuf, T> dec) {
        return new StreamCodec<>() {
            @Override public T decode(RegistryFriendlyByteBuf buf) { return dec.apply(buf); }
            @Override public void encode(RegistryFriendlyByteBuf buf, T value) { enc.accept(value, buf); }
        };
    }

    // ---------- Content sync ----------
    public record ContentBeginS2C(int revision, int fileCount, long totalBytes) implements CustomPacketPayload {
        public static final Type<ContentBeginS2C> TYPE = new Type<>(id("content_begin"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ContentBeginS2C> STREAM_CODEC = codec(
                (v, b) -> { b.writeVarInt(v.revision); b.writeVarInt(v.fileCount); b.writeLong(v.totalBytes); },
                b -> new ContentBeginS2C(b.readVarInt(), b.readVarInt(), b.readLong()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ContentFileS2C(int revision, String path, int seq, int totalChunks, byte[] data) implements CustomPacketPayload {
        public static final Type<ContentFileS2C> TYPE = new Type<>(id("content_file"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ContentFileS2C> STREAM_CODEC = codec(
                (v, b) -> { b.writeVarInt(v.revision); b.writeUtf(v.path, 256); b.writeVarInt(v.seq); b.writeVarInt(v.totalChunks); b.writeByteArray(v.data); },
                b -> new ContentFileS2C(b.readVarInt(), b.readUtf(256), b.readVarInt(), b.readVarInt(), b.readByteArray(65536)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ContentCompleteS2C(int revision, String manifestJson) implements CustomPacketPayload {
        public static final Type<ContentCompleteS2C> TYPE = new Type<>(id("content_complete"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ContentCompleteS2C> STREAM_CODEC = codec(
                (v, b) -> { b.writeVarInt(v.revision); b.writeUtf(v.manifestJson, 65536); },
                b -> new ContentCompleteS2C(b.readVarInt(), b.readUtf(65536)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ContentAckC2S(int revision, boolean ok, String error) implements CustomPacketPayload {
        public static final Type<ContentAckC2S> TYPE = new Type<>(id("content_ack"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ContentAckC2S> STREAM_CODEC = codec(
                (v, b) -> { b.writeVarInt(v.revision); b.writeBoolean(v.ok); b.writeUtf(v.error == null ? "" : v.error, 256); },
                b -> new ContentAckC2S(b.readVarInt(), b.readBoolean(), b.readUtf(256)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    // ---------- AI private chat ----------
    public record AIChatRequestC2S(String messageId, String text) implements CustomPacketPayload {
        public static final Type<AIChatRequestC2S> TYPE = new Type<>(id("ai_chat_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, AIChatRequestC2S> STREAM_CODEC = codec(
                (v, b) -> { b.writeUtf(v.messageId, 64); b.writeUtf(v.text, 1024); },
                b -> new AIChatRequestC2S(b.readUtf(64), b.readUtf(1024)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record AIChatResponseS2C(String messageId, int seq, String status, String chunk, boolean isFinal) implements CustomPacketPayload {
        public static final Type<AIChatResponseS2C> TYPE = new Type<>(id("ai_chat_response"));
        public static final StreamCodec<RegistryFriendlyByteBuf, AIChatResponseS2C> STREAM_CODEC = codec(
                (v, b) -> { b.writeUtf(v.messageId, 64); b.writeVarInt(v.seq); b.writeUtf(v.status, 32); b.writeUtf(v.chunk == null ? "" : v.chunk, 2048); b.writeBoolean(v.isFinal); },
                b -> new AIChatResponseS2C(b.readUtf(64), b.readVarInt(), b.readUtf(32), b.readUtf(2048), b.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    // ---------- Delivery card (替代聊天确认) ----------
    public record DeliveryCardS2C(String cardId, String title, String body, String acceptLabel, String deferLabel, String cancelLabel, String nonce) implements CustomPacketPayload {
        public static final Type<DeliveryCardS2C> TYPE = new Type<>(id("delivery_card"));
        public static final StreamCodec<RegistryFriendlyByteBuf, DeliveryCardS2C> STREAM_CODEC = codec(
                (v, b) -> { b.writeUtf(v.cardId, 64); b.writeUtf(v.title, 128); b.writeUtf(v.body, 1024); b.writeUtf(v.acceptLabel, 32); b.writeUtf(v.deferLabel, 32); b.writeUtf(v.cancelLabel, 32); b.writeUtf(v.nonce, 64); },
                b -> new DeliveryCardS2C(b.readUtf(64), b.readUtf(128), b.readUtf(1024), b.readUtf(32), b.readUtf(32), b.readUtf(32), b.readUtf(64)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record CardActionC2S(String cardId, String action, String nonce) implements CustomPacketPayload {
        public static final Type<CardActionC2S> TYPE = new Type<>(id("card_action"));
        public static final StreamCodec<RegistryFriendlyByteBuf, CardActionC2S> STREAM_CODEC = codec(
                (v, b) -> { b.writeUtf(v.cardId, 64); b.writeUtf(v.action, 16); b.writeUtf(v.nonce, 64); },
                b -> new CardActionC2S(b.readUtf(64), b.readUtf(16), b.readUtf(64)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    // ---------- Effect session state ----------
    public record EffectStateS2C(String instanceId, String effectId, int revision, String effectJson, String dimension,
                                 double x, double y, double z, long seed, long startGameTime, String state,
                                 String overrideJson, String ownerName) implements CustomPacketPayload {
        public static final Type<EffectStateS2C> TYPE = new Type<>(id("effect_state"));
        public static final StreamCodec<RegistryFriendlyByteBuf, EffectStateS2C> STREAM_CODEC = codec(
                (v, b) -> {
                    b.writeUtf(v.instanceId, 64); b.writeUtf(v.effectId, 128); b.writeVarInt(v.revision);
                    b.writeUtf(v.effectJson == null ? "" : v.effectJson, 65536);
                    b.writeUtf(v.dimension, 128);
                    b.writeDouble(v.x); b.writeDouble(v.y); b.writeDouble(v.z); b.writeLong(v.seed); b.writeLong(v.startGameTime);
                    b.writeUtf(v.state, 32); b.writeUtf(v.overrideJson == null ? "" : v.overrideJson, 8192); b.writeUtf(v.ownerName == null ? "" : v.ownerName, 64);
                },
                b -> new EffectStateS2C(b.readUtf(64), b.readUtf(128), b.readVarInt(), b.readUtf(65536), b.readUtf(128),
                        b.readDouble(), b.readDouble(), b.readDouble(), b.readLong(), b.readLong(), b.readUtf(32), b.readUtf(8192), b.readUtf(64)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
