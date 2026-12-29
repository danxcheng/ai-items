package com.danxcheng.aiitems.http;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.block.GenericBlockEntity;
import com.danxcheng.aiitems.chat.AIChatServer;
import com.danxcheng.aiitems.chat.DeliveryCardManager;
import com.danxcheng.aiitems.content.ActionQueue;
import com.danxcheng.aiitems.content.CapabilityManager;
import com.danxcheng.aiitems.content.ContentDefinition;
import com.danxcheng.aiitems.content.ContentStore;
import com.danxcheng.aiitems.content.EffectDefinition;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.content.ScriptHostService;
import com.danxcheng.aiitems.effect.EffectManager;
import com.danxcheng.aiitems.effect.WorldMutationJournal;
import com.danxcheng.aiitems.staging.StagingManager;
import com.danxcheng.aiitems.entity.GenericEntity;
import com.danxcheng.aiitems.item.ItemFactory;
import com.danxcheng.aiitems.registry.ModBlocks;
import com.danxcheng.aiitems.registry.ModEntities;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 仅监听 127.0.0.1 的管理 API（Bearer token）：内容发布/回滚、播放特效、发物品/方块/实体、能力、脚本宿主、卡片。 */
public final class HttpApiServer {
    private static final int MAX_REQUEST_BYTES = 1024 * 1024;
    private static HttpApiServer instance;

    private final MinecraftServer mc;
    private final String token;
    private final ServerSocket serverSocket;
    private final ExecutorService pool;
    private final Thread acceptThread;
    private volatile boolean running = true;

