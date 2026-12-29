package com.danxcheng.aiitems.effect;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.content.CapabilityManager;
import com.danxcheng.aiitems.content.EffectDefinition;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.content.Params;
import com.danxcheng.aiitems.item.SoundUtil;
import com.danxcheng.aiitems.network.Payloads;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 服务端演出会话管理器（Effect Session Manager）：
 * CREATED→PLAYING→(PAUSED)→COMPLETED/SKIPPED/CANCELLED→CLEANUP。
 * 时间轴服务端权威；客户端只收到状态（开始/暂停/停止）+ effect JSON + 起点/种子/起始 tick。
 */
public final class EffectManager {
    public static final class Instance {
        public final String instanceId;
        public final EffectDefinition def;
        public final ServerLevel level;
        public final Vec3 origin;
        public final long seed;
        public long startGameTime;
        public final UUID ownerUuid;
        public final String ownerName;
        public final JsonObject overrideObj;
        public final Map<String, JsonElement> override = new HashMap<>();
        public final java.util.Set<String> fired = new java.util.HashSet<>();
        public final Map<String, Integer> particleAcc = new HashMap<>();
        public WorldMutationJournal.Journal journal;
        public final Map<String, Identifier> postEffects = new HashMap<>();
        public final Map<String, Integer> postExpiry = new HashMap<>();
        public boolean paused = false;
        public long pausedAt = 0;
        public long pausedTotal = 0;
        public String state = "PLAYING";

        Instance(String id, EffectDefinition def, ServerLevel level, Vec3 origin, long seed, long startGameTime,
                 UUID ownerUuid, String ownerName, JsonObject overrideObj) {
            this.instanceId = id; this.def = def; this.level = level; this.origin = origin; this.seed = seed;
            this.startGameTime = startGameTime; this.ownerUuid = ownerUuid; this.ownerName = ownerName;
            this.overrideObj = overrideObj == null ? new JsonObject() : overrideObj;
            if (this.overrideObj != null) for (var e : this.overrideObj.entrySet()) this.override.put(e.getKey(), e.getValue());
        }
    }

    private static final Map<String, Instance> ACTIVE = new LinkedHashMap<>();
    private static int nextId = 1;

    private EffectManager() {}

    public static synchronized void init(MinecraftServer server) {
        ACTIVE.clear();
        WorldMutationJournal.init(server);
        nextId = 1;
    }

    public static synchronized void stopAll() {
        for (Instance inst : new ArrayList<>(ACTIVE.values())) cleanup(inst);
        ACTIVE.clear();
    }

    public static synchronized List<Instance> active() { return new ArrayList<>(ACTIVE.values()); }

    public static synchronized JsonObject play(MinecraftServer server, EffectDefinition def, ServerLevel level,
                                               Vec3 origin, ServerPlayer owner, JsonObject overrideObj) {
        JsonObject res = new JsonObject();
        if (def == null) { res.addProperty("ok", false); res.addProperty("error", "unknown effect"); return res; }
        // permission: VFX_PLAY is free; CAMERA_CONTROL / WORLD_MODIFY require capability
        if (owner != null) {
            for (String perm : def.permissions()) {
                if (perm.equals("VFX_PLAY")) continue;
                if (!CapabilityManager.hasAction(owner.getUUID(), perm)) {
                    res.addProperty("ok", false);
                    res.addProperty("error", "missing capability: " + perm);
                    return res;
                }
            }
        }
        String id = "eff_" + (nextId++);
        long seed = Math.abs(origin.hashCode() * 31L + id.hashCode()) % 1000003L;
        if (overrideObj != null && overrideObj.has("seed")) seed = JsonUtil.i(overrideObj, "seed", (int) seed);
        Instance inst = new Instance(id, def, level, origin, seed, level.getGameTime(),
                owner == null ? null : owner.getUUID(), owner == null ? "" : owner.getName().getString(), overrideObj);
        ACTIVE.put(id, inst);
        broadcast(server, inst, "PLAYING");
        AiItems.LOGGER.info("[ai_items] effect start {} id={} origin=({},{},{}) dim={} seed={} dur={}t owner={}",
                id, def.id(), String.format("%.1f", origin.x), String.format("%.1f", origin.y), String.format("%.1f", origin.z),
                level.dimension().toString(), seed, def.durationTicks(), inst.ownerName);
        res.addProperty("ok", true);
        res.addProperty("instanceId", id);
        res.addProperty("effectId", def.id().toString());
        res.addProperty("seed", seed);
        return res;
    }

