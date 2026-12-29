package com.danxcheng.aiitems.effect;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.content.JsonUtil;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 0.13 持久化世界修改日志：
 * - 修改前先把 original/expected/pending 快照原子落盘到 world/ai_items/world_journal.json，再改方块
 * - 每 tick 分批写入时先落盘（expected 在写后更新），崩溃后重启自动恢复
 * - 恢复时做冲突检测：当前方块既不是 expected 也不是 pending 也不等于 original → 视为外部改动，跳过并计数
 * - 多 Journal 重叠检测：同一方块同时被两个 Journal 修改 → 后者跳过该方块并计数
 */
public final class WorldMutationJournal {
    public static final class Journal {
        public final String id;
        public final ServerLevel level;
        public final Map<BlockPos, BlockState> original = new LinkedHashMap<>();
        public final Map<BlockPos, BlockState> expected = new LinkedHashMap<>();
        public final Map<BlockPos, BlockState> pending = new LinkedHashMap<>();
        public int changed = 0;
        public boolean restoring = false;
        public int conflicts = 0;
        public int overlapSkipped = 0;
        public Journal(String id, ServerLevel level) { this.id = id; this.level = level; }
    }

    private static final Map<String, Journal> JOURNALS = new LinkedHashMap<>();
    private static int nextId = 1;
    public static final int MAX_BLOCKS_PER_TICK = 24;
    private static Path storePath;
    private static int recoveredOnLoad = 0, loadConflicts = 0, crashRecovered = 0;

    private WorldMutationJournal() {}

