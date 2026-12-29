package com.danxcheng.aiitems.client;

import com.danxcheng.aiitems.content.EffectDefinition;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.content.Params;
import com.danxcheng.aiitems.network.Payloads;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 客户端演出状态：服务端只发状态变化；本地按世界时间推算进度。 */
public final class ClientEffects {
    private ClientEffects() {}

    public static final class Instance {
        public String instanceId;
        public EffectDefinition def;
        public String dimension;
        public Vec3 origin;
        public long seed;
        public long startGameTime;
        public String state;
        public Map<String, JsonElement> override = new HashMap<>();

        public int elapsed(Minecraft mc) {
            if (mc.level == null) return 0;
            long e = mc.level.getGameTime() - startGameTime;
            if (e < 0) e = 0;
            int dur = Math.max(1, def.durationTicks());
            if (def.loop()) e = e % dur;
            return (int) Math.min(e, dur);
        }
    }

    private static final Map<String, Instance> ACTIVE = new LinkedHashMap<>();

    public static synchronized List<Instance> active() { return new ArrayList<>(ACTIVE.values()); }
    public static synchronized boolean isEmpty() { return ACTIVE.isEmpty(); }

    public static void registerReceivers() {
        ClientPlayNetworking.registerGlobalReceiver(Payloads.EffectStateS2C.TYPE, (payload, ctx) ->
                ctx.client().execute(() -> onState(payload)));
    }

    private static synchronized void onState(Payloads.EffectStateS2C p) {
        String state = p.state();
        if (state.equals("STOP") || state.equals("COMPLETED") || state.equals("SKIPPED") || state.equals("CANCELLED")) {
            ACTIVE.remove(p.instanceId());
            return;
        }
        if (p.effectJson() == null || p.effectJson().isBlank()) return;
        try {
            EffectDefinition def = EffectDefinition.fromJson(JsonUtil.parseObj(p.effectJson()), p.revision());
            Instance inst = new Instance();
            inst.instanceId = p.instanceId();
            inst.def = def;
            inst.dimension = p.dimension();
            inst.origin = new Vec3(p.x(), p.y(), p.z());
            inst.seed = p.seed();
            inst.startGameTime = p.startGameTime();
            inst.state = state;
            if (p.overrideJson() != null && !p.overrideJson().isBlank()) {
                JsonObject ov = JsonUtil.parseObj(p.overrideJson());
                for (var e : ov.entrySet()) inst.override.put(e.getKey(), e.getValue());
            }
            ACTIVE.put(p.instanceId(), inst);
        } catch (Throwable ignored) {}
    }

    public static void clear() { ACTIVE.clear(); }

    public static double ease(double t, String ease) {
        return switch (ease == null ? "linear" : ease) {
            case "in_quad" -> t * t;
            case "out_quad" -> 1 - (1 - t) * (1 - t);
            case "in_out_cubic" -> t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
            default -> t;
        };
    }

    // ---------- camera override ----------
    public static final class CameraOverride {
        public Vec3 pos;
        public float xRot, yRot;
    }

    private static boolean sameDim(Instance inst, Minecraft mc) {
        if (mc.level == null) return false;
        return mc.level.dimension().identifier().toString().equals(inst.dimension);
    }

