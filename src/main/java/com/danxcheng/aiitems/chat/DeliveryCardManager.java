package com.danxcheng.aiitems.chat;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.network.Payloads;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 交付卡片（替代 0.11 的聊天确认）：DeliveryCardS2C + nonce 校验，按钮回传 CardActionC2S。 */
public final class DeliveryCardManager {
    private DeliveryCardManager() {}
    private static final Map<String, Card> CARDS = new ConcurrentHashMap<>();
    private static Path logFile;

    public static final class Card {
        public String id, nonce, title, body, playerName;
        public UUID playerUuid;
    }

    public static void init(MinecraftServer server) {
        logFile = server.getWorldPath(LevelResource.ROOT).resolve("ai_items").resolve("cards.jsonl");
        CARDS.clear();
    }

    public static synchronized JsonObject send(MinecraftServer server, String playerName, String title, String body,
                                               String acceptLabel, String deferLabel, String cancelLabel) {
        JsonObject res = new JsonObject();
        ServerPlayer p = server.getPlayerList().getPlayer(playerName);
        if (p == null) { res.addProperty("ok", false); res.addProperty("error", "player offline: " + playerName); return res; }
        Card c = new Card();
        c.id = "card_" + UUID.randomUUID().toString().substring(0, 8);
        c.nonce = UUID.randomUUID().toString().replace("-", "");
        c.title = title == null ? "" : title;
        c.body = body == null ? "" : body;
        c.playerName = p.getName().getString();
        c.playerUuid = p.getUUID();
        CARDS.put(c.id, c);
        ServerPlayNetworking.send(p, new Payloads.DeliveryCardS2C(c.id, c.title, c.body,
                acceptLabel == null ? "立即领取" : acceptLabel,
                deferLabel == null ? "稍后" : deferLabel,
                cancelLabel == null ? "取消" : cancelLabel, c.nonce));
        res.addProperty("ok", true);
        res.addProperty("card_id", c.id);
        res.addProperty("nonce", c.nonce);
        AiItems.LOGGER.info("[ai_items] delivery card {} sent to {}: {}", c.id, c.playerName, c.title);
        return res;
    }

    public static void onAction(MinecraftServer server, ServerPlayer player, Payloads.CardActionC2S payload) {
        Card c = CARDS.get(payload.cardId());
        JsonObject rec = new JsonObject();
        rec.addProperty("card_id", payload.cardId());
        rec.addProperty("player", player.getName().getString());
        rec.addProperty("action", payload.action());
        if (c == null) {
            rec.addProperty("accepted", false); rec.addProperty("reason", "unknown_card");
        } else if (!c.playerUuid.equals(player.getUUID())) {
            rec.addProperty("accepted", false); rec.addProperty("reason", "wrong_player");
        } else if (!c.nonce.equals(payload.nonce())) {
            rec.addProperty("accepted", false); rec.addProperty("reason", "bad_nonce");
        } else if (!Set3.ACTIONS.contains(payload.action())) {
            rec.addProperty("accepted", false); rec.addProperty("reason", "bad_action");
        } else {
            rec.addProperty("accepted", true);
            CARDS.remove(c.id);
            String label = switch (payload.action()) {
                case "accept" -> "立即领取";
                case "defer" -> "稍后再说";
                case "cancel" -> "取消";
                default -> payload.action();
            };
            AIChatServer.send(player, "card:" + c.id, 0, "card", "〔" + c.title + "〕已选择：" + label, true);
            AiItems.LOGGER.info("[ai_items] card {} action={} accepted by {}", c.id, payload.action(), player.getName().getString());
        }
        try {
            if (logFile != null) {
                Files.createDirectories(logFile.getParent());
                Files.writeString(logFile, JsonUtil.COMPACT.toJson(rec) + "\n", StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (Exception ignored) {}
    }

    private static final class Set3 {
        static final java.util.Set<String> ACTIONS = java.util.Set.of("accept", "defer", "cancel");
    }
}
