package com.danxcheng.aiitems.content;

import com.danxcheng.aiitems.AiItems;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 0.13 统一 ActionQueue：所有 Agent 动作（ScriptHost worker / HTTP / 后续入口）唯一入口。
 * - 有界队列（默认 64）、每玩家速率限制（5s 内 20 条）、全局每 tick 预算（默认 8 条）
 * - 入队只做形状与配额检查；出队（服务端主线程）二次校验 Capability 并原子扣减次数后才执行
 * - 动作到期（默认 2.5s 未执行）自动丢弃，避免排队后迟到执行
 * - 审计每一行动作（入队拒绝/出队拒绝/执行/超时）到 world/ai_items/action_audit.jsonl
 */
public final class ActionQueue {
    public static final class Pending {
        public final long id;
        public final UUID player;
        public final String token;
        public final String agent;
        public final String type;
        public final JsonObject payload;
        public final long enqueuedAtMs;
        public final long deadlineMs;
        public final CompletableFuture<String> result = new CompletableFuture<>();

        Pending(long id, UUID player, String token, String agent, String type, JsonObject payload, long now, long ttlMs) {
            this.id = id; this.player = player; this.token = token; this.agent = agent; this.type = type;
            this.payload = payload; this.enqueuedAtMs = now; this.deadlineMs = now + ttlMs;
        }
    }

    public static final int MAX_QUEUE = 64;
    public static final int MAX_PER_TICK = 8;
    public static final int RATE_LIMIT = 20;
    public static final long RATE_WINDOW_MS = 5000;
    public static final long QUEUE_TTL_MS = 2500;

    private static final Deque<Pending> QUEUE = new ArrayDeque<>();
    private static final Map<UUID, Deque<Long>> RATE = new HashMap<>();
    private static final List<Pending> IN_FLIGHT = new ArrayList<>();
    private static Path auditFile;
    private static long nextId = 1;
    private static long countersExecuted = 0, countersDenied = 0, countersRejected = 0, countersTimedOut = 0, countersExpired = 0;

    private ActionQueue() {}

    public static synchronized void init(MinecraftServer server) {
        QUEUE.clear();
        IN_FLIGHT.clear();
        RATE.clear();
        auditFile = server.getWorldPath(LevelResource.ROOT).resolve("ai_items").resolve("action_audit.jsonl");
        try { Files.createDirectories(auditFile.getParent()); } catch (IOException ignored) {}
        nextId = 1;
        countersExecuted = countersDenied = countersRejected = countersTimedOut = countersExpired = 0;
    }

    /** 入队（任意线程）。返回 future：null=已执行，否则拒绝原因。 */
    public static CompletableFuture<String> submit(MinecraftServer server, UUID player, String token, String agent,
                                                   String type, JsonObject action) {
        long now = System.currentTimeMillis();
        Pending p;
        synchronized (ActionQueue.class) {
            if (!type.equals("entity_move") && !type.equals("entity_look")) {
                return rejected(player, agent, type, "UNKNOWN_ACTION", now);
            }
            if (player == null) {
                return rejected(player, agent, type, "UNKNOWN_PLAYER", now);
            }
            if (QUEUE.size() >= MAX_QUEUE) {
                return rejected(player, agent, type, "QUEUE_FULL", now);
            }
            Deque<Long> ts = RATE.computeIfAbsent(player, k -> new ArrayDeque<>());
            while (!ts.isEmpty() && now - ts.peekFirst() > RATE_WINDOW_MS) ts.pollFirst();
            if (ts.size() >= RATE_LIMIT) {
                return rejected(player, agent, type, "RATE_LIMITED", now);
            }
            ts.addLast(now);
            p = new Pending(nextId++, player, token == null ? "" : token, agent == null || agent.isBlank() ? "ai" : agent,
                    type, action, now, QUEUE_TTL_MS);
            QUEUE.addLast(p);
            Audit.write(server, p, "queued", null);
        }
        return p.result;
    }

    private static CompletableFuture<String> rejected(UUID player, String agent, String type, String reason, long now) {
        synchronized (ActionQueue.class) { countersRejected++; }
        JsonObject o = new JsonObject();
        o.addProperty("ts", now); o.addProperty("id", -1);
        o.addProperty("player", player == null ? "" : player.toString());
        o.addProperty("agent", agent == null ? "ai" : agent);
        o.addProperty("type", type);
        JsonObject rec = new JsonObject();
        rec.addProperty("ts", now);
        rec.addProperty("id", -1);
        rec.addProperty("player", player == null ? "" : player.toString());
        rec.addProperty("agent", agent == null ? "ai" : agent);
        rec.addProperty("type", type);
        rec.addProperty("status", "rejected");
        rec.addProperty("reason", reason);
        Audit.writeRaw(rec);
        AiItems.LOGGER.info("[ai_items] action rejected type={} player={} reason={}", type, player, reason);
        return CompletableFuture.completedFuture(reason);
    }

