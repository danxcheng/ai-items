package com.danxcheng.aiitems.client;

import com.danxcheng.aiitems.content.EffectDefinition;
import com.danxcheng.aiitems.content.Params;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 程序化 VFX 渲染后端（Renderpearl submitCustomGeometry）：几何/环/能量面/电弧/光束/冲击波。 */
public final class EffectRenderer {
    private EffectRenderer() {}

    public static void register() {
        LevelRenderEvents.COLLECT_SUBMITS.register(EffectRenderer::collect);
    }

    private static void collect(LevelRenderContext ctx) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || ClientEffects.isEmpty()) return;
        List<ClientEffects.Instance> list = ClientEffects.active();
        if (list.isEmpty()) return;
        PoseStack pose = ctx.poseStack();
        OrderedSubmitNodeCollector collector = ctx.submitNodeCollector();
        String dim = mc.level.dimension().identifier().toString();
        var camPos = ctx.levelState().cameraRenderState.pos;
        for (ClientEffects.Instance inst : list) {
            if (!inst.dimension.equals(dim)) continue;
            int elapsed = inst.elapsed(mc);
            pose.pushPose();
            pose.translate(inst.origin.x - camPos.x, inst.origin.y - camPos.y, inst.origin.z - camPos.z);
            for (EffectDefinition.Event ev : inst.def.timeline()) {
                if (elapsed < ev.start() || elapsed >= ev.start() + ev.duration()) continue;
                String op = ev.op();
                if (!(op.equals("ring") || op.equals("energy_disc") || op.equals("arc") || op.equals("beam") || op.equals("shockwave"))) continue;
                collector.submitCustomGeometry(pose, RenderTypes.LINES_TRANSLUCENT, (p, vc) ->
                        renderEvent(vc, p, inst, ev, elapsed));
            }
            pose.popPose();
        }
    }

    private static void renderEvent(VertexConsumer vc, PoseStack.Pose pose, ClientEffects.Instance inst,
                                    EffectDefinition.Event ev, int elapsed) {
        double rawT = Math.max(0, Math.min(1, (elapsed - ev.start()) / (double) ev.duration()));
        double t = ClientEffects.ease(rawT, ev.ease());
        double sinceStart = elapsed - ev.start();
        double sinceEnd = ev.start() + ev.duration() - elapsed;
        Map<String, Double> vars = Params.vars(elapsed, rawT, t, ev.duration(), inst.seed);
        Params.Composite c = Params.composite(ev.params(), inst.def.parameters(), inst.override);
        long seed = inst.seed;
        double time = elapsed;
        switch (ev.op()) {
            case "ring" -> {
                double radius = c.num("radius", vars, seed, 3.0);
                double thickness = c.num("thickness", vars, seed, 0.12);
                int segments = (int) Math.max(8, Math.min(128, Math.round(c.num("segments", vars, seed, 64))));
                String axis = c.str("axis", "y");
                double tilt = c.num("tilt", vars, seed, 0.0);
                double spin = c.num("spin", vars, seed, 1.0);
                double pulse = c.num("pulse", vars, seed, 0.0);
                double fadeIn = c.num("fade_in", vars, seed, 0.0);
                double fadeOut = c.num("fade_out", vars, seed, 0.0);
                double alpha = c.num("alpha", vars, seed, 0.8);
                int color = c.color("color", vars, 0xFF64CFFF);
                double env = env(sinceStart, sinceEnd, fadeIn, fadeOut);
                double a = alpha * env;
                double pulseScale = 1.0 + pulse * 0.06 * Math.sin(time * 0.25);
                double rr = radius * pulseScale;
                double spinRad = Math.toRadians(spin * time);
                int rings = thickness >= 0.25 ? 3 : 2;
                for (int k = 0; k < rings; k++) {
                    double off = rings == 1 ? 0 : (k - (rings - 1) / 2.0) * thickness;
                    double r = Math.max(0.05, rr + off);
                    double a2 = a * (k == rings / 2 ? 1.0 : 0.55);
                    int gr = (color >> 16) & 0xFF, gg = (color >> 8) & 0xFF, gb = color & 0xFF;
                    double prevX = 0, prevY = 0, prevZ = 0;
                    for (int i = 0; i <= segments; i++) {
                        double ang = (i % segments) * Math.PI * 2 / segments + spinRad;
                        double[] pt = ringPoint(ang, r, axis, tilt, spinRad * 0.37);
                        if (i > 0) line(vc, pose, prevX, prevY, prevZ, pt[0], pt[1], pt[2], gr, gg, gb, a2);
                        prevX = pt[0]; prevY = pt[1]; prevZ = pt[2];
                    }
                }
            }
            case "energy_disc" -> {
                double radius = c.num("radius", vars, seed, 2.5);
                double alpha = c.num("alpha", vars, seed, 0.5);
                int segments = (int) Math.max(8, Math.min(128, Math.round(c.num("segments", vars, seed, 48))));
                double spin = c.num("spin", vars, seed, -0.8);
                String axis = c.str("axis", "y");
                String style = c.str("style", "vortex");
                double fadeIn = c.num("fade_in", vars, seed, 10.0);
                double fadeOut = c.num("fade_out", vars, seed, 10.0);
                int color = c.color("color", vars, seed, 0xFFA47BFF);
                double env = env(sinceStart, sinceEnd, fadeIn, fadeOut);
                double a = alpha * env;
                int gr = (color >> 16) & 0xFF, gg = (color >> 8) & 0xFF, gb = color & 0xFF;
                double spinRad = Math.toRadians(spin * time);
                int arms = style.equals("web") ? 6 : 3;
                int steps = Math.max(12, segments / 2);
                for (int arm = 0; arm < arms; arm++) {
                    double prevX = 0, prevY = 0, prevZ = 0;
                    for (int i = 0; i <= steps; i++) {
                        double frac = i / (double) steps;
                        double ang = arm * Math.PI * 2 / arms + spinRad + frac * Math.PI * 2.2;
                        double r = radius * frac;
                        double[] pt = ringPoint(ang, r, axis, 0, 0);
                        double a2 = a * (0.3 + 0.7 * Math.sin(frac * Math.PI));
                        if (i > 0) line(vc, pose, prevX, prevY, prevZ, pt[0], pt[1], pt[2], gr, gg, gb, a2);
                        prevX = pt[0]; prevY = pt[1]; prevZ = pt[2];
                    }
                }
                for (int ring = 1; ring <= 2; ring++) {
                    double r = radius * ring / 2.1;
                    double prevX = 0, prevY = 0, prevZ = 0;
                    for (int i = 0; i <= segments; i++) {
                        double ang = (i % segments) * Math.PI * 2 / segments + spinRad * 0.3;
                        double[] pt = ringPoint(ang, r, axis, 0, 0);
                        if (i > 0) line(vc, pose, prevX, prevY, prevZ, pt[0], pt[1], pt[2], gr, gg, gb, a * 0.45);
                        prevX = pt[0]; prevY = pt[1]; prevZ = pt[2];
                    }
                }
            }
            case "arc" -> {
                double radius = c.num("radius", vars, seed, 3.0);
                int count = (int) Math.max(1, Math.min(24, Math.round(c.num("count", vars, seed, 4))));
                double jitter = c.num("jitter", vars, seed, 0.5);
                double speed = c.num("speed", vars, seed, 1.0);
                double alpha = c.num("alpha", vars, seed, 0.9);
                int color = c.color("color", vars, seed, 0xFFFFD37A);
                double env = env(sinceStart, sinceEnd, 0, 0);
                int gr = (color >> 16) & 0xFF, gg = (color >> 8) & 0xFF, gb = color & 0xFF;
                double step = Math.floor(time * Math.max(0.05, speed));
                for (int k = 0; k < count; k++) {
                    double base = hash(seed, ev.id().hashCode(), k, step) * Math.PI * 2 + Math.toRadians(speed * time * 20);
                    double span = 0.45 + hash(seed, k, 7, step) * 0.65;
                    int pts = 7;
                    double prevX = 0, prevY = 0, prevZ = 0;
                    for (int i = 0; i <= pts; i++) {
                        double frac = i / (double) pts;
                        double ang = base + span * frac;
                        double r = radius * (1.0 + (hash(seed, k, i, step) - 0.5) * 0.25 * jitter);
                        double y = (hash(seed, k, i + 99, step) - 0.5) * jitter * 1.2 * Math.sin(frac * Math.PI);
                        double[] pt = ringPoint(ang, r, "y", 0, 0);
                        pt[1] += y;
                        if (i > 0) line(vc, pose, prevX, prevY, prevZ, pt[0], pt[1], pt[2], gr, gg, gb, alpha * env * (0.5 + 0.5 * Math.sin(frac * Math.PI)));
                        prevX = pt[0]; prevY = pt[1]; prevZ = pt[2];
                    }
                }
            }
            case "beam" -> {
                double length = c.num("length", vars, seed, 20.0);
                double width = c.num("width", vars, seed, 0.3);
                double alpha = c.num("alpha", vars, seed, 0.9);
                double fadeIn = c.num("fade_in", vars, seed, 0.0);
                double fadeOut = c.num("fade_out", vars, seed, 0.0);
                int rays = (int) Math.max(1, Math.min(12, Math.round(c.num("rays", vars, seed, 6))));
                int color = c.color("color", vars, seed, 0xFF9DEBFF);
                double[] dir = c.vec3("dir", vars, seed, new double[]{0, 0, 1});
                double dl = Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
                if (dl < 1e-6) { dir[0] = 0; dir[1] = 0; dir[2] = 1; dl = 1; }
                dir[0] /= dl; dir[1] /= dl; dir[2] /= dl;
                // perpendicular basis
                double[] up = Math.abs(dir[1]) > 0.9 ? new double[]{1, 0, 0} : new double[]{0, 1, 0};
                double[] u = norm(cross(dir, up));
                double[] v = norm(cross(dir, u));
                double env = env(sinceStart, sinceEnd, fadeIn, fadeOut);
                double progress = Math.max(0.05, t);
                double len = length * progress;
                int gr = (color >> 16) & 0xFF, gg = (color >> 8) & 0xFF, gb = color & 0xFF;
                double endX = dir[0] * len, endY = dir[1] * len, endZ = dir[2] * len;
                for (int r = 0; r < rays; r++) {
                    double ang = r * Math.PI * 2 / rays;
                    double ox = (u[0] * Math.cos(ang) + v[0] * Math.sin(ang)) * width;
                    double oy = (u[1] * Math.cos(ang) + v[1] * Math.sin(ang)) * width;
                    double oz = (u[2] * Math.cos(ang) + v[2] * Math.sin(ang)) * width;
                    line(vc, pose, 0, 0, 0, endX + ox, endY + oy, endZ + oz, gr, gg, gb, alpha * env * 0.65);
                }
                line(vc, pose, 0, 0, 0, endX, endY, endZ, 255, 255, 255, alpha * env);
                line(vc, pose, dir[0] * len * 0.05, dir[1] * len * 0.05, dir[2] * len * 0.05, endX, endY, endZ, gr, gg, gb, alpha * env);
            }
            case "shockwave" -> {
                double maxR = c.num("radius", vars, seed, 8.0);
                double alpha = c.num("alpha", vars, seed, 0.8);
                int color = c.color("color", vars, seed, 0xFFFFFFFF);
                int segments = 72;
                double easeOut = 1 - Math.pow(1 - t, 2.2);
                double r = 0.4 + maxR * easeOut;
                double fade = Math.pow(1 - t, 1.4) * env(sinceStart, sinceEnd, 0, 0);
                int gr = (color >> 16) & 0xFF, gg = (color >> 8) & 0xFF, gb = color & 0xFF;
                for (int layer = 0; layer < 3; layer++) {
                    double rr = r * (1 - layer * 0.12);
                    double a2 = alpha * fade * (layer == 0 ? 1.0 : 0.5);
                    double prevX = 0, prevZ = 0;
                    for (int i = 0; i <= segments; i++) {
                        double ang = (i % segments) * Math.PI * 2 / segments;
                        double x = Math.cos(ang) * rr, z = Math.sin(ang) * rr;
                        if (i > 0) line(vc, pose, prevX, 0.08, prevZ, x, 0.08, z, gr, gg, gb, a2);
                        prevX = x; prevZ = z;
                    }
                }
            }
            default -> {}
        }
    }

    private static double env(double sinceStart, double sinceEnd, double fadeIn, double fadeOut) {
        double a = 1.0;
        if (fadeIn > 0) a = Math.min(a, Math.min(1.0, sinceStart / fadeIn));
        if (fadeOut > 0) a = Math.min(a, Math.min(1.0, sinceEnd / fadeOut));
        return Math.max(0, Math.min(1, a));
    }

    private static double[] ringPoint(double ang, double r, String axis, double tiltDeg, double extraSpin) {
        double x, y, z;
        switch (axis == null ? "y" : axis) {
            case "x" -> { x = 0; y = Math.cos(ang) * r; z = Math.sin(ang) * r; }
            case "z" -> { x = Math.cos(ang) * r; y = Math.sin(ang) * r; z = 0; }
            default -> { x = Math.cos(ang) * r; y = 0; z = Math.sin(ang) * r; }
        }
        if (tiltDeg != 0) {
            double t = Math.toRadians(tiltDeg);
            double c = Math.cos(t), s = Math.sin(t);
            double y2 = y * c - z * s;
            double z2 = y * s + z * c;
            y = y2; z = z2;
        }
        if (extraSpin != 0) {
            double c = Math.cos(extraSpin), s = Math.sin(extraSpin);
            double x2 = x * c - z * s;
            double z2 = x * s + z * c;
            x = x2; z = z2;
        }
        return new double[]{x, y, z};
    }

    private static void line(VertexConsumer vc, PoseStack.Pose pose,
                             double x1, double y1, double z1, double x2, double y2, double z2,
                             int r, int g, int b, double alpha) {
        float a = (float) Math.max(0, Math.min(1, alpha));
        vc.addVertex(pose, (float) x1, (float) y1, (float) z1).setColor(r / 255f, g / 255f, b / 255f, a).setNormal(pose, 0, 1, 0).setLineWidth(2.5f);
        vc.addVertex(pose, (float) x2, (float) y2, (float) z2).setColor(r / 255f, g / 255f, b / 255f, a).setNormal(pose, 0, 1, 0).setLineWidth(2.5f);
    }

    private static double hash(long seed, int a, int b, double c) {
        long h = seed * 0x9E3779B97F4A7C15L ^ ((long) a * 0xBF58476D1CE4E5B9L) ^ ((long) b * 0x94D049BB133111EBL) ^ Double.doubleToLongBits(c);
        h ^= (h >>> 30); h *= 0xBF58476D1CE4E5B9L; h ^= (h >>> 27); h *= 0x94D049BB133111EBL; h ^= (h >>> 31);
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double[] norm(double[] a) {
        double l = Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]);
        if (l < 1e-6) return new double[]{1, 0, 0};
        return new double[]{a[0] / l, a[1] / l, a[2] / l};
    }
}
