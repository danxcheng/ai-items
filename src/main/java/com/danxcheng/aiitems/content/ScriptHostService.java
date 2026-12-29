package com.danxcheng.aiitems.content;

import com.danxcheng.aiitems.AiItems;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.LevelResource;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 外部进程 ScriptHost（0.12 安全探针）：
 * 只读 snapshot -> 受限 Python worker（AST 白名单 + 独立进程 + 超时强杀）-> ActionIntent JSON
 * -> 服务端 ActionQueue 逐条 Capability 校验后执行。脚本永远拿不到 Java/Minecraft 对象。
 */
public final class ScriptHostService {
    private ScriptHostService() {}
    private static Path workerPath;
    private static String isolationMode = "none";
    private static final int MAX_STDOUT = 65536;

    public static synchronized void init(MinecraftServer server) {
        Path dir = server.getWorldPath(LevelResource.ROOT).resolve("ai_items").resolve("scripts");
        try {
            Files.createDirectories(dir);
            workerPath = dir.resolve("script_host_worker.py");
            try (InputStream in = ScriptHostService.class.getResourceAsStream("/ai_items/script_host_worker.py")) {
                if (in == null) throw new IllegalStateException("worker resource missing");
                Files.write(workerPath, in.readAllBytes());
            }
            isolationMode = detectIsolation();
            AiItems.LOGGER.info("[ai_items] script host worker ready at {} isolation={}", workerPath, isolationMode);
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] script host init failed: {}", t.toString());
        }
    }

    public static JsonObject probe(MinecraftServer server, JsonObject body) {
        List<JsonObject> errors = new ArrayList<>();
        JsonObject snapshot = JsonUtil.obj(body, "snapshot");
        if (snapshot == null) snapshot = buildSnapshot(server, JsonUtil.str(body, "player", ""));
        int timeoutMs = Math.max(200, Math.min(JsonUtil.i(body, "timeout_ms", 1500), 10000));
        int maxActions = Math.max(1, Math.min(JsonUtil.i(body, "max_actions", 8), 16));
        String script = JsonUtil.str(body, "script", "");
        JsonObject req = new JsonObject();
        req.addProperty("script", script);
        req.add("snapshot", snapshot);
        req.addProperty("max_actions", maxActions);

        JsonObject workerRes = runWorker(req, timeoutMs);
        if (workerRes.has("timed_out") && workerRes.get("timed_out").getAsBoolean()) {
            JsonObject out = new JsonObject();
            out.addProperty("ok", false);
            out.addProperty("timed_out", true);
            out.addProperty("error", "SCRIPT_TIMEOUT after " + timeoutMs + "ms (process killed)");
            return out;
        }
        if (!workerRes.has("ok") || !workerRes.get("ok").getAsBoolean()) {
            JsonObject out = workerRes;
            out.addProperty("timed_out", false);
            return out;
        }
        String capToken = JsonUtil.str(body, "capability_token", "");
        String playerName = JsonUtil.str(body, "player", "");
        ServerPlayer player = playerName.isBlank() ? null : server.getPlayerList().getPlayer(playerName);
        UUID playerUuid = player != null ? player.getUUID() : null;
        if (playerUuid == null && snapshot.has("player")) {
            String p = JsonUtil.str(snapshot.getAsJsonObject("player"), "uuid", "");
            try { playerUuid = p.isBlank() ? null : UUID.fromString(p); } catch (Exception ignored) {}
        }
        String agent = JsonUtil.str(body, "agent", "script_host");
        JsonArray results = new JsonArray();
        int executed = 0, denied = 0;
        JsonArray actions = JsonUtil.arr(workerRes, "actions");
        List<CompletableFuture<String>> futures = new ArrayList<>();
        List<String> types = new ArrayList<>();
        List<JsonObject> rawActions = new ArrayList<>();
        if (actions != null) {
            for (JsonElement el : actions) {
                if (!el.isJsonObject()) continue;
                JsonObject a = el.getAsJsonObject();
                String type = JsonUtil.str(a, "type", "");
                rawActions.add(a);
                types.add(type);
                futures.add(ActionQueue.submit(server, playerUuid, capToken, agent, type, a));
            }
        }
        long waitDeadline = System.currentTimeMillis() + 3200;
        for (int i = 0; i < futures.size(); i++) {
            String type = types.get(i);
            JsonObject r = new JsonObject();
            r.addProperty("type", type);
            String deny;
            long remain = Math.max(1, waitDeadline - System.currentTimeMillis());
            try { deny = futures.get(i).get(remain, TimeUnit.MILLISECONDS); }
            catch (Exception e) { deny = "ACTION_TIMEOUT"; }
            if (deny == null) { r.addProperty("status", "executed"); executed++; }
            else { r.addProperty("status", "denied"); r.addProperty("reason", deny); denied++; }
            results.add(r);
        }
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("timed_out", false);
        out.addProperty("isolation", isolationMode);
        out.addProperty("queue", ActionQueue.stats().get("queued").getAsInt());
        out.addProperty("executed", executed);
        out.addProperty("denied", denied);
        out.add("actions", results);
        out.add("logs", workerRes.has("logs") ? workerRes.get("logs") : new JsonArray());
        AiItems.LOGGER.info("[ai_items] script host probe player={} executed={} denied={} isolation={} timed_out=false",
                playerName, executed, denied, isolationMode);
        return out;
    }

    private static JsonObject buildSnapshot(MinecraftServer server, String playerName) {
        JsonObject snap = new JsonObject();
        JsonObject w = new JsonObject();
        w.addProperty("game_time", server.overworld().getGameTime());
        w.addProperty("dimension", "minecraft:overworld");
        snap.add("world", w);
        if (!playerName.isBlank()) {
            ServerPlayer p = server.getPlayerList().getPlayer(playerName);
            if (p != null) {
                JsonObject po = new JsonObject();
                po.addProperty("uuid", p.getUUID().toString());
                po.addProperty("name", p.getName().getString());
                po.addProperty("x", p.getX()); po.addProperty("y", p.getY()); po.addProperty("z", p.getZ());
                snap.add("player", po);
                List<Entity> near = new ArrayList<>();
                for (ServerLevel lvl : server.getAllLevels()) {
                    if (!lvl.dimension().equals(p.level().dimension())) continue;
                    for (Entity e : lvl.getAllEntities()) {
                        if (e == p) continue;
                        if (e.position().distanceTo(p.position()) <= 16) near.add(e);
                    }
                }
                JsonArray ents = new JsonArray();
                for (Entity e : near) {
                    JsonObject eo = new JsonObject();
                    eo.addProperty("uuid", e.getUUID().toString());
                    eo.addProperty("type", e.getType().toString());
                    eo.addProperty("x", e.getX()); eo.addProperty("y", e.getY()); eo.addProperty("z", e.getZ());
                    eo.addProperty("distance", e.position().distanceTo(p.position()));
                    ents.add(eo);
                }
                snap.add("nearby_entities", ents);
            }
        }
        return snap;
    }

    public static String isolationMode() { return isolationMode; }

    private static String detectIsolation() {
        if (Files.isExecutable(Path.of("/usr/bin/bwrap"))) return "bwrap";
        return "none";
    }

    private static ProcessBuilder buildWorkerCommand() {
        if (isolationMode.equals("bwrap")) {
            List<String> cmd = new ArrayList<>();
            cmd.add("/usr/bin/bwrap");
            cmd.add("--unshare-all");
            cmd.add("--die-with-parent");
            cmd.add("--new-session");
            cmd.add("--ro-bind"); cmd.add("/usr"); cmd.add("/usr");
            cmd.add("--symlink"); cmd.add("usr/lib"); cmd.add("/lib");
            cmd.add("--symlink"); cmd.add("usr/lib"); cmd.add("/lib64");
            cmd.add("--symlink"); cmd.add("usr/bin"); cmd.add("/bin");
            if (Files.exists(Path.of("/etc/ld.so.cache"))) {
                cmd.add("--ro-bind"); cmd.add("/etc/ld.so.cache"); cmd.add("/etc/ld.so.cache");
            }
            cmd.add("--proc"); cmd.add("/proc");
            cmd.add("--dev"); cmd.add("/dev");
            cmd.add("--tmpfs"); cmd.add("/tmp");
            cmd.add("--ro-bind"); cmd.add(workerPath.toString()); cmd.add("/tmp/worker.py");
            cmd.add("--chdir"); cmd.add("/tmp");
            cmd.add("--clearenv");
            cmd.add("--setenv"); cmd.add("PATH"); cmd.add("/usr/bin");
            cmd.add("--setenv"); cmd.add("PYTHONIOENCODING"); cmd.add("utf-8");
            cmd.add("--");
            if (Files.isExecutable(Path.of("/usr/bin/prlimit"))) {
                cmd.add("/usr/bin/prlimit");
                cmd.add("--cpu=5");
                cmd.add("--as=268435456");
                cmd.add("--nproc=16");
                cmd.add("--core=0");
                cmd.add("--fsize=1048576");
                cmd.add("--");
            }
            cmd.add("/usr/bin/python3");
            cmd.add("-I");
            cmd.add("/tmp/worker.py");
            return new ProcessBuilder(cmd);
        }
        // fallback: 无 bwrap 时仍用独立进程 + 清环境 + python -I（隔离降级，probe 输出 isolation=none）
        List<String> cmd = new ArrayList<>();
        if (Files.isExecutable(Path.of("/usr/bin/prlimit"))) {
            cmd.add("/usr/bin/prlimit");
            cmd.add("--cpu=5");
            cmd.add("--as=268435456");
            cmd.add("--nproc=16");
            cmd.add("--core=0");
            cmd.add("--fsize=1048576");
            cmd.add("--");
        }
        cmd.add("python3");
        cmd.add("-I");
        cmd.add(workerPath.toString());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().clear();
        pb.environment().put("PATH", "/usr/bin:/bin");
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        return pb;
    }

    private static JsonObject runWorker(JsonObject req, int timeoutMs) {
        JsonObject out = new JsonObject();
        if (workerPath == null || !Files.exists(workerPath)) {
            out.addProperty("ok", false);
            out.addProperty("error", "worker not initialized");
            return out;
        }
        Process proc = null;
        try {
            ProcessBuilder pb = buildWorkerCommand();
            proc = pb.start();
            try (OutputStream os = proc.getOutputStream()) {
                os.write(JsonUtil.COMPACT.toJson(req).getBytes(StandardCharsets.UTF_8));
            }
            boolean finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                proc.destroyForcibly();
                proc.waitFor(1, TimeUnit.SECONDS);
                out.addProperty("ok", false);
                out.addProperty("timed_out", true);
                out.addProperty("error", "SCRIPT_TIMEOUT");
                return out;
            }
            byte[] stdout = readBounded(proc.getInputStream(), MAX_STDOUT);
            byte[] stderr = readBounded(proc.getErrorStream(), 4096);
            String s = new String(stdout, StandardCharsets.UTF_8).trim();
            if (s.isEmpty()) {
                out.addProperty("ok", false);
                out.addProperty("error", "worker empty output; stderr=" + new String(stderr, StandardCharsets.UTF_8).trim());
                return out;
            }
            JsonElement parsed;
            try { parsed = JsonUtil.parse(s); } catch (Exception e) {
                out.addProperty("ok", false);
                out.addProperty("error", "worker bad json: " + s.substring(0, Math.min(200, s.length())));
                return out;
            }
            if (parsed.isJsonObject()) return parsed.getAsJsonObject();
            out.addProperty("ok", false);
            out.addProperty("error", "worker output not object");
            return out;
        } catch (Throwable t) {
            out.addProperty("ok", false);
            out.addProperty("error", t.toString());
            return out;
        } finally {
            if (proc != null && proc.isAlive()) proc.destroyForcibly();
        }
    }

    private static byte[] readBounded(InputStream in, int max) {
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0, n;
            while ((n = in.read(buf)) > 0) {
                int take = Math.min(n, max - total);
                if (take > 0) { bos.write(buf, 0, take); total += take; }
                if (total >= max) {
                    while (in.read(buf) > 0) {}
                    break;
                }
            }
            return bos.toByteArray();
        } catch (Exception e) { return new byte[0]; }
    }

}