    public static CameraOverride cameraOverride(Minecraft mc) {
        List<Instance> list;
        synchronized (ClientEffects.class) { list = new ArrayList<>(ACTIVE.values()); }
        for (Instance inst : list) {
            if (!sameDim(inst, mc)) continue;
            int elapsed = inst.elapsed(mc);
            for (EffectDefinition.Event ev : inst.def.timeline()) {
                if (!ev.op().equals("camera_path")) continue;
                if (elapsed < ev.start() || elapsed >= ev.start() + ev.duration()) continue;
                double rawT = (elapsed - ev.start()) / (double) ev.duration();
                double t = ease(Math.max(0, Math.min(1, rawT)), ev.ease());
                Map<String, Double> vars = Params.vars(elapsed, rawT, t, ev.duration(), inst.seed);
                Params.Composite c = Params.composite(ev.params(), inst.def.parameters(), inst.override);
                double[] from = c.vec3("from", vars, inst.seed, new double[]{0, 2, 6});
                double[] to = c.vec3("to", vars, inst.seed, new double[]{0, 4, 10});
                double[] look = c.vec3("look_at", vars, inst.seed, new double[]{0, 0, 0});
                double px = inst.origin.x + from[0] + (to[0] - from[0]) * t;
                double py = inst.origin.y + from[1] + (to[1] - from[1]) * t;
                double pz = inst.origin.z + from[2] + (to[2] - from[2]) * t;
                double tx = inst.origin.x + look[0];
                double ty = inst.origin.y + look[1];
                double tz = inst.origin.z + look[2];
                double dx = tx - px, dy = ty - py, dz = tz - pz;
                double horiz = Math.sqrt(dx * dx + dz * dz);
                float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                float pitch = (float) Math.toDegrees(Math.atan2(-dy, horiz));
                CameraOverride o = new CameraOverride();
                o.pos = new Vec3(px, py, pz);
                o.yRot = yaw;
                o.xRot = pitch;
                return o;
            }
        }
        return null;
    }

    public static void applyCamera(CameraRenderState state) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        CameraOverride o = cameraOverride(mc);
        if (o == null) return;
        state.pos = o.pos;
        state.xRot = o.xRot;
        state.yRot = o.yRot;
        state.blockPos = new net.minecraft.core.BlockPos((int) Math.floor(o.pos.x), (int) Math.floor(o.pos.y), (int) Math.floor(o.pos.z));
        state.orientation.set(new Quaternionf().rotationYXZ((float) Math.PI - o.yRot * 0.017453292f, -o.xRot * 0.017453292f, 0));
        state.viewRotationMatrix.set(new Matrix4f().rotation(new Quaternionf(state.orientation).conjugate()));
        state.isFirstPerson = false;
    }

    // ---------- HUD post overlay (post_tint / post_vignette) ----------
    public static final class PostState {
        public int tintArgb = 0;
        public int tintColor = 0;
        public double tintAlpha = 0;
        public int vignetteColor = 0;
        public double vignetteStrength = 0;
    }

    public static PostState postState(Minecraft mc) {
        PostState out = new PostState();
        if (mc == null || mc.level == null) return out;
        List<Instance> list;
        synchronized (ClientEffects.class) { list = new ArrayList<>(ACTIVE.values()); }
        for (Instance inst : list) {
            if (!sameDim(inst, mc)) continue;
            int elapsed = inst.elapsed(mc);
            for (EffectDefinition.Event ev : inst.def.timeline()) {
                if (!ev.op().equals("post_tint") && !ev.op().equals("post_vignette")) continue;
                if (elapsed < ev.start() || elapsed >= ev.start() + ev.duration()) continue;
                double rawT = (elapsed - ev.start()) / (double) ev.duration();
                double t = ease(Math.max(0, Math.min(1, rawT)), ev.ease());
                Map<String, Double> vars = Params.vars(elapsed, rawT, t, ev.duration(), inst.seed);
                Params.Composite c = Params.composite(ev.params(), inst.def.parameters(), inst.override);
                if (ev.op().equals("post_tint")) {
                    out.tintColor = c.color("color", vars, 0xFF64CFFF);
                    double base = c.num("alpha", vars, inst.seed, 0.15);
                    out.tintAlpha = Math.max(out.tintAlpha, base * Math.min(1, t * 4) * Math.min(1, (1 - t) * 4));
                } else {
                    out.vignetteColor = c.color("color", vars, 0xFF000000);
                    out.vignetteStrength = Math.max(out.vignetteStrength, c.num("strength", vars, inst.seed, 0.5));
                }
            }
        }
        return out;
    }
}