    private HttpApiServer(MinecraftServer mc, String token, ServerSocket serverSocket) {
        this.mc = mc; this.token = token; this.serverSocket = serverSocket;
        this.pool = new ThreadPoolExecutor(2, 4, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32), r -> {
            Thread t = new Thread(r, "ai-items-http"); t.setDaemon(true); return t;
        }, new ThreadPoolExecutor.AbortPolicy());
        this.acceptThread = new Thread(this::acceptLoop, "ai-items-http-accept");
        this.acceptThread.setDaemon(true);
    }

    public static synchronized void start(MinecraftServer server) {
        if (instance != null) return;
        AiItemsConfig.Loaded cfg = AiItemsConfig.loadOrCreate();
        if (!cfg.httpEnabled()) return;
        try {
            ServerSocket socket = new ServerSocket();
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), cfg.httpPort()));
            HttpApiServer srv = new HttpApiServer(server, cfg.httpToken(), socket);
            instance = srv;
            srv.acceptThread.start();
            AiItems.LOGGER.info("[ai_items] HTTP API listening on http://127.0.0.1:{}/api/v1 (token in {})",
                    cfg.httpPort(), AiItemsConfig.configFile());
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] HTTP API failed to start: {}", t.toString());
        }
    }

    public static synchronized void stop() {
        if (instance == null) return;
        HttpApiServer srv = instance; instance = null; srv.running = false;
        try { srv.serverSocket.close(); } catch (IOException ignored) {}
        srv.pool.shutdownNow();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                try { pool.execute(() -> handle(socket)); }
                catch (RejectedExecutionException rej) {
                    try (socket) { send(socket.getOutputStream(), 503, err("server busy")); } catch (IOException ignored) {}
                }
            } catch (SocketException e) { break; }
            catch (IOException e) { if (running) AiItems.LOGGER.warn("[ai_items] HTTP accept: {}", e.toString()); }
        }
    }

    private void handle(Socket socket) {
        try (Socket sock = socket) {
            sock.setSoTimeout(15000);
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isBlank()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) { send(out, 400, err("bad request line")); return; }
            String method = parts[0].toUpperCase(Locale.ROOT);
            String target = parts[1];
            String path = target.contains("?") ? target.substring(0, target.indexOf('?')) : target;
            Map<String, String> headers = new LinkedHashMap<>();
            while (true) {
                String line = readLine(in);
                if (line == null || line.isEmpty()) break;
                int idx = line.indexOf(':');
                if (idx > 0) headers.put(line.substring(0, idx).trim().toLowerCase(Locale.ROOT), line.substring(idx + 1).trim());
            }
            int contentLength = 0;
            String cl = headers.get("content-length");
            if (cl != null) {
                try { contentLength = Integer.parseInt(cl); } catch (NumberFormatException e) { send(out, 400, err("bad content-length")); return; }
            }
            if (contentLength < 0 || contentLength > MAX_REQUEST_BYTES) { send(out, 413, err("request too large")); return; }
            byte[] bodyBytes = in.readNBytes(contentLength);
            String bodyStr = new String(bodyBytes, StandardCharsets.UTF_8);
            if (!path.equals("/health")) {
                String auth = headers.getOrDefault("authorization", "");
                if (!auth.equals("Bearer " + token)) { send(out, 401, err("unauthorized")); return; }
            }
            JsonObject body = new JsonObject();
            if (!bodyStr.isBlank()) {
                try {
                    JsonElement e = JsonUtil.parse(bodyStr);
                    if (e.isJsonObject()) body = e.getAsJsonObject();
                    else { send(out, 400, err("body must be JSON object")); return; }
                } catch (Exception e) { send(out, 400, err("bad JSON: " + e.getMessage())); return; }
            }
            requireServer();
            int[] status = {200};
            JsonObject resp = route(method, path, body, status);
            send(out, status[0], JsonUtil.COMPACT.toJson(resp));
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] HTTP handler error: {}", t.toString());
        }
    }

    private void requireServer() {
        if (mc == null) throw new IllegalStateException("no server");
    }

    private JsonObject route(String method, String path, JsonObject body, int[] status) {
        try {
            return switch (path) {
                case "/health" -> health();
                case "/api/v1/content" -> ContentStore.listing();
                case "/api/v1/content/publish" -> publish(body, status);
                case "/api/v1/content/validate" -> ContentStore.validateOnly(body);
                case "/api/v1/content/rollback" -> rollback(status);
                case "/api/v1/effects/play" -> playEffect(body, status);
                case "/api/v1/effects/stop" -> stopEffect(body);
                case "/api/v1/items/give" -> giveItem(body, status);
                case "/api/v1/blocks/place" -> placeBlock(body, status);
                case "/api/v1/entities/spawn" -> spawnEntity(body, status);
                case "/api/v1/capabilities" -> method.equals("GET") ? CapabilityManager.list() : issueCapability(body, status);
                case "/api/v1/capabilities/revoke" -> revokeCapability(body);
                case "/api/v1/script_host/probe" -> ScriptHostService.probe(mc, body);
                case "/api/v1/staging/prepare" -> prepareStaging(body, status);
                case "/api/v1/staging/status" -> StagingManager.status(JsonUtil.str(body, "id", ""));
                case "/api/v1/cards" -> sendCard(body, status);
                case "/api/v1/players" -> players();
                default -> { status[0] = 404; yield err("not found: " + path); }
            };
        } catch (IllegalArgumentException e) {
            status[0] = 400;
            return err(e.getMessage());
        } catch (Throwable t) {
            status[0] = 500;
            AiItems.LOGGER.warn("[ai_items] HTTP route {} error: {}", path, t.toString());
            return err("internal error: " + t);
        }
    }

    private JsonObject health() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("version", AiItems.VERSION);
        o.addProperty("content_revision", ContentStore.revision());
        o.addProperty("definitions", ContentStore.definitions().size());
        o.addProperty("effects", ContentStore.effects().size());
        o.addProperty("players", mc == null ? 0 : mc.getPlayerList().getPlayers().size());
        o.addProperty("active_effects", EffectManager.active().size());
        o.add("action_queue", ActionQueue.stats());
        o.add("world_journal", WorldMutationJournal.stats());
        o.addProperty("script_host_isolation", ScriptHostService.isolationMode());
        return o;
    }

    private JsonObject publish(JsonObject body, int[] status) {
        JsonObject res = callSync(() -> ContentStore.publish(mc, body));
        if (!res.has("ok") || !res.get("ok").getAsBoolean()) status[0] = 400;
        return res;
    }

    private JsonObject rollback(int[] status) {
        JsonObject res = callSync(() -> ContentStore.rollback(mc));
        if (!res.has("ok") || !res.get("ok").getAsBoolean()) status[0] = 400;
        return res;
    }

    private JsonObject playEffect(JsonObject body, int[] status) {
        String idStr = JsonUtil.str(body, "id", "");
        Identifier id = Identifier.tryParse(idStr);
        EffectDefinition def = id == null ? null : ContentStore.effect(id);
        if (def == null) { status[0] = 400; return err("unknown effect: " + idStr); }
        String playerName = JsonUtil.str(body, "player", "");
        ServerPlayer player = playerName.isBlank() ? null : mc.getPlayerList().getPlayer(playerName);
        ServerLevel level = player != null ? player.level() : mc.overworld();
        double x, y, z;
        if (body.has("x") && body.has("y") && body.has("z")) {
            x = JsonUtil.num(body, "x", 0); y = JsonUtil.num(body, "y", 0); z = JsonUtil.num(body, "z", 0);
        } else if (player != null) {
            x = player.getX(); y = player.getY(); z = player.getZ();
            if (body.has("y_offset")) y += JsonUtil.num(body, "y_offset", 0);
        } else {
            x = 0; y = 80; z = 0;
        }
        JsonObject override = JsonUtil.obj(body, "override");
        final ServerPlayer owner = player;
        final ServerLevel lvl = level;
        final double fx = x, fy = y, fz = z;
        JsonObject res = callSync(() -> EffectManager.play(mc, def, lvl, new net.minecraft.world.phys.Vec3(fx, fy, fz), owner, override));
        if (!JsonUtil.bool(res, "ok", false)) status[0] = 403;
        return res;
    }

    private JsonObject stopEffect(JsonObject body) {
        String id = JsonUtil.str(body, "instanceId", "");
        String state = JsonUtil.str(body, "state", "CANCELLED");
        JsonObject res = new JsonObject();
        if (id.isBlank()) {
            List<String> ids = EffectManager.stopAllActive(mc, state);
            res.addProperty("ok", true);
            JsonArray a = new JsonArray(); for (String s : ids) a.add(s);
            res.add("stopped", a);
        } else {
            boolean ok = EffectManager.stop(mc, id, state);
            res.addProperty("ok", ok);
            res.addProperty("instanceId", id);
            res.addProperty("state", ok ? state : "NOT_FOUND");
        }
        return res;
    }

    private JsonObject giveItem(JsonObject body, int[] status) {
        String idStr = JsonUtil.str(body, "id", "");
        Identifier id = Identifier.tryParse(idStr);
        ContentDefinition def = id == null ? null : ContentStore.definition(id);
        if (def == null) { status[0] = 400; return err("unknown content: " + idStr); }
        String playerName = JsonUtil.str(body, "player", "");
        ServerPlayer p = mc.getPlayerList().getPlayer(playerName);
        if (p == null) { status[0] = 400; return err("player offline: " + playerName); }
        int count = Math.max(1, Math.min(JsonUtil.i(body, "count", 1), 64));
        JsonObject res = new JsonObject();
        if (def.kind().equals("block")) {
            ItemStack stack = ItemFactory.blockItem(def);
            stack.setCount(count);
            boolean added = p.getInventory().add(stack);
            if (!added) p.level().addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(p.level(), p.getX(), p.getY(), p.getZ(), stack));
            res.addProperty("ok", true);
            res.addProperty("item", "ai_items:generic_block_item");
            res.addProperty("content_id", def.id().toString());
            return res;
        }
        if (!def.kind().equals("item")) { status[0] = 400; return err("content kind is " + def.kind() + ", not item"); }
        ItemStack stack = ItemFactory.create(def, count);
        boolean added = p.getInventory().add(stack);
        if (!added) p.level().addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(p.level(), p.getX(), p.getY(), p.getZ(), stack));
        res.addProperty("ok", true);
        res.addProperty("item", "ai_items:generic_item");
        res.addProperty("content_id", def.id().toString());
        res.addProperty("count", count);
        return res;
    }

    private JsonObject placeBlock(JsonObject body, int[] status) {
        String idStr = JsonUtil.str(body, "id", "");
        Identifier id = Identifier.tryParse(idStr);
        ContentDefinition def = id == null ? null : ContentStore.definition(id);
        if (def == null || !def.kind().equals("block")) { status[0] = 400; return err("unknown block content: " + idStr); }
        ServerLevel level = mc.overworld();
        BlockPos pos = new BlockPos(JsonUtil.i(body, "x", 0), JsonUtil.i(body, "y", 80), JsonUtil.i(body, "z", 0));
        JsonObject res = new JsonObject();
        boolean[] ok = {false};
        try {
            java.util.concurrent.CompletableFuture<Void> f = new java.util.concurrent.CompletableFuture<>();
            mc.execute(() -> {
                try {
                    level.setBlock(pos, ModBlocks.GENERIC_BLOCK.defaultBlockState(), 3);
                    if (level.getBlockEntity(pos) instanceof GenericBlockEntity be) be.setContentId(def.id().toString());
                    ok[0] = true;
                } finally { f.complete(null); }
            });
            f.get(3, TimeUnit.SECONDS);
        } catch (Exception e) { status[0] = 500; return err(e.toString()); }
        res.addProperty("ok", ok[0]);
        res.addProperty("x", pos.getX()); res.addProperty("y", pos.getY()); res.addProperty("z", pos.getZ());
        res.addProperty("content_id", def.id().toString());
        return res;
    }

    private JsonObject spawnEntity(JsonObject body, int[] status) {
        String idStr = JsonUtil.str(body, "id", "");
        Identifier id = Identifier.tryParse(idStr);
        ContentDefinition def = id == null ? null : ContentStore.definition(id);
        if (def == null || !def.kind().equals("entity")) { status[0] = 400; return err("unknown entity content: " + idStr); }
        ServerLevel level = mc.overworld();
        double x = JsonUtil.num(body, "x", 0), y = JsonUtil.num(body, "y", 80), z = JsonUtil.num(body, "z", 0);
        JsonObject res = new JsonObject();
        try {
            java.util.concurrent.CompletableFuture<JsonObject> f = new java.util.concurrent.CompletableFuture<>();
            mc.execute(() -> {
                try {
                    GenericEntity e = ModEntities.GENERIC_ENTITY.create(level, EntitySpawnReason.COMMAND);
                    if (e == null) { f.complete(err("create failed")); return; }
                    e.setPos(x, y, z);
                    e.setContentId(def.id().toString());
                    level.addFreshEntity(e);
                    JsonObject r = new JsonObject();
                    r.addProperty("ok", true);
                    r.addProperty("uuid", e.getUUID().toString());
                    r.addProperty("x", e.getX()); r.addProperty("y", e.getY()); r.addProperty("z", e.getZ());
                    f.complete(r);
                } catch (Throwable t) { f.complete(err(t.toString())); }
            });
            res = f.get(3, TimeUnit.SECONDS);
        } catch (Exception e) { status[0] = 500; return err(e.toString()); }
        if (!JsonUtil.bool(res, "ok", false)) status[0] = 400;
        return res;
    }

    private JsonObject prepareStaging(JsonObject body, int[] status) {
        String playerName = JsonUtil.str(body, "player", "");
        ServerPlayer p = mc.getPlayerList().getPlayer(playerName);
        if (p == null) { status[0] = 400; return err("player offline: " + playerName); }
        JsonObject res = callSync(() -> StagingManager.prepare(mc, p, body));
        if (!JsonUtil.bool(res, "ok", false)) status[0] = 400;
        return res;
    }

    private JsonObject issueCapability(JsonObject body, int[] status) {
        String playerName = JsonUtil.str(body, "player", "");
        ServerPlayer p = mc.getPlayerList().getPlayer(playerName);
        UUID pu = null;
        if (p != null) pu = p.getUUID();
        else {
            String ps = JsonUtil.str(body, "player_uuid", "");
            try { pu = ps.isBlank() ? null : UUID.fromString(ps); } catch (Exception ignored) {}
        }
        if (pu == null) { status[0] = 400; return err("unknown player: " + playerName); }
        final UUID playerUuid = pu;
        String targetStr = JsonUtil.str(body, "target_uuid", "");
        UUID tg = null;
        if (!targetStr.isBlank()) {
            try { tg = UUID.fromString(targetStr); } catch (Exception e) { status[0] = 400; return err("bad target_uuid"); }
        }
        final UUID target = tg;
        Set<String> actions = new LinkedHashSet<>(JsonUtil.strList(body, "actions"));
        if (actions.isEmpty()) { status[0] = 400; return err("actions required (e.g. ENTITY_CONTROL / WORLD_MODIFY / CAMERA_CONTROL)"); }
        CapabilityManager.Cap cap = callSync(() -> CapabilityManager.issue(playerUuid, target, actions,
                JsonUtil.num(body, "radius", 16), JsonUtil.i(body, "ttl_seconds", 300),
                JsonUtil.i(body, "max_uses", 8), JsonUtil.str(body, "agent", "ai")));
        return cap.toJson();
    }

    private JsonObject revokeCapability(JsonObject body) {
        String token = JsonUtil.str(body, "token", "");
        JsonObject o = new JsonObject();
        o.addProperty("ok", CapabilityManager.revoke(token));
        return o;
    }

    private JsonObject sendCard(JsonObject body, int[] status) {
        String playerName = JsonUtil.str(body, "player", "");
        JsonObject res = callSync(() -> DeliveryCardManager.send(mc, playerName,
                JsonUtil.str(body, "title", "AI 内容"), JsonUtil.str(body, "body", ""),
                JsonUtil.str(body, "accept_label", "立即领取"), JsonUtil.str(body, "defer_label", "稍后"),
                JsonUtil.str(body, "cancel_label", "取消")));
        if (!JsonUtil.bool(res, "ok", false)) status[0] = 400;
        return res;
    }

    private JsonObject players() {
        JsonObject o = new JsonObject();
        JsonArray arr = new JsonArray();
        for (ServerPlayer p : mc.getPlayerList().getPlayers()) {
            JsonObject x = new JsonObject();
            x.addProperty("name", p.getName().getString());
            x.addProperty("uuid", p.getUUID().toString());
            x.addProperty("x", p.getX()); x.addProperty("y", p.getY()); x.addProperty("z", p.getZ());
            x.addProperty("dimension", p.level().dimension().identifier().toString());
            arr.add(x);
        }
        o.add("players", arr);
        return o;
    }

    private <T> T callSync(java.util.function.Supplier<T> sup) {
        try {
            java.util.concurrent.CompletableFuture<T> f = new java.util.concurrent.CompletableFuture<>();
            mc.execute(() -> { try { f.complete(sup.get()); } catch (Throwable t) { f.completeExceptionally(t); } });
            return f.get(8, TimeUnit.SECONDS);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static JsonObject err(String message) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", message);
        return o;
    }

    private static String readLine(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        int b;
        int n = 0;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') bos.write(b);
            if (++n > 8192) throw new IOException("header line too long");
        }
        if (b == -1 && bos.size() == 0) return null;
        return bos.toString(StandardCharsets.UTF_8);
    }

    private static void send(OutputStream out, int status, JsonObject body) throws IOException {
        send(out, status, JsonUtil.COMPACT.toJson(body));
    }

    private static void send(OutputStream out, int status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String reason = switch (status) {
            case 200 -> "OK"; case 400 -> "Bad Request"; case 401 -> "Unauthorized"; case 403 -> "Forbidden";
            case 404 -> "Not Found"; case 413 -> "Payload Too Large"; case 500 -> "Internal Server Error";
            case 503 -> "Service Unavailable"; default -> "Status";
        };
        String head = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + b.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(b);
        out.flush();
    }
}
