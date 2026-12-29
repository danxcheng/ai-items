package com.danxcheng.aiitems.content;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.network.Payloads;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 服务端内容同步：完整文件倒序快照 -> 分块 payload -> 客户端校验 ACK。 */
public final class ContentSync {
    private ContentSync() {}

    public static final int CHUNK_SIZE = 12000;
    private static final Map<UUID, Integer> acked = new ConcurrentHashMap<>();

    public static void pushAll(MinecraftServer server, boolean force) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) pushPlayer(p, force);
    }

    public static void pushOnJoin(ServerPlayer player) {
        acked.remove(player.getUUID());
        pushPlayer(player, true);
    }

    public static void onDisconnect(ServerPlayer player) {
        acked.remove(player.getUUID());
    }

    public static void pushPlayer(ServerPlayer player, boolean force) {
        int rev = ContentStore.revision();
        if (rev <= 0) return;
        if (!force) {
            Integer a = acked.get(player.getUUID());
            if (a != null && a == rev) return;
        }
        Map<String, byte[]> files = ContentStore.revisionFiles(rev);
        if (files.isEmpty()) return;
        long total = 0;
        for (byte[] b : files.values()) total += b.length;
        if (total > 4 * 1024 * 1024) {
            AiItems.LOGGER.warn("[ai_items] content revision {} too large ({} bytes), skip sync", rev, total);
            return;
        }
        try {
            ServerPlayNetworking.send(player, new Payloads.ContentBeginS2C(rev, files.size(), total));
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                byte[] data = e.getValue();
                int chunks = Math.max(1, (data.length + CHUNK_SIZE - 1) / CHUNK_SIZE);
                for (int i = 0; i < chunks; i++) {
                    int from = i * CHUNK_SIZE;
                    int to = Math.min(data.length, from + CHUNK_SIZE);
                    byte[] part = java.util.Arrays.copyOfRange(data, from, to);
                    ServerPlayNetworking.send(player, new Payloads.ContentFileS2C(rev, e.getKey(), i, chunks, part));
                }
            }
            ServerPlayNetworking.send(player, new Payloads.ContentCompleteS2C(rev, ContentStore.manifestJson(files)));
            AiItems.LOGGER.info("[ai_items] pushed content rev {} ({} files, {} bytes) to {}",
                    rev, files.size(), total, player.getName().getString());
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] content push to {} failed: {}", player.getName().getString(), t.toString());
        }
    }

    public static boolean isAcked(UUID player, int rev) {
        Integer a = player == null ? null : acked.get(player);
        return a != null && a >= rev;
    }

    public static void onAck(MinecraftServer server, ServerPlayer player, int rev, boolean ok, String error) {
        if (ok) {
            acked.put(player.getUUID(), rev);
            AiItems.LOGGER.info("[ai_items] {} acked content rev {}", player.getName().getString(), rev);
            try { com.danxcheng.aiitems.staging.StagingManager.onContentAck(server, player, rev); } catch (Throwable t) {
                AiItems.LOGGER.warn("[ai_items] staging ack hook failed: {}", t.toString());
            }
        } else {
            acked.remove(player.getUUID());
            AiItems.LOGGER.warn("[ai_items] {} rejected content rev {}: {}", player.getName().getString(), rev, error);
        }
    }
}