    /** 服务端启动时加载上次崩溃/停服残留的 Journal 并恢复方块。 */
    public static synchronized void init(MinecraftServer server) {
        JOURNALS.clear();
        nextId = 1;
        recoveredOnLoad = 0; loadConflicts = 0; crashRecovered = 0;
        storePath = server.getWorldPath(LevelResource.ROOT).resolve("ai_items").resolve("world_journal.json");
        if (storePath == null || !Files.exists(storePath)) return;
        try {
            var parsed = JsonUtil.parse(Files.readString(storePath, StandardCharsets.UTF_8));
            if (!parsed.isJsonArray()) return;
            for (var el : parsed.getAsJsonArray()) {
                if (!el.isJsonObject()) continue;
                JsonObject jo = el.getAsJsonObject();
                String id = JsonUtil.str(jo, "id", "");
                String dim = JsonUtil.str(jo, "dimension", "");
                if (id.startsWith("mut_")) {
                    try { nextId = Math.max(nextId, Integer.parseInt(id.substring(4)) + 1); } catch (Exception ignored) {}
                }
                ServerLevel level = findLevel(server, dim);
                if (level == null) {
                    AiItems.LOGGER.warn("[ai_items] journal recover: dimension not found id={} dim={}", id, dim);
                    continue;
                }
                JsonArray entries = JsonUtil.arr(jo, "entries");
                if (entries == null) continue;
                int recovered = 0;
                long lastChunkX = Long.MIN_VALUE, lastChunkZ = Long.MIN_VALUE;
                for (var eEl : entries) {
                    if (!eEl.isJsonObject()) continue;
                    JsonObject e = eEl.getAsJsonObject();
                    BlockPos pos = new BlockPos(JsonUtil.i(e, "x", 0), JsonUtil.i(e, "y", 0), JsonUtil.i(e, "z", 0));
                    BlockState orig = parseStateId(e, "orig_id");
                    if (orig == null || orig.isAir() && !e.has("orig_id")) continue;
                    BlockState exp = parseStateId(e, "exp_id");
                    BlockState pend = parseStateId(e, "pend_id");
                    if (level.isOutsideBuildHeight(pos)) continue;
                    int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
                    if (cx != lastChunkX || cz != lastChunkZ) {
                        // 启动时区块可能尚未加载：getBlockState 对未加载区块返回空气会误判为无需恢复，必须先加载区块
                        level.getChunk(cx, cz);
                        lastChunkX = cx; lastChunkZ = cz;
                    }
                    BlockState cur = level.getBlockState(pos);
                    boolean matches = cur.equals(orig) || (exp != null && cur.equals(exp)) || (pend != null && cur.equals(pend));
                    if (matches) {
                        if (!cur.equals(orig)) {
                            level.setBlock(pos, orig, 3);
                            recovered++;
                        }
                    } else {
                        loadConflicts++;
                        AiItems.LOGGER.warn("[ai_items] journal recover conflict id={} pos={} current={} expected={} original={} (left untouched)",
                                id, pos.toShortString(), cur, exp, orig);
                    }
                }
                if (recovered > 0) crashRecovered++;
                recoveredOnLoad += recovered;
                AiItems.LOGGER.info("[ai_items] journal recovered id={} dim={} restored_blocks={} conflicts={}", id, dim, recovered, loadConflicts);
            }
            Files.deleteIfExists(storePath);
            AiItems.LOGGER.info("[ai_items] world journal recovery complete: journals_with_changes={} restored_blocks={} conflicts={}",
                    crashRecovered, recoveredOnLoad, loadConflicts);
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] world journal load failed: {}", t.toString());
        }
    }

    private static BlockState parseStateId(JsonObject e, String key) {
        if (!e.has(key) || !e.get(key).isJsonPrimitive()) return null;
        int id = JsonUtil.i(e, key, -1);
        if (id < 0) return null;
        try {
            return Block.stateById(id);
        } catch (Exception ex) {
            return null;
        }
    }

    private static ServerLevel findLevel(MinecraftServer server, String dim) {
        for (ServerLevel l : server.getAllLevels()) {
            if (l.dimension().identifier().toString().equals(dim)) return l;
        }
        return null;
    }

    /** 原子落盘所有活动 Journal。先写临时文件再 rename，避免半截 JSON。 */
    public static synchronized void save() {
        if (storePath == null) return;
        try {
            JsonArray arr = new JsonArray();
            for (Journal j : JOURNALS.values()) {
                JsonObject jo = new JsonObject();
                jo.addProperty("id", j.id);
                jo.addProperty("dimension", j.level.dimension().identifier().toString());
                jo.addProperty("changed", j.changed);
                jo.addProperty("restoring", j.restoring);
                jo.addProperty("conflicts", j.conflicts);
                JsonArray entries = new JsonArray();
                for (Map.Entry<BlockPos, BlockState> e : j.original.entrySet()) {
                    JsonObject eo = new JsonObject();
                    eo.addProperty("x", e.getKey().getX());
                    eo.addProperty("y", e.getKey().getY());
                    eo.addProperty("z", e.getKey().getZ());
                    eo.addProperty("orig_id", Block.getId(e.getValue()));
                    BlockState exp = j.expected.get(e.getKey());
                    if (exp != null && !exp.equals(e.getValue())) eo.addProperty("exp_id", Block.getId(exp));
                    BlockState pend = j.pending.get(e.getKey());
                    if (pend != null) eo.addProperty("pend_id", Block.getId(pend));
                    entries.add(eo);
                }
                jo.add("entries", entries);
                arr.add(jo);
            }
            Files.createDirectories(storePath.getParent());
            Path tmp = storePath.resolveSibling("world_journal.json.tmp");
            Files.writeString(tmp, JsonUtil.GSON.toJson(arr) + "\n", StandardCharsets.UTF_8);
            try {
                Files.move(tmp, storePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception e) {
                Files.move(tmp, storePath, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] world journal save failed: {}", t.toString());
        }
    }

    public static Journal create(ServerLevel level) {
        String id = "mut_" + (nextId++);
        Journal j = new Journal(id, level);
        JOURNALS.put(id, j);
        return j;
    }

    public static Journal get(String id) { return JOURNALS.get(id); }

    private static boolean overlapsOther(Journal self, BlockPos pos) {
        for (Journal other : JOURNALS.values()) {
            if (other == self) continue;
            if (other.level != self.level) continue;
            if (other.original.containsKey(pos) || other.pending.containsKey(pos)) return true;
        }
        return false;
    }

    public static void snapshot(Journal j, BlockPos pos) {
        if (j.original.size() >= 512) return;
        if (!j.original.containsKey(pos)) j.original.put(pos, j.level.getBlockState(pos));
    }

    public static void queue(Journal j, BlockPos pos, BlockState state) {
        if (j.original.size() >= 512 && !j.original.containsKey(pos)) return;
        if (!j.original.containsKey(pos) && overlapsOther(j, pos)) {
            j.overlapSkipped++;
            AiItems.LOGGER.warn("[ai_items] journal overlap skipped id={} pos={} (owned by another active journal)", j.id, pos.toShortString());
            return;
        }
        snapshot(j, pos);
        j.pending.put(pos, state);
    }

    public static void queueFill(Journal j, double cx, double cy, double cz, double radius, String shape, String blockId) {
        Block block = switch (blockId) {
            case "minecraft:air" -> Blocks.AIR;
            case "minecraft:deepslate" -> Blocks.DEEPSLATE;
            case "minecraft:magma_block" -> Blocks.MAGMA_BLOCK;
            case "minecraft:obsidian" -> Blocks.OBSIDIAN;
            case "minecraft:glass" -> Blocks.GLASS;
            case "minecraft:glowstone" -> Blocks.GLOWSTONE;
            default -> Blocks.STONE;
        };
        BlockState state = block.defaultBlockState();
        BlockPos center = BlockPos.containing(cx, cy, cz);
        int r = (int) Math.floor(radius);
        int r2 = (int) Math.ceil(radius);
        for (int dx = -r2; dx <= r2; dx++) {
            for (int dy = -r2; dy <= r2; dy++) {
                for (int dz = -r2; dz <= r2; dz++) {
                    boolean in = shape.equals("box")
                            ? Math.abs(dx) <= r && Math.abs(dy) <= r && Math.abs(dz) <= r
                            : dx * dx + dy * dy + dz * dz <= radius * radius;
                    if (!in) continue;
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (j.level.isOutsideBuildHeight(pos)) continue;
                    if (j.original.size() >= 512) break;
                    if (state.isAir()) {
                        BlockState cur = j.level.getBlockState(pos);
                        if (cur.isAir()) continue;
                    }
                    queue(j, pos, state);
                }
            }
        }
        // 修改方块之前先把日志落盘
        save();
    }

    public static void requestRestore(Journal j) {
        if (j == null) return;
        j.restoring = true;
        j.pending.clear();
        for (Map.Entry<BlockPos, BlockState> e : j.original.entrySet()) {
            j.pending.put(e.getKey(), e.getValue());
        }
        save();
    }

    public static void tick(ServerLevel level) {
        boolean any = false;
        for (Journal j : new ArrayList<>(JOURNALS.values())) {
            if (j.level != level) continue;
            if (j.pending.isEmpty()) continue;
            // 先落盘再改方块（pending 也写进文件，崩溃时可按 pending 识别已改一半的方块）
            save();
            int n = 0;
            var it = j.pending.entrySet().iterator();
            while (it.hasNext() && n < MAX_BLOCKS_PER_TICK) {
                var e = it.next();
                it.remove();
                BlockState cur = j.level.getBlockState(e.getKey());
                if (j.restoring && !cur.equals(j.expected.getOrDefault(e.getKey(), e.getValue()))) {
                    // 外部改动过，不覆盖
                    j.conflicts++;
                    AiItems.LOGGER.warn("[ai_items] journal restore conflict id={} pos={} current={} expected={} (skipped)",
                            j.id, e.getKey().toShortString(), cur, j.expected.get(e.getKey()));
                    n++;
                    continue;
                }
                j.level.setBlock(e.getKey(), e.getValue(), 3);
                j.expected.put(e.getKey(), e.getValue());
                j.changed++;
                n++;
                any = true;
            }
            if (j.pending.isEmpty() && j.restoring) {
                JOURNALS.remove(j.id);
            }
            save();
        }
        if (any) { /* expected 已在上面落盘 */ }
    }

    public static boolean isBusy(Journal j) { return j != null && !j.pending.isEmpty(); }

    public static void release(Journal j) {
        if (j == null) return;
        requestRestore(j);
        for (var e : j.pending.entrySet()) j.level.setBlock(e.getKey(), e.getValue(), 3);
        j.pending.clear();
        JOURNALS.remove(j.id);
        save();
    }

    public static void restoreNow(Journal j) {
        if (j == null) return;
        requestRestore(j);
        for (var e : j.pending.entrySet()) {
            BlockState cur = j.level.getBlockState(e.getKey());
            BlockState exp = j.expected.get(e.getKey());
            if (exp != null && !cur.equals(exp)) {
                j.conflicts++;
                AiItems.LOGGER.warn("[ai_items] journal restore conflict id={} pos={} current={} expected={} (skipped)",
                        j.id, e.getKey().toShortString(), cur, exp);
                continue;
            }
            j.level.setBlock(e.getKey(), e.getValue(), 3);
        }
        j.pending.clear();
        JOURNALS.remove(j.id);
        save();
    }

    public static synchronized void clearAll() {
        JOURNALS.clear();
        nextId = 1;
    }

    public static synchronized JsonObject stats() {
        JsonObject o = new JsonObject();
        o.addProperty("active_journals", JOURNALS.size());
        o.addProperty("recovered_on_load", recoveredOnLoad);
        o.addProperty("load_conflicts", loadConflicts);
        o.addProperty("crash_recovered_journals", crashRecovered);
        return o;
    }
}
