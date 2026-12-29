package com.danxcheng.aiitems.client;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.content.ContentDefinition;
import com.danxcheng.aiitems.content.EffectDefinition;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.network.Payloads;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.repository.PackRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 客户端内容副本：
 * 服务端分块倒序 -> staging -> SHA-256 校验 -> 原子切换 revisions/<rev> -> 写入 resourcepacks/ai_items_content
 * -> PackRepository 重新发现/启用 -> 正常资源重载 -> ACK。
 * 校验失败时不覆盖当前 active revision。
 */
public final class ClientContent {
    private ClientContent() {}

    private static volatile int revision = 0;
    private static volatile Map<Identifier, ContentDefinition> definitions = Map.of();
    private static volatile Map<Identifier, EffectDefinition> effects = Map.of();
    private static volatile Path activeDir = null;
    private static volatile boolean pendingPackApply = false;
    private static volatile String pendingPackDir = null;

    private static int incomingRev = -1;
    private static final Map<String, TreeMap<Integer, byte[]>> chunks = new LinkedHashMap<>();
    private static final Map<String, Integer> totals = new HashMap<>();

    public static Path contentRoot() {
        return FabricLoader.getInstance().getConfigDir().resolve("ai_items").resolve("content");
    }

    public static int revision() { return revision; }
    public static Map<Identifier, ContentDefinition> definitions() { return definitions; }
    public static Map<Identifier, EffectDefinition> effects() { return effects; }
    public static ContentDefinition definition(Identifier id) { return definitions.get(id); }
    public static EffectDefinition effect(Identifier id) { return effects.get(id); }