    public static synchronized boolean stop(MinecraftServer server, String instanceId, String state) {
        Instance inst = ACTIVE.remove(instanceId);
        if (inst == null) return false;
        cleanup(inst);
        broadcastStop(server, inst, state);
        AiItems.LOGGER.info("[ai_items] effect {} {} ({})", state, instanceId, inst.def.id());
        return true;
    }

    public static synchronized List<String> stopAllActive(MinecraftServer server, String state) {
        List<String> ids = new ArrayList<>(ACTIVE.keySet());
        for (String id : ids) stop(server, id, state);
        return ids;
    }

    private static void cleanup(Instance inst) {
        if (inst.journal != null) {
            WorldMutationJournal.restoreNow(inst.journal);
            inst.journal = null;
        }
        if (!inst.postEffects.isEmpty()) {
            for (Map.Entry<String, Identifier> e : inst.postEffects.entrySet()) {
                Identifier id = e.getValue();
                for (ServerPlayer p : inst.level.getServer().getPlayerList().getPlayers()) {
                    try { p.removePostEffect(id); p.sendPostEffects(); } catch (Throwable ignored) {}
                }
            }
            inst.postEffects.clear();
            inst.postExpiry.clear();
        }
    }

    private static List<ServerPlayer> audience(MinecraftServer server, Instance inst) {
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.level().dimension().equals(inst.level.dimension())) out.add(p);
        }
        return out;
    }

    private static void broadcast(MinecraftServer server, Instance inst, String state) {
        String effectJson = inst.def.raw() == null ? "{}" : JsonUtil.COMPACT.toJson(inst.def.raw());
        String overrideJson = inst.overrideObj == null ? "{}" : JsonUtil.COMPACT.toJson(inst.overrideObj);
        Payloads.EffectStateS2C payload = new Payloads.EffectStateS2C(inst.instanceId, inst.def.id().toString(),
                inst.def.revision(), effectJson, inst.level.dimension().identifier().toString(),
                inst.origin.x, inst.origin.y, inst.origin.z, inst.seed, inst.startGameTime, state, overrideJson, inst.ownerName);
        for (ServerPlayer p : audience(server, inst)) {
            try { ServerPlayNetworking.send(p, payload); } catch (Throwable ignored) {}
        }
    }

    private static void broadcastStop(MinecraftServer server, Instance inst, String state) {
        String payloadJson = "{}";
        Payloads.EffectStateS2C payload = new Payloads.EffectStateS2C(inst.instanceId, inst.def.id().toString(),
                inst.def.revision(), payloadJson, inst.level.dimension().identifier().toString(),
                inst.origin.x, inst.origin.y, inst.origin.z, inst.seed, inst.startGameTime, state, "{}", inst.ownerName);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            try { ServerPlayNetworking.send(p, payload); } catch (Throwable ignored) {}
        }
    }

    public static synchronized void sendActiveTo(MinecraftServer server, ServerPlayer player) {
        for (Instance inst : ACTIVE.values()) {
            if (!player.level().dimension().equals(inst.level.dimension())) continue;
            String effectJson = inst.def.raw() == null ? "{}" : JsonUtil.COMPACT.toJson(inst.def.raw());
            String overrideJson = inst.overrideObj == null ? "{}" : JsonUtil.COMPACT.toJson(inst.overrideObj);
            try {
                ServerPlayNetworking.send(player, new Payloads.EffectStateS2C(inst.instanceId, inst.def.id().toString(),
                        inst.def.revision(), effectJson, inst.level.dimension().identifier().toString(),
                        inst.origin.x, inst.origin.y, inst.origin.z, inst.seed, inst.startGameTime, inst.paused ? "PAUSED" : "PLAYING",
                        overrideJson, inst.ownerName));
            } catch (Throwable ignored) {}
        }
    }

    public static synchronized void tick(MinecraftServer server) {
        WorldMutationJournal.tick(server.overworld());
        // For non-overworld levels, tick those too
        for (ServerLevel lvl : server.getAllLevels()) {
            if (lvl != server.overworld()) WorldMutationJournal.tick(lvl);
        }
        if (ACTIVE.isEmpty()) return;
        List<String> done = new ArrayList<>();
        for (Instance inst : new ArrayList<>(ACTIVE.values())) {
            if (inst.paused) continue;
            long elapsedLong = inst.level.getGameTime() - inst.startGameTime - inst.pausedTotal;
            if (elapsedLong < 0) continue;
            int dur = inst.def.durationTicks();
            if (elapsedLong >= dur) {
                if (!inst.def.loop()) {
                    done.add(inst.instanceId);
                    continue;
                }
                // completed one loop: restore journal & reset fired
                if (inst.journal != null) { WorldMutationJournal.restoreNow(inst.journal); inst.journal = null; }
                inst.fired.clear();
                inst.particleAcc.clear();
                inst.startGameTime = inst.level.getGameTime();
                inst.pausedTotal = 0;
                elapsedLong = 0;
            }
            int elapsed = (int) elapsedLong;
            long seed = inst.seed;
            // release finished post effects
            var peIt = inst.postExpiry.entrySet().iterator();
            while (peIt.hasNext()) {
                var pe = peIt.next();
                if (elapsed >= pe.getValue()) {
                    Identifier pid = inst.postEffects.remove(pe.getKey());
                    peIt.remove();
                    if (pid != null) {
                        for (ServerPlayer pl : audience(server, inst)) {
                            try { pl.removePostEffect(pid); pl.sendPostEffects(); } catch (Throwable ignored) {}
                        }
                    }
                }
            }
            for (EffectDefinition.Event ev : inst.def.timeline()) {
                if (elapsed < ev.start() || elapsed >= ev.start() + ev.duration()) {
                    if (ev.op().equals("particles")) continue;
                    continue;
                }
                String key = ev.id();
                if (!inst.fired.contains(key)) {
                    inst.fired.add(key);
                    dispatchStart(server, inst, ev, elapsed, seed);
                }
                if (ev.op().equals("particles")) {
                    int acc = inst.particleAcc.getOrDefault(key, 0) + 1;
                    int interval = 6;
                    if (acc >= interval) {
                        inst.particleAcc.put(key, 0);
                        dispatchParticles(server, inst, ev, elapsed, seed, false);
                    } else {
                        inst.particleAcc.put(key, acc);
                    }
                }
            }
        }
        for (String id : done) {
            Instance inst = ACTIVE.remove(id);
            if (inst == null) continue;
            cleanup(inst);
            broadcastStop(server, inst, "COMPLETED");
            AiItems.LOGGER.info("[ai_items] effect COMPLETED {} ({})", id, inst.def.id());
        }
    }

    private static Map<String, Double> vars(int elapsed, EffectDefinition.Event ev, long seed, int dur) {
        double rawT = ev.duration() <= 0 ? 1 : Math.max(0, Math.min(1, (elapsed - ev.start()) / (double) ev.duration()));
        double eased = ease(rawT, ev.ease());
        return Params.vars(elapsed, rawT, eased, dur, seed);
    }

    public static double ease(double t, String ease) {
        return switch (ease == null ? "linear" : ease) {
            case "in_quad" -> t * t;
            case "out_quad" -> 1 - (1 - t) * (1 - t);
            case "in_out_cubic" -> t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
            default -> t;
        };
    }

    private static void dispatchStart(MinecraftServer server, Instance inst, EffectDefinition.Event ev, int elapsed, long seed) {
        Map<String, Double> vars = vars(elapsed, ev, seed, inst.def.durationTicks());
        Params.Composite c = Params.composite(ev.params(), inst.def.parameters(), inst.override);
        ServerLevel level = inst.level;
        switch (ev.op()) {
            case "sound" -> {
                String sound = c.str("sound", "minecraft:block.amethyst_block.chime");
                float vol = (float) c.num("volume", vars, seed, 0.8);
                float pitch = (float) c.num("pitch", vars, seed, 1.0);
                level.playSound(null, inst.origin.x, inst.origin.y, inst.origin.z, SoundUtil.sound(sound),
                        SoundSource.MASTER, vol, pitch);
            }
            case "particles" -> dispatchParticles(server, inst, ev, elapsed, seed, true);
            case "world_fill" -> {
                if (inst.journal == null) inst.journal = WorldMutationJournal.create(level);
                String shape = c.str("shape", "sphere");
                double radius = c.num("radius", vars, seed, 3.0);
                String block = c.str("block", "minecraft:stone");
                double yoff = c.num("y_offset", vars, seed, 0.0);
                WorldMutationJournal.queueFill(inst.journal, inst.origin.x, inst.origin.y + yoff, inst.origin.z, radius, shape, block);
                AiItems.LOGGER.info("[ai_items] world_fill id={} shape={} radius={} block={} queued={}",
                        inst.instanceId, shape, radius, block, inst.journal.pending.size());
            }
            case "world_restore" -> {
                if (inst.journal != null) WorldMutationJournal.requestRestore(inst.journal);
            }
            case "post_tint", "post_vignette" -> {
                String post = c.str("post_effect", "");
                if (!post.isBlank()) {
                    Identifier pid = Identifier.tryParse(post);
                    if (pid != null) {
                        for (ServerPlayer pl : audience(server, inst)) {
                            try { pl.addPostEffect(pid); pl.sendPostEffects(); } catch (Throwable t) { AiItems.LOGGER.warn("[ai_items] post effect apply failed: {}", t.toString()); }
                        }
                        inst.postEffects.put(ev.id(), pid);
                        inst.postExpiry.put(ev.id(), ev.start() + ev.duration());
                        AiItems.LOGGER.info("[ai_items] post effect {} applied for {}t to {}", pid, ev.duration(), inst.instanceId);
                    }
                }
            }
            default -> {}
        }
    }

    private static void dispatchParticles(MinecraftServer server, Instance inst, EffectDefinition.Event ev, int elapsed, long seed, boolean first) {
        Map<String, Double> vars = vars(elapsed, ev, seed, inst.def.durationTicks());
        Params.Composite c = Params.composite(ev.params(), inst.def.parameters(), inst.override);
        String particle = c.str("particle", "end_rod");
        int totalCount = (int) Math.round(c.num("count", vars, seed, 40));
        long bursts = Math.max(1, ev.duration() / 6);
        int per = first ? Math.max(1, totalCount / (int) bursts) : Math.max(1, totalCount / (int) bursts);
        double radius = c.num("radius", vars, seed, 3.0);
        double speed = c.num("speed", vars, seed, 0.02);
        double yoff = c.num("y_offset", vars, seed, 0.0);
        net.minecraft.core.particles.ParticleOptions type = SoundUtil.particle(particle);
        inst.level.sendParticles(type, inst.origin.x, inst.origin.y + yoff, inst.origin.z,
                Math.min(per, 120), radius, Math.min(radius, 2.0), radius, speed);
    }
}
