package com.danxcheng.aiitems.content;

import com.danxcheng.aiitems.AiItems;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 服务端内容库：revisions/<n>/ 保存完整快照（definitions/ effects/ assets/）。
 * 发布先完整校验，任何错误都不改当前版本；支持 rollback（生成新 revision 指回上一版文件）。
 */
public final class ContentStore {
    private ContentStore() {}

    private static Path contentRoot;
    private static int revision = 0;
    private static List<Integer> history = new ArrayList<>();
    private static Map<Identifier, ContentDefinition> definitions = new LinkedHashMap<>();
    private static Map<Identifier, EffectDefinition> effects = new LinkedHashMap<>();
    private static Map<String, String> fileHashes = new LinkedHashMap<>();
    private static final Map<String, String> notesHistory = new LinkedHashMap<>();

    public static synchronized void init(MinecraftServer server) {
        Path worldRoot = server.getWorldPath(LevelResource.ROOT);
        Path aiRoot = worldRoot.resolve("ai_items");
        migrateLegacy(worldRoot, aiRoot);
        contentRoot = aiRoot.resolve("content");
        try { Files.createDirectories(contentRoot.resolve("revisions")); } catch (IOException e) { AiItems.LOGGER.warn("[ai_items] content dir: {}", e.toString()); }
        loadIndex();
        reloadState();
        AiItems.LOGGER.info("[ai_items] content store revision={} defs={} effects={} files={}",
                revision, definitions.size(), effects.size(), fileHashes.size());
    }