    public static void registerReceivers() {
        ClientPlayNetworking.registerGlobalReceiver(Payloads.ContentBeginS2C.TYPE, (payload, ctx) ->
                ctx.client().execute(() -> onBegin(payload)));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.ContentFileS2C.TYPE, (payload, ctx) ->
                ctx.client().execute(() -> onFile(payload)));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.ContentCompleteS2C.TYPE, (payload, ctx) ->
                ctx.client().execute(() -> onComplete(payload)));
    }

    private static void onBegin(Payloads.ContentBeginS2C p) {
        incomingRev = p.revision();
        chunks.clear();
        totals.clear();
        AiItems.LOGGER.info("[ai_items/client] content begin rev={} files={} bytes={}", p.revision(), p.fileCount(), p.totalBytes());
    }

    private static void onFile(Payloads.ContentFileS2C p) {
        if (p.revision() != incomingRev) return;
        String path = p.path();
        if (!JsonUtil.safePath(path) || !(path.startsWith("definitions/") || path.startsWith("effects/") || path.startsWith("assets/"))) {
            AiItems.LOGGER.warn("[ai_items/client] reject unsafe content path {}", path);
            return;
        }
        chunks.computeIfAbsent(path, k -> new TreeMap<>()).put(p.seq(), p.data());
        totals.put(path, p.totalChunks());
    }

    private static void onComplete(Payloads.ContentCompleteS2C p) {
        int rev = p.revision();
        if (rev != incomingRev) {
            ClientPlayNetworking.send(new Payloads.ContentAckC2S(rev, false, "revision mismatch"));
            return;
        }
        try {
            JsonArray manifest = JsonUtil.parse(p.manifestJson()).getAsJsonArray();
            Map<String, byte[]> files = new TreeMap<>();
            for (JsonElement el : manifest) {
                JsonObject m = el.getAsJsonObject();
                String path = JsonUtil.str(m, "path", "");
                String sha = JsonUtil.str(m, "sha256", "");
                int size = JsonUtil.i(m, "size", -1);
                TreeMap<Integer, byte[]> parts = chunks.get(path);
                int total = totals.getOrDefault(path, 0);
                if (parts == null || parts.size() != total) throw new IOException("missing chunks for " + path);
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                for (int i = 0; i < total; i++) {
                    byte[] b = parts.get(i);
                    if (b == null) throw new IOException("missing chunk " + i + " for " + path);
                    bos.write(b);
                }
                byte[] data = bos.toByteArray();
                if (size >= 0 && data.length != size) throw new IOException("size mismatch for " + path);
                if (!JsonUtil.sha256Hex(data).equals(sha)) throw new IOException("sha256 mismatch for " + path);
                files.put(path, data);
            }
            Path stage = contentRoot().resolve("staging").resolve(String.valueOf(rev));
            JsonUtil.deleteRecursive(stage);
            Files.createDirectories(stage);
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                Path dst = stage.resolve(e.getKey());
                Files.createDirectories(dst.getParent());
                Files.write(dst, e.getValue());
            }
            Files.writeString(stage.resolve("manifest.json"), p.manifestJson(), StandardCharsets.UTF_8);
            Path target = contentRoot().resolve("revisions").resolve(String.valueOf(rev));
            JsonUtil.deleteRecursive(target);
            Files.createDirectories(target.getParent());
            Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
            applyDir(rev, target);
            Files.writeString(contentRoot().resolve("current.json"),
                    "{\"revision\":" + rev + "}", StandardCharsets.UTF_8);
            ClientPlayNetworking.send(new Payloads.ContentAckC2S(rev, true, ""));
            AiItems.LOGGER.info("[ai_items/client] content rev {} applied: defs={} effects={} files={}",
                    rev, definitions.size(), effects.size(), files.size());
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items/client] content rev {} verify failed: {}", rev, t.toString());
            ClientPlayNetworking.send(new Payloads.ContentAckC2S(rev, false, String.valueOf(t.getMessage())));
        } finally {
            chunks.clear();
            totals.clear();
            incomingRev = -1;
        }
    }

    public static void loadLocal() {
        try {
            Path cur = contentRoot().resolve("current.json");
            if (!Files.exists(cur)) return;
            JsonObject o = JsonUtil.readObj(cur);
            int rev = JsonUtil.i(o, "revision", 0);
            Path dir = contentRoot().resolve("revisions").resolve(String.valueOf(rev));
            if (rev > 0 && Files.exists(dir)) {
                applyDir(rev, dir);
                if (Files.exists(dir.resolve("assets"))) schedulePackApply(dir);
                AiItems.LOGGER.info("[ai_items/client] loaded local content rev {} defs={} effects={}",
                        rev, definitions.size(), effects.size());
            }
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items/client] loadLocal failed: {}", t.toString());
        }
    }

    private static void applyDir(int rev, Path dir) throws IOException {
        Map<Identifier, ContentDefinition> defs = new LinkedHashMap<>();
        Map<Identifier, EffectDefinition> effs = new LinkedHashMap<>();
        try (var stream = Files.walk(dir)) {
            for (Path f : (Iterable<Path>) stream::iterator) {
                if (!Files.isRegularFile(f)) continue;
                String rel = dir.relativize(f).toString().replace('\\', '/');
                try {
                    if (rel.startsWith("definitions/") && rel.endsWith(".json")) {
                        ContentDefinition d = ContentDefinition.fromJson(JsonUtil.readObj(f), rev);
                        defs.put(d.id(), d);
                    } else if (rel.startsWith("effects/") && rel.endsWith(".json")) {
                        EffectDefinition d = EffectDefinition.fromJson(JsonUtil.readObj(f), rev);
                        effs.put(d.id(), d);
                    }
                } catch (Throwable t) {
                    AiItems.LOGGER.warn("[ai_items/client] skip bad {}: {}", rel, t.toString());
                }
            }
        }
        revision = rev;
        definitions = defs;
        effects = effs;
        activeDir = dir;
        if (Files.exists(dir.resolve("assets"))) schedulePackApply(dir);
    }

    private static void schedulePackApply(Path revDir) {
        pendingPackDir = revDir.toString();
        pendingPackApply = true;
    }

    /** 客户端 tick 中调用（主线程）：把 active assets 写入 resourcepacks/ai_items_content 并重载。 */
    public static void tickPackApply() {
        if (!pendingPackApply || pendingPackDir == null) return;
        pendingPackApply = false;
        String p = pendingPackDir;
        pendingPackDir = null;
        try { applyResourcePack(Path.of(p)); }
        catch (Throwable t) { AiItems.LOGGER.warn("[ai_items/client] resource pack apply failed: {}", t.toString()); }
    }

    private static void applyResourcePack(Path revDir) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        Path packDir = FabricLoader.getInstance().getGameDir().resolve("resourcepacks").resolve("ai_items_content");
        JsonUtil.deleteRecursive(packDir);
        Files.createDirectories(packDir);
        Path assets = revDir.resolve("assets");
        if (Files.exists(assets)) JsonUtil.copyDir(assets, packDir.resolve("assets"));
        String meta = "{\"pack\":{\"pack_format\":97,\"min_format\":97,\"max_format\":97,\"description\":\"AI Content Runtime (synced)\"}}";
        Files.writeString(packDir.resolve("pack.mcmeta"), meta, StandardCharsets.UTF_8);
        if (mc == null) return;
        PackRepository repo = mc.getResourcePackRepository();
        if (repo == null) return;
        repo.reload();
        String id = "file/ai_items_content";
        List<String> before = new ArrayList<>(mc.options.resourcePacks);
        repo.addPack(id);
        mc.options.updateResourcePacks(repo);
        if (before.equals(mc.options.resourcePacks)) {
            mc.reloadResourcePacks();
        }
        AiItems.LOGGER.info("[ai_items/client] resource pack written and reload requested (rev dir {})", revDir.getFileName());
    }
}
