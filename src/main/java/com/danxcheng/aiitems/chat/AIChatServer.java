package com.danxcheng.aiitems.chat;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.network.Payloads;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 服务端 AI 私聊：只走自定义 C2S/S2C payload，不经过原版聊天，不广播给其他玩家。 */
public final class AIChatServer {
    private AIChatServer() {}

    private static final Map<UUID, Deque<JsonObject>> HISTORY = new LinkedHashMap<>();
    private static final Map<UUID, Long> LAST_REQUEST = new LinkedHashMap<>();
    private static volatile String bridgeUrl = "http://127.0.0.1:8765";
    private static Path chatDir;

    public static void init(MinecraftServer server, String url) {
        bridgeUrl = url;
        chatDir = server.getWorldPath(LevelResource.ROOT).resolve("ai_items").resolve("chat");
        try { Files.createDirectories(chatDir); } catch (Exception ignored) {}
        HISTORY.clear();
        LAST_REQUEST.clear();
    }

    public static synchronized Deque<JsonObject> history(UUID player) {
        return HISTORY.computeIfAbsent(player, u -> new ArrayDeque<>(50));
    }

    public static void handle(MinecraftServer server, ServerPlayer player, Payloads.AIChatRequestC2S payload) {
        String text = payload.text() == null ? "" : payload.text().trim();
        if (text.isEmpty() || text.length() > 500) {
            send(player, payload.messageId(), 0, "error", "消息长度需在 1..500", true);
            return;
        }
        long now = System.currentTimeMillis();
        Long last = LAST_REQUEST.get(player.getUUID());
        if (last != null && now - last < 250) {
            send(player, payload.messageId(), 0, "error", "请求过于频繁，请稍候", true);
            return;
        }
        LAST_REQUEST.put(player.getUUID(), now);
        String messageId = payload.messageId() == null || payload.messageId().isBlank()
                ? UUID.randomUUID().toString() : payload.messageId();
        String playerName = player.getName().getString();
        appendHistory(player.getUUID(), "user", text, messageId);
        AiItems.LOGGER.info("[ai_items] AI chat request player={} id={} len={}", playerName, messageId, text.length());
        BridgeClient.chat(bridgeUrl, playerName, text, player.getUUID().toString()).whenComplete((res, err) -> {
            String reply;
            String status = "ok";
            if (err != null) {
                status = "error";
                reply = "桥接器错误：" + err;
            } else if (res == null || !JsonUtil.bool(res, "ok", false)) {
                status = "error";
                reply = "AI 桥接失败：" + (res == null ? "no response" : JsonUtil.str(res, "error", "unknown"));
            } else {
                reply = JsonUtil.str(res, "reply", "");
                if (reply.isBlank()) { status = "error"; reply = "AI 返回空消息"; }
            }
            final String finalReply = reply;
            final String finalStatus = status;
            server.execute(() -> {
                
                ServerPlayer p = server.getPlayerList().getPlayer(player.getUUID());
                if (p == null) return;
                int seq = 0;
                int idx = 0;
                int len = finalReply.length();
                while (idx < len) {
                    int end = Math.min(len, idx + 180);
                    if (end < len && Character.isHighSurrogate(finalReply.charAt(end - 1))) end--;
                    String chunk = finalReply.substring(idx, end);
                    boolean isFinal = end >= len;
                    send(p, messageId, seq++, finalStatus, chunk, isFinal);
                    idx = end;
                }
                if (len == 0) send(p, messageId, 0, finalStatus, "", true);
                appendHistory(p.getUUID(), "assistant", finalReply, messageId);
                AiItems.LOGGER.info("[ai_items] AI chat response player={} id={} status={} chars={}",
                        p.getName().getString(), messageId, finalStatus, len);
            });
        });
    }

    public static void send(ServerPlayer player, String messageId, int seq, String status, String chunk, boolean isFinal) {
        try {
            ServerPlayNetworking.send(player, new Payloads.AIChatResponseS2C(messageId, seq, status, chunk, isFinal));
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] AI chat send failed: {}", t.toString());
        }
    }

    public static void sendSystem(ServerPlayer player, String messageId, String text) {
        int same = 0;
        int idx = 0;
        while (idx < text.length()) {
            int end = Math.min(text.length(), idx + 180);
            boolean fin = end >= text.length();
            send(player, messageId, same++, "system", text.substring(idx, end), fin);
            idx = end;
        }
    }

    private static synchronized void appendHistory(UUID player, String role, String text, String messageId) {
        JsonObject o = new JsonObject();
        o.addProperty("role", role);
        o.addProperty("text", text);
        o.addProperty("messageId", messageId);
        o.addProperty("ts", System.currentTimeMillis());
        history(player).addLast(o);
        while (history(player).size() > 50) history(player).removeFirst();
        if (chatDir != null) {
            try {
                Files.createDirectories(chatDir);
                Path f = chatDir.resolve(player.toString() + ".jsonl");
                Files.writeString(f, JsonUtil.COMPACT.toJson(o) + "\n", StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (Exception ignored) {}
        }
    }

    public static JsonArray historyJson(UUID player) {
        JsonArray a = new JsonArray();
        synchronized (AIChatServer.class) {
            for (JsonObject o : history(player)) a.add(o);
        }
        return a;
    }
}
