package com.danxcheng.aiitems.content;

import com.danxcheng.aiitems.AiItems;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 0.12 Capability Token：绑定玩家/Agent/目标实体/动作集合/范围/TTL/次数，可撤销；不依赖 OP。 */
public final class CapabilityManager {
    public static final class Cap {
        public String token;
        public UUID player;
        public String agent = "ai";
        public UUID targetEntity; // null = 玩家级能力（WORLD_MODIFY / CAMERA_CONTROL 等）
        public Set<String> actions = new LinkedHashSet<>();
        public double radius = 16;
        public long expiresAtMs;
        public int maxUses = 8;
        public int uses = 0;
        public boolean revoked = false;

        public JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("token", token);
            o.addProperty("player", player == null ? "" : player.toString());
            o.addProperty("agent", agent);
            o.addProperty("target_uuid", targetEntity == null ? "" : targetEntity.toString());
            JsonArray a = new JsonArray();
            for (String s : actions) a.add(s);
            o.add("actions", a);
            o.addProperty("radius", radius);
            o.addProperty("expires_at_ms", expiresAtMs);
            o.addProperty("max_uses", maxUses);
            o.addProperty("uses", uses);
            o.addProperty("revoked", revoked);
            return o;
        }

        public static Cap fromJson(JsonObject o) {
            Cap c = new Cap();
            c.token = JsonUtil.str(o, "token", "");
            String p = JsonUtil.str(o, "player", "");
            try { c.player = p.isBlank() ? null : UUID.fromString(p); } catch (Exception e) { c.player = null; }
            c.agent = JsonUtil.str(o, "agent", "ai");
            String t = JsonUtil.str(o, "target_uuid", "");
            try { c.targetEntity = t.isBlank() ? null : UUID.fromString(t); } catch (Exception e) { c.targetEntity = null; }
            for (String s : JsonUtil.strList(o, "actions")) c.actions.add(s);
            c.radius = JsonUtil.num(o, "radius", 16);
            c.expiresAtMs = (long) JsonUtil.num(o, "expires_at_ms", 0);
            c.maxUses = JsonUtil.i(o, "max_uses", 8);
            c.uses = JsonUtil.i(o, "uses", 0);
            c.revoked = JsonUtil.bool(o, "revoked", false);
            return c;
        }
    }

    private static final Map<String, Cap> CAPS = new LinkedHashMap<>();
    private static final SecureRandom RNG = new SecureRandom();
    private static Path storeFile;

    private CapabilityManager() {}

    public static synchronized void init(MinecraftServer server) {
        CAPS.clear();
        storeFile = server.getWorldPath(LevelResource.ROOT).resolve("ai_items").resolve("capabilities.json");
        try {
            if (Files.exists(storeFile)) {
                var arr = JsonUtil.parse(Files.readString(storeFile));
                if (arr.isJsonArray()) {
                    for (var e : arr.getAsJsonArray()) if (e.isJsonObject()) {
                        Cap c = Cap.fromJson(e.getAsJsonObject());
                        if (!c.token.isBlank()) CAPS.put(c.token, c);
                    }
                }
            }
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] load capabilities: {}", t.toString());
        }
        AiItems.LOGGER.info("[ai_items] capability store loaded: {} tokens", CAPS.size());
    }

    public static synchronized void save() {
        if (storeFile == null) return;
        try {
            JsonArray arr = new JsonArray();
            for (Cap c : CAPS.values()) arr.add(c.toJson());
            JsonUtil.writeObj(storeFile, arr);
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] save capabilities: {}", t.toString());
        }
    }

    public static synchronized Cap issue(UUID player, UUID targetEntity, Set<String> actions, double radius,
                                         long ttlSeconds, int maxUses, String agent) {
        Cap c = new Cap();
        byte[] b = new byte[12];
        RNG.nextBytes(b);
        StringBuilder sb = new StringBuilder("cap_");
        for (byte x : b) sb.append(String.format("%02x", x));
        c.token = sb.toString();
        c.player = player;
        c.agent = agent == null || agent.isBlank() ? "ai" : agent;
        c.targetEntity = targetEntity;
        c.actions.addAll(actions);
        c.radius = Math.max(0.5, Math.min(radius, 128));
        c.expiresAtMs = System.currentTimeMillis() + Math.max(1, ttlSeconds) * 1000L;
        c.maxUses = Math.max(1, Math.min(maxUses, 1000));
        CAPS.put(c.token, c);
        save();
        AiItems.LOGGER.info("[ai_items] capability issued player={} target={} actions={} ttl={}s uses={} token={}",
                player, targetEntity, actions, ttlSeconds, c.maxUses, c.token.substring(0, Math.min(12, c.token.length())) + "...");
        return c;
    }

    public static synchronized Cap find(String token) {
        return token == null ? null : CAPS.get(token);
    }

    public static synchronized boolean revoke(String token) {
        Cap c = CAPS.get(token);
        if (c == null) return false;
        c.revoked = true;
        ActionQueue.cancel(c.player, "CAPABILITY_REVOKED");
        save();
        AiItems.LOGGER.info("[ai_items] capability revoked token={} player={} target={}",
                token.substring(0, Math.min(12, token.length())) + "...", c.player, c.targetEntity);
        return true;
    }

    public static synchronized JsonObject list() {
        JsonObject o = new JsonObject();
        JsonArray arr = new JsonArray();
        for (Cap c : CAPS.values()) arr.add(c.toJson());
        o.add("capabilities", arr);
        return o;
    }

    /** 玩家级能力（目标实体为空），例如 WORLD_MODIFY / CAMERA_CONTROL / VFX_PLAY。 */
    public static synchronized boolean hasAction(UUID player, String action) {
        if (player == null) return false;
        long now = System.currentTimeMillis();
        for (Cap c : CAPS.values()) {
            if (c.revoked || c.targetEntity != null) continue;
            if (!player.equals(c.player)) continue;
            if (c.expiresAtMs <= now || c.uses >= c.maxUses) continue;
            if (c.actions.contains(action)) return true;
        }
        return false;
    }

    /** 消费实体控制能力：检查 token/玩家/动作/目标/过期/次数/范围。返回 null 表示通过，否则是拒绝原因。 */
    public static synchronized String consumeEntity(String token, UUID player, String action, Entity target) {
        Cap c = CAPS.get(token);
        if (c == null) return "UNKNOWN_TOKEN";
        if (c.revoked) return "REVOKED";
        if (System.currentTimeMillis() > c.expiresAtMs) return "EXPIRED";
        if (player == null || !player.equals(c.player)) return "WRONG_PLAYER";
        if (!c.actions.contains(action)) return "ACTION_NOT_GRANTED";
        if (c.uses >= c.maxUses) return "USES_EXHAUSTED";
        if (target == null) return "TARGET_NOT_FOUND";
        if (c.targetEntity != null && !c.targetEntity.equals(target.getUUID())) return "WRONG_TARGET";
        ServerPlayer sp = target.level().getServer() == null ? null : target.level().getServer().getPlayerList().getPlayer(player);
        if (sp != null) {
            double dist = sp.position().distanceTo(target.position());
            if (dist > c.radius) return "OUT_OF_RANGE(" + String.format("%.1f", dist) + ">" + String.format("%.1f", c.radius) + ")";
        }
        c.uses++;
        save();
        return null;
    }
}