    private static void migrateLegacy(Path worldRoot, Path aiRoot) {
        Path backup = aiRoot.resolve("legacy_backup");
        try {
            Files.createDirectories(backup);
            for (String name : List.of("quests", "deliveries", "sanctum", "proposals")) {
                Path old = aiRoot.resolve(name);
                if (Files.exists(old)) {
                    Path dst = backup.resolve(name);
                    JsonUtil.deleteRecursive(dst);
                    Files.move(old, dst, StandardCopyOption.REPLACE_EXISTING);
                    AiItems.LOGGER.info("[ai_items] migrated legacy dir {} -> {}", name, dst);
                }
            }
            Path datapack = worldRoot.resolve("datapacks").resolve("ai_items_runtime");
            if (Files.exists(datapack)) {
                // 0.11 旧数据包备份；保留一个只有 pack.mcmeta 的空包骨架，避免 level.dat 启用列表出现 Missing data pack
                Path dst = backup.resolve("datapacks_ai_items_runtime");
                if (!Files.exists(dst)) {
                    JsonUtil.copyDir(datapack, dst);
                    AiItems.LOGGER.info("[ai_items] backed up legacy datapack -> {}", dst);
                }
                Path dataDir = datapack.resolve("data");
                if (Files.exists(dataDir)) {
                    JsonUtil.deleteRecursive(dataDir);
                    AiItems.LOGGER.info("[ai_items] cleared legacy datapack data dir (skeleton pack.mcmeta kept for world pack id)");
                }
            }
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] legacy migration: {}", t.toString());
        }
    }

    private static Path indexFile() { return contentRoot.resolve("index.json"); }
    public static Path revisionDir(int rev) { return contentRoot.resolve("revisions").resolve(String.valueOf(rev)); }

    private static void loadIndex() {
        revision = 0;
        history = new ArrayList<>();
        try {
            if (Files.exists(indexFile())) {
                JsonObject idx = JsonUtil.readObj(indexFile());
                revision = JsonUtil.i(idx, "revision", 0);
                JsonArray h = JsonUtil.arr(idx, "history");
                if (h != null) for (JsonElement e : h) history.add(e.getAsInt());
            }
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] bad content index: {}", t.toString());
        }
    }

    private static void saveIndex() throws IOException {
        JsonObject idx = new JsonObject();
        idx.addProperty("revision", revision);
        JsonArray h = new JsonArray();
        for (int r : history) h.add(r);
        idx.add("history", h);
        JsonUtil.writeObj(indexFile(), idx);
    }

    private static void reloadState() {
        Map<Identifier, ContentDefinition> defs = new LinkedHashMap<>();
        Map<Identifier, EffectDefinition> effs = new LinkedHashMap<>();
        Map<String, String> hashes = new LinkedHashMap<>();
        if (revision > 0) {
            Path dir = revisionDir(revision);
            for (Map.Entry<String, byte[]> e : readRevisionFilesFromDir(dir).entrySet()) {
                if (!e.getKey().startsWith("assets/")) continue;
                hashes.put(e.getKey(), JsonUtil.sha256Hex(e.getValue()));
            }
            if (Files.exists(dir)) try (var stream = Files.walk(dir)) {
                for (Path p : (Iterable<Path>) stream::iterator) {
                    if (!Files.isRegularFile(p)) continue;
                    String rel = dir.relativize(p).toString().replace('\\', '/');
                    if (rel.equals("manifest.json") || rel.startsWith("assets/")) continue;
                    try {
                        JsonObject o = JsonUtil.readObj(p);
                        if (rel.startsWith("definitions/")) {
                            ContentDefinition d = ContentDefinition.fromJson(o, revision);
                            defs.put(d.id(), d);
                        } else if (rel.startsWith("effects/")) {
                            EffectDefinition d = EffectDefinition.fromJson(o, revision);
                            effs.put(d.id(), d);
                        }
                    } catch (Throwable t) {
                        AiItems.LOGGER.warn("[ai_items] skip bad content file {}: {}", rel, t.toString());
                    }
                }
            } catch (IOException e) {
                AiItems.LOGGER.warn("[ai_items] reload content: {}", e.toString());
            }
        }
        definitions = defs;
        effects = effs;
        fileHashes = hashes;
    }

    public static Map<String, byte[]> readRevisionFilesFromDir(Path dir) {
        Map<String, byte[]> out = new TreeMap<>();
        if (!Files.exists(dir)) return out;
        try (var stream = Files.walk(dir)) {
            for (Path p : (Iterable<Path>) stream::iterator) {
                if (!Files.isRegularFile(p)) continue;
                String rel = dir.relativize(p).toString().replace('\\', '/');
                if (rel.equals("manifest.json")) continue;
                out.put(rel, Files.readAllBytes(p));
            }
        } catch (IOException ignored) {}
        return out;
    }

    public static synchronized Map<String, byte[]> currentFiles() {
        return revision > 0 ? readRevisionFilesFromDir(revisionDir(revision)) : new TreeMap<>();
    }

    public static synchronized int revision() { return revision; }
    public static synchronized List<Integer> history() { return List.copyOf(history); }
    public static synchronized Map<Identifier, ContentDefinition> definitions() { return definitions; }
    public static synchronized Map<Identifier, EffectDefinition> effects() { return effects; }
    public static synchronized Map<String, String> fileHashes() { return fileHashes; }
    public static synchronized ContentDefinition definition(Identifier id) { return definitions.get(id); }
    public static synchronized EffectDefinition effect(Identifier id) { return effects.get(id); }
    public static synchronized byte[] asset(String path) {
        if (revision <= 0) return null;
        try { return Files.readAllBytes(revisionDir(revision).resolve(path)); } catch (IOException e) { return null; }
    }

    public static synchronized Map<String, byte[]> revisionFiles(int rev) {
        return readRevisionFilesFromDir(revisionDir(rev));
    }

    public static JsonObject listing() {
        JsonObject o = new JsonObject();
        o.addProperty("revision", revision());
        JsonArray h = new JsonArray();
        for (int r : history()) h.add(r);
        o.add("history", h);
        JsonArray da = new JsonArray();
        for (ContentDefinition d : definitions().values()) {
            JsonObject x = new JsonObject();
            x.addProperty("id", d.id().toString());
            x.addProperty("kind", d.kind());
            x.addProperty("name", d.name());
            da.add(x);
        }
        o.add("definitions", da);
        JsonArray ea = new JsonArray();
        for (EffectDefinition d : effects().values()) {
            JsonObject x = new JsonObject();
            x.addProperty("id", d.id().toString());
            x.addProperty("name", d.name());
            x.addProperty("duration_ticks", d.durationTicks());
            ea.add(x);
        }
        o.add("effects", ea);
        return o;
    }

    private static String defPath(Identifier id, String folder) {
        return folder + "/" + id.getNamespace() + "/" + id.getPath() + ".json";
    }

    /** 发布：definitions/effects/assets/remove/note。返回响应 JSON，失败时 errors 带诊断。 */
    public static synchronized JsonObject publish(MinecraftServer server, JsonObject body) {
        List<JsonObject> errors = new ArrayList<>();
        List<JsonObject> warnings = new ArrayList<>();
        try {
            Map<String, byte[]> files = currentFiles();
            // remove ids
            List<String> remove = JsonUtil.strList(body, "remove");
            for (String rid : remove) {
                Identifier id = Identifier.tryParse(rid);
                if (id == null) { errors.add(ContentValidator.err("BAD_ID", "$.remove", "bad id " + rid)); continue; }
                files.remove(defPath(id, "definitions"));
                files.remove(defPath(id, "effects"));
            }
            // assets
            JsonObject assets = JsonUtil.obj(body, "assets");
            if (assets != null) {
                if (assets.size() > 64) errors.add(ContentValidator.err("TOO_MANY_ASSETS", "$.assets", "max 64 files per publish"));
                long totalAssetBytes = 0;
                for (Map.Entry<String, JsonElement> e : assets.entrySet()) {
                    String path = e.getKey();
                    if (!JsonUtil.safePath(path) || !path.startsWith("assets/")) {
                        errors.add(ContentValidator.err("BAD_RESOURCE_PATH", "$.assets." + path, "asset path must be safe and start with assets/"));
                        continue;
                    }
                    if (!(path.endsWith(".png") || path.endsWith(".json") || path.endsWith(".mcmeta") || path.endsWith(".fsh") || path.endsWith(".vsh"))) {
                        errors.add(ContentValidator.err("BAD_ASSET_TYPE", "$.assets." + path, "allowed: png/json/mcmeta/fsh/vsh"));
                        continue;
                    }
                    if (!e.getValue().isJsonPrimitive()) { errors.add(ContentValidator.err("BAD_ASSET", "$.assets." + path, "base64 string required")); continue; }
                    byte[] data;
                    try { data = JsonUtil.b64(e.getValue().getAsString()); }
                    catch (Exception ex) { errors.add(ContentValidator.err("BAD_BASE64", "$.assets." + path, "invalid base64")); continue; }
                    if (data.length > 128 * 1024) { errors.add(ContentValidator.err("RESOURCE_TOO_LARGE", "$.assets." + path, "asset exceeds 128KB")); continue; }
                    if (path.endsWith(".png") && (data.length < 8 || (data[0] & 0xFF) != 0x89 || data[1] != 'P' || data[2] != 'N' || data[3] != 'G')) {
                        errors.add(ContentValidator.err("BAD_PNG", "$.assets." + path, "invalid PNG signature"));
                        continue;
                    }
                    if (path.endsWith(".json")) {
                        try { JsonUtil.parse(new String(data, StandardCharsets.UTF_8)); }
                        catch (Exception ex) { errors.add(ContentValidator.err("BAD_JSON_RESOURCE", "$.assets." + path, "invalid JSON")); continue; }
                    }
                    totalAssetBytes += data.length;
                    if (totalAssetBytes > 1024 * 1024) { errors.add(ContentValidator.err("TOO_LARGE", "$.assets", "assets exceed 1MB per publish")); break; }
                    files.put(path, data);
                }
            }
            // definitions
            JsonArray defs = JsonUtil.arr(body, "definitions");
            if (defs != null) {
                if (defs.size() > 16) errors.add(ContentValidator.err("TOO_MANY_DEFINITIONS", "$.definitions", "max 16 per publish"));
                for (int i = 0; i < Math.min(defs.size(), 16); i++) {
                    JsonElement e = defs.get(i);
                    if (!e.isJsonObject()) { errors.add(ContentValidator.err("BAD_JSON", "$.definitions[" + i + "]", "object required")); continue; }
                    JsonObject d = e.getAsJsonObject();
                    List<JsonObject> errs = ContentValidator.validateContent(d, files);
                    String id = JsonUtil.str(d, "id", "[" + i + "]");
                    if (!errs.isEmpty()) {
                        for (JsonObject er : errs) { er.addProperty("source", id); errors.add(er); }
                        continue;
                    }
                    Identifier ident = Identifier.tryParse(id);
                    String path = defPath(ident, "definitions");
                    files.put(path, (JsonUtil.GSON.toJson(d) + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
            // effects
            JsonArray effs = JsonUtil.arr(body, "effects");
            if (effs != null) {
                if (effs.size() > 16) errors.add(ContentValidator.err("TOO_MANY_EFFECTS", "$.effects", "max 16 per publish"));
                for (int i = 0; i < Math.min(effs.size(), 16); i++) {
                    JsonElement e = effs.get(i);
                    if (!e.isJsonObject()) { errors.add(ContentValidator.err("BAD_JSON", "$.effects[" + i + "]", "object required")); continue; }
                    JsonObject d = e.getAsJsonObject();
                    // check def resource refs against merged assets
                    List<JsonObject> errs = ContentValidator.validateEffect(d, files);
                    String id = JsonUtil.str(d, "id", "[" + i + "]");
                    if (!errs.isEmpty()) {
                        for (JsonObject er : errs) { er.addProperty("source", id); errors.add(er); }
                        continue;
                    }
                    Identifier ident = Identifier.tryParse(id);
                    files.put(defPath(ident, "effects"), (JsonUtil.GSON.toJson(d) + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
            if (!errors.isEmpty()) {
                JsonObject res = ContentValidator.result(errors, warnings);
                res.addProperty("revision", revision);
                return res;
            }
            int next = revision + 1;
            Path dir = revisionDir(next);
            JsonUtil.deleteRecursive(dir);
            Files.createDirectories(dir);
            JsonArray manifest = new JsonArray();
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                Path dst = dir.resolve(e.getKey());
                Files.createDirectories(dst.getParent());
                Files.write(dst, e.getValue());
                JsonObject m = new JsonObject();
                m.addProperty("path", e.getKey());
                m.addProperty("sha256", JsonUtil.sha256Hex(e.getValue()));
                m.addProperty("size", e.getValue().length);
                manifest.add(m);
            }
            JsonUtil.writeObj(dir.resolve("manifest.json"), manifest);
            int prev = revision;
            revision = next;
            history.add(next);
            saveIndex();
            reloadState();
            JsonObject res = ContentValidator.result(errors, warnings);
            res.addProperty("revision", revision);
            res.addProperty("previous_revision", prev);
            res.addProperty("file_count", manifest.size());
            res.addProperty("note", JsonUtil.str(body, "note", ""));
            AiItems.LOGGER.info("[ai_items] published content revision {} ({} files, prev {})", revision, manifest.size(), prev);
            ContentSync.pushAll(server, true);
            return res;
        } catch (Throwable t) {
            AiItems.LOGGER.error("[ai_items] publish failed", t);
            errors.add(ContentValidator.err("INTERNAL_ERROR", "$", t.toString()));
            JsonObject res = ContentValidator.result(errors, warnings);
            res.addProperty("revision", revision);
            return res;
        }
    }


    /** 只校验不落盘（CLI dry-run / 诊断用）。 */
    public static synchronized JsonObject validateOnly(JsonObject body) {
        List<JsonObject> errors = new ArrayList<>();
        List<JsonObject> warnings = new ArrayList<>();
        try {
            Map<String, byte[]> files = currentFiles();
            JsonObject assets = JsonUtil.obj(body, "assets");
            if (assets != null) {
                for (Map.Entry<String, JsonElement> e : assets.entrySet()) {
                    String path = e.getKey();
                    if (!JsonUtil.safePath(path) || !path.startsWith("assets/")) {
                        errors.add(ContentValidator.err("BAD_RESOURCE_PATH", "$.assets." + path, "asset path must be safe and start with assets/"));
                        continue;
                    }
                    if (!e.getValue().isJsonPrimitive()) { errors.add(ContentValidator.err("BAD_ASSET", "$.assets." + path, "base64 string required")); continue; }
                    try { files.put(path, JsonUtil.b64(e.getValue().getAsString())); }
                    catch (Exception ex) { errors.add(ContentValidator.err("BAD_BASE64", "$.assets." + path, "invalid base64")); }
                }
            }
            JsonArray defs = JsonUtil.arr(body, "definitions");
            if (defs != null) for (int i = 0; i < defs.size(); i++) {
                if (!defs.get(i).isJsonObject()) { errors.add(ContentValidator.err("BAD_JSON", "$.definitions[" + i + "]", "object required")); continue; }
                JsonObject d = defs.get(i).getAsJsonObject();
                List<JsonObject> errs = ContentValidator.validateContent(d, files);
                String id = JsonUtil.str(d, "id", "[" + i + "]");
                for (JsonObject er : errs) { er.addProperty("source", id); errors.add(er); }
            }
            JsonArray effs = JsonUtil.arr(body, "effects");
            if (effs != null) for (int i = 0; i < effs.size(); i++) {
                if (!effs.get(i).isJsonObject()) { errors.add(ContentValidator.err("BAD_JSON", "$.effects[" + i + "]", "object required")); continue; }
                JsonObject d = effs.get(i).getAsJsonObject();
                List<JsonObject> errs = ContentValidator.validateEffect(d, files);
                String id = JsonUtil.str(d, "id", "[" + i + "]");
                for (JsonObject er : errs) { er.addProperty("source", id); errors.add(er); }
            }
        } catch (Throwable t) {
            errors.add(ContentValidator.err("INTERNAL_ERROR", "$", t.toString()));
        }
        return ContentValidator.result(errors, warnings);
    }

    public static synchronized JsonObject rollback(MinecraftServer server) {
        List<JsonObject> errors = new ArrayList<>();
        List<JsonObject> warnings = new ArrayList<>();
        if (history.size() < 2) {
            errors.add(ContentValidator.err("NO_PREVIOUS_REVISION", "$", "no previous revision to roll back to"));
            return ContentValidator.result(errors, warnings);
        }
        try {
            int target = history.get(history.size() - 2);
            Map<String, byte[]> files = revisionFiles(target);
            int next = revision + 1;
            Path dir = revisionDir(next);
            JsonUtil.deleteRecursive(dir);
            Files.createDirectories(dir);
            JsonArray manifest = new JsonArray();
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                Path dst = dir.resolve(e.getKey());
                Files.createDirectories(dst.getParent());
                Files.write(dst, e.getValue());
                JsonObject m = new JsonObject();
                m.addProperty("path", e.getKey());
                m.addProperty("sha256", JsonUtil.sha256Hex(e.getValue()));
                m.addProperty("size", e.getValue().length);
                manifest.add(m);
            }
            JsonUtil.writeObj(dir.resolve("manifest.json"), manifest);
            int prev = revision;
            revision = next;
            history.add(next);
            saveIndex();
            reloadState();
            ContentSync.pushAll(server, true);
            JsonObject res = ContentValidator.result(errors, warnings);
            res.addProperty("ok", true);
            res.addProperty("revision", revision);
            res.addProperty("rolled_back_to", target);
            res.addProperty("previous_revision", prev);
            res.addProperty("file_count", manifest.size());
            AiItems.LOGGER.info("[ai_items] rolled back content: new revision {} = files from {}", revision, target);
            return res;
        } catch (Throwable t) {
            errors.add(ContentValidator.err("INTERNAL_ERROR", "$", t.toString()));
            return ContentValidator.result(errors, warnings);
        }
    }

    public static synchronized String manifestJson(Map<String, byte[]> files) {
        JsonArray manifest = new JsonArray();
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            JsonObject m = new JsonObject();
            m.addProperty("path", e.getKey());
            m.addProperty("sha256", JsonUtil.sha256Hex(e.getValue()));
            m.addProperty("size", e.getValue().length);
            manifest.add(m);
        }
        return JsonUtil.COMPACT.toJson(manifest);
    }
}