    /** 每 tick 在服务端主线程执行：先处理到期项，再按预算出队并二次校验 Capability。 */
    public static void tick(MinecraftServer server) {
        long now = System.currentTimeMillis();
        List<Pending> batch = new ArrayList<>();
        synchronized (ActionQueue.class) {
            Iterator<Pending> it = QUEUE.iterator();
            while (it.hasNext()) {
                Pending p = it.next();
                if (now > p.deadlineMs) {
                    it.remove();
                    countersExpired++;
                    p.result.complete("ACTION_TIMEOUT");
                    Audit.write(server, p, "expired", "QUEUE_TTL");
                }
            }
            while (batch.size() < MAX_PER_TICK && !QUEUE.isEmpty()) {
                Pending p = QUEUE.pollFirst();
                IN_FLIGHT.add(p);
                batch.add(p);
            }
        }
        for (Pending p : batch) {
            String deny;
            try {
                deny = execute(server, p);
            } catch (Throwable t) {
                deny = "EXECUTION_ERROR: " + t;
            }
            synchronized (ActionQueue.class) {
                IN_FLIGHT.remove(p);
                if (deny == null) countersExecuted++;
                else countersDenied++;
            }
            if (deny == null) {
                Audit.write(server, p, "executed", null);
                AiItems.LOGGER.info("[ai_items] action executed id={} type={} player={} agent={}", p.id, p.type, p.player, p.agent);
            } else {
                Audit.write(server, p, "denied", deny);
                AiItems.LOGGER.info("[ai_items] action denied id={} type={} player={} agent={} reason={}", p.id, p.type, p.player, p.agent, deny);
            }
            p.result.complete(deny);
        }
    }

    /** 出队后的二次校验 + 执行；返回 null=已执行，否则拒绝原因。 */
    private static String execute(MinecraftServer server, Pending p) {
        Entity target = findTargetEntity(server, p.payload, p.token);
        String deny = CapabilityManager.consumeEntity(p.token, p.player, "ENTITY_CONTROL", target);
        if (deny != null) return deny;
        if (p.type.equals("entity_move")) {
            double dx = clamp(JsonUtil.num(p.payload, "dx", 0), -8, 8);
            double dy = clamp(JsonUtil.num(p.payload, "dy", 0), -8, 8);
            double dz = clamp(JsonUtil.num(p.payload, "dz", 0), -8, 8);
            target.setPos(target.getX() + dx, target.getY() + dy, target.getZ() + dz);
            AiItems.LOGGER.info("[ai_items] action entity_move id={} uuid={} delta=({},{},{})", p.id, target.getUUID(), dx, dy, dz);
        } else {
            float yaw = (float) clamp(JsonUtil.num(p.payload, "yaw", target.getYRot()), -180, 180);
            float pitch = (float) clamp(JsonUtil.num(p.payload, "pitch", 0), -90, 90);
            target.setYRot(yaw);
            target.setXRot(pitch);
            AiItems.LOGGER.info("[ai_items] action entity_look id={} uuid={} yaw={} pitch={}", p.id, target.getUUID(), yaw, pitch);
        }
        return null;
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    private static Entity findTargetEntity(MinecraftServer server, JsonObject action, String token) {
        String tid = JsonUtil.str(action, "target_uuid", "");
        CapabilityManager.Cap cap = CapabilityManager.find(token);
        UUID uuid = null;
        if (!tid.isBlank()) { try { uuid = UUID.fromString(tid); } catch (Exception ignored) {} }
        if (uuid == null && cap != null) uuid = cap.targetEntity;
        if (uuid == null) return null;
        for (ServerLevel lvl : server.getAllLevels()) {
            for (Entity e : lvl.getAllEntities()) if (e.getUUID().equals(uuid)) return e;
        }
        ServerPlayer pl = server.getPlayerList().getPlayer(uuid);
        return pl;
    }

    /** 取消某玩家所有未执行动作（断线/停服/撤销能力时调用）。 */
    public static synchronized int cancel(UUID player, String reason) {
        int n = 0;
        Iterator<Pending> it = QUEUE.iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            if (player == null || player.equals(p.player)) {
                it.remove();
                p.result.complete(reason);
                Audit.write(p, "cancelled", reason);
                n++;
            }
        }
        for (Pending p : new ArrayList<>(IN_FLIGHT)) {
            if (player == null || player.equals(p.player)) p.result.complete(reason);
        }
        return n;
    }

    public static synchronized JsonObject stats() {
        JsonObject o = new JsonObject();
        o.addProperty("queued", QUEUE.size());
        o.addProperty("in_flight", IN_FLIGHT.size());
        o.addProperty("max_queue", MAX_QUEUE);
        o.addProperty("max_per_tick", MAX_PER_TICK);
        o.addProperty("rate_limit", RATE_LIMIT);
        o.addProperty("rate_window_ms", RATE_WINDOW_MS);
        o.addProperty("executed", countersExecuted);
        o.addProperty("denied", countersDenied);
        o.addProperty("rejected", countersRejected);
        o.addProperty("expired", countersExpired);
        return o;
    }

    /** 审计日志写入（异步线程与主线程都可能调用；加锁保证一行完整）。 */
    private static final class Audit {
        static synchronized void write(MinecraftServer server, Pending p, String status, String reason) {
            JsonObject rec = new JsonObject();
            rec.addProperty("ts", System.currentTimeMillis());
            rec.addProperty("id", p.id);
            rec.addProperty("player", p.player == null ? "" : p.player.toString());
            rec.addProperty("agent", p.agent);
            rec.addProperty("type", p.type);
            rec.addProperty("status", status);
            if (reason != null) rec.addProperty("reason", reason);
            writeRaw(rec);
        }
        static synchronized void write(Pending p, String status, String reason) {
            JsonObject rec = new JsonObject();
            rec.addProperty("ts", System.currentTimeMillis());
            rec.addProperty("id", p.id);
            rec.addProperty("player", p.player == null ? "" : p.player.toString());
            rec.addProperty("agent", p.agent);
            rec.addProperty("type", p.type);
            rec.addProperty("status", status);
            if (reason != null) rec.addProperty("reason", reason);
            writeRaw(rec);
        }
        static synchronized void writeRaw(JsonObject rec) {
            if (auditFile == null) return;
            try {
                Files.writeString(auditFile, JsonUtil.COMPACT.toJson(rec) + "\n", StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (IOException ignored) {}
        }
    }
}
