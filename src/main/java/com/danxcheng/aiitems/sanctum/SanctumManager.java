package com.danxcheng.aiitems.sanctum;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.staging.StagingManager;
import com.danxcheng.aiitems.portal.PortalManager;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 个人领取圣所：共享自定义维度 ai_items:sanctum，按玩家 UUID 分配独立坐标房间。
 */
public final class SanctumManager {
    public static final ResourceKey<Level> SANCTUM_KEY =
            ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath("ai_items", "sanctum"));
    public static final int ROOM_SPACING = 256;
    public static final int ROOM_CENTER_Y = 80;

    public static final class Room {
        public String id;
        public int slot;
        public UUID owner;

        public Room(String id, int slot, UUID owner) {
            this.id = id;
            this.slot = slot;
            this.owner = owner;
        }

        public int gridX() {
            return (slot % 8) * ROOM_SPACING;
        }

        public int gridZ() {
            return (slot / 8) * ROOM_SPACING;
        }

        public int centerX() {
            return gridX();
        }

        public int centerZ() {
            return gridZ();
        }

        public Vec3 arrival() {
            return new Vec3(centerX() + 0.5, ROOM_CENTER_Y, centerZ() - 5.5);
        }

        public Vec3 exitCenter() {
            return new Vec3(centerX() + 0.5, ROOM_CENTER_Y + 2.0, centerZ() + 7.5);
        }

        public Vec3 pedestalCenter() {
            return new Vec3(centerX() + 0.5, ROOM_CENTER_Y, centerZ() + 0.5);
        }
    }

    public static final class Visit {
        public String dimension;
        public double x;
        public double y;
        public double z;
        public float yaw;
        public float pitch;
    }

    private static final Map<UUID, Room> ROOMS = new LinkedHashMap<>();
    private static final Map<UUID, Visit> VISITS = new LinkedHashMap<>();
    private static int nextSlot = 0;
    private static boolean dirty = false;

    private SanctumManager() {
    }

    private static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("ai_items").resolve("sanctum").resolve("rooms.json");
    }

    public static synchronized void onServerStarted(MinecraftServer server) {
        ROOMS.clear();
        VISITS.clear();
        nextSlot = 0;
        dirty = false;
        Path f = file(server);
        if (Files.exists(f)) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
                if (root.has("next_slot")) {
                    nextSlot = root.get("next_slot").getAsInt();
                }
                if (root.has("rooms")) {
                    for (var e : root.getAsJsonObject("rooms").entrySet()) {
                        UUID uuid = UUID.fromString(e.getKey());
                        JsonObject o = e.getValue().getAsJsonObject();
                        Room r = new Room(o.get("room_id").getAsString(), o.get("slot").getAsInt(), uuid);
                        ROOMS.put(uuid, r);
                        nextSlot = Math.max(nextSlot, r.slot + 1);
                    }
                }
                if (root.has("visits")) {
                    for (var e : root.getAsJsonObject("visits").entrySet()) {
                        UUID uuid = UUID.fromString(e.getKey());
                        JsonObject o = e.getValue().getAsJsonObject();
                        Visit v = new Visit();
                        v.dimension = o.get("dimension").getAsString();
                        v.x = o.get("x").getAsDouble();
                        v.y = o.get("y").getAsDouble();
                        v.z = o.get("z").getAsDouble();
                        v.yaw = o.get("yaw").getAsFloat();
                        v.pitch = o.get("pitch").getAsFloat();
                        VISITS.put(uuid, v);
                    }
                }
            } catch (Throwable t) {
                AiItems.LOGGER.warn("[ai_items] failed to load sanctum data: {}", t.toString());
            }
        }
        AiItems.LOGGER.info("[ai_items] sanctum dimension present={} rooms={} visits={}",
                server.getLevel(SANCTUM_KEY) != null, ROOMS.size(), VISITS.size());
    }

    public static synchronized void onServerStopping(MinecraftServer server) {
        save(server);
    }

    public static synchronized void save(MinecraftServer server) {
        try {
            Path f = file(server);
            Files.createDirectories(f.getParent());
            JsonObject root = new JsonObject();
            root.addProperty("schema_version", 1);
            root.addProperty("next_slot", nextSlot);
            JsonObject rooms = new JsonObject();
            for (var e : ROOMS.entrySet()) {
                JsonObject o = new JsonObject();
                o.addProperty("room_id", e.getValue().id);
                o.addProperty("slot", e.getValue().slot);
                rooms.add(e.getKey().toString(), o);
            }
            root.add("rooms", rooms);
            JsonObject visits = new JsonObject();
            for (var e : VISITS.entrySet()) {
                JsonObject o = new JsonObject();
                o.addProperty("dimension", e.getValue().dimension);
                o.addProperty("x", e.getValue().x);
                o.addProperty("y", e.getValue().y);
                o.addProperty("z", e.getValue().z);
                o.addProperty("yaw", e.getValue().yaw);
                o.addProperty("pitch", e.getValue().pitch);
                visits.add(e.getKey().toString(), o);
            }
            root.add("visits", visits);
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, JsonUtil.GSON.toJson(root) + "\n", StandardCharsets.UTF_8);
            try {
                Files.move(tmp, f, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
            dirty = false;
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] failed to save sanctum data: {}", t.toString());
        }
    }

    public static synchronized Room getOrCreateRoom(MinecraftServer server, UUID uuid) {
        Room existing = ROOMS.get(uuid);
        if (existing != null) {
            return existing;
        }
        int slot = nextSlot++;
        Room room = new Room("r_" + String.format("%04d", slot + 1), slot, uuid);
        ROOMS.put(uuid, room);
        save(server);
        AiItems.LOGGER.info("[ai_items] allocated sanctum room {} slot={} for {}", room.id, slot, uuid);
        return room;
    }

    public static synchronized Room getRoom(UUID uuid) {
        return ROOMS.get(uuid);
    }

    private static Visit captureVisit(ServerPlayer player) {
        VISITS.computeIfAbsent(player.getUUID(), k -> {
            Visit v = new Visit();
            v.dimension = player.level().dimension().identifier().toString();
            v.x = player.getX();
            v.y = player.getY();
            v.z = player.getZ();
            v.yaw = player.getYRot();
            v.pitch = player.getXRot();
            return v;
        });
        return VISITS.get(player.getUUID());
    }

    public static boolean isSanctum(Level level) {
        return level.dimension().equals(SANCTUM_KEY);
    }

    public static Room roomAt(Level level, BlockPos pos) {
        if (!isSanctum(level)) {
            return null;
        }
        Room nearest = null;
        double best = 72 * 72;
        for (Room r : ROOMS.values()) {
            double dx = pos.getX() - r.centerX();
            double dz = pos.getZ() - r.centerZ();
            double d2 = dx * dx + dz * dz;
            if (d2 < best) {
                best = d2;
                nearest = r;
            }
        }
        return nearest;
    }

    public static boolean isProtected(Level level, BlockPos pos) {
        if (!isSanctum(level)) {
            return false;
        }
        Room room = roomAt(level, pos);
        if (room != null) {
            return true;
        }
        // 防止在圣所维度其他地方破坏/放置（整个维度都是浮空圣所）
        return true;
    }

    public static boolean enterSanctum(MinecraftServer server, ServerPlayer player, String deliveryId) {
        ServerLevel sanctum = server.getLevel(SANCTUM_KEY);
        if (sanctum == null) {
            player.sendSystemMessage(Component.literal("圣所维度还没加载：请先完全退出世界并重新进入一次").withStyle(ChatFormatting.RED));
            return false;
        }
        if (!isSanctum(player.level())) {
            captureVisit(player);
        }
        Room room = getOrCreateRoom(server, player.getUUID());
        buildRoom(sanctum, room);
        Vec3 arrival = room.arrival();
        boolean ok = player.teleportTo(sanctum, arrival.x, arrival.y, arrival.z, Set.of(), 0.0F, 0.0F, true);
        if (!ok) {
            player.teleportTo(sanctum, arrival.x, arrival.y, arrival.z, Set.of(), 0.0F, 0.0F, false);
        }
        sanctum.playSound(null, arrival.x, arrival.y, arrival.z, SoundEvents.END_PORTAL_SPAWN, SoundSource.BLOCKS, 0.8F, 1.25F);
        PortalManager.openExitPortal(sanctum, player, deliveryId, room.exitCenter());
        StagingManager.onEnteredSanctum(server, player, deliveryId);
        save(server);
        player.sendSystemMessage(Component.literal("【异空间】你走进了自己的加载空间，正在加载许愿内容……加载完成后右侧传送门可返回原世界。")
                .withStyle(ChatFormatting.GOLD));
        AiItems.LOGGER.info("[ai_items] {} entered sanctum room {} delivery={}", player.getName().getString(), room.id, deliveryId);
        return true;
    }

    public static boolean returnToOrigin(MinecraftServer server, ServerPlayer player, String deliveryId) {
        PortalManager.closeExitPortal(player.getUUID(), deliveryId);
        Visit v;
        synchronized (SanctumManager.class) {
            v = VISITS.remove(player.getUUID());
            dirty = true;
        }
        ServerLevel target = server.overworld();
        Vec3 pos;
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        if (v != null) {
            Identifier dimId = Identifier.tryParse(v.dimension);
            ResourceKey<Level> key = dimId == null ? Level.OVERWORLD : ResourceKey.create(Registries.DIMENSION, dimId);
            ServerLevel resolved = server.getLevel(key);
            if (resolved != null) {
                target = resolved;
            }
            pos = new Vec3(v.x, v.y, v.z);
            yaw = v.yaw;
            pitch = v.pitch;
        } else {
            BlockPos spawn = target.getRespawnData().pos();
            pos = new Vec3(spawn.getX() + 0.5, spawn.getY() + 1.0, spawn.getZ() + 0.5);
        }
        boolean ok = player.teleportTo(target, pos.x, pos.y, pos.z, Set.of(), yaw, pitch, true);
        if (!ok) {
            player.teleportTo(target, pos.x, pos.y, pos.z, Set.of(), yaw, pitch, false);
        }
        target.playSound(null, pos.x, pos.y, pos.z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.8F, 1.2F);
        StagingManager.onReturned(server, player, deliveryId);
        save(server);
        AiItems.LOGGER.info("[ai_items] {} returned from sanctum delivery={}", player.getName().getString(), deliveryId);
        return true;
    }

    public static void onPlayerJoin(MinecraftServer server, ServerPlayer player) {
        if (!isSanctum(player.level())) {
            return;
        }
        Room room = getOrCreateRoom(server, player.getUUID());
        buildRoom((ServerLevel) player.level(), room);
        Vec3 arrival = room.arrival();
        if (player.position().distanceToSqr(arrival) > 60 * 60 || player.getY() < 55) {
            player.teleportTo((ServerLevel) player.level(), arrival.x, arrival.y, arrival.z, Set.of(), 0.0F, 0.0F, true);
        }
        PortalManager.ensureExitPortalForPlayer(server, player);
    }

    public static void onServerTick(MinecraftServer server) {
        if (server.getPlayerList() == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!isSanctum(player.level())) {
                continue;
            }
            Room room = getRoom(player.getUUID());
            if (room == null) {
                room = getOrCreateRoom(server, player.getUUID());
            }
            if (player.getY() < 55) {
                Vec3 arrival = room.arrival();
                player.teleportTo((ServerLevel) player.level(), arrival.x, arrival.y, arrival.z, Set.of(), 0.0F, 0.0F, true);
                player.sendSystemMessage(Component.literal("【圣所】虚空把你拉回了房间。").withStyle(ChatFormatting.GRAY));
            } else {
                double dx = player.getX() - (room.centerX() + 0.5);
                double dz = player.getZ() - (room.centerZ() + 0.5);
                if (dx * dx + dz * dz > 64 * 64) {
                    Vec3 arrival = room.arrival();
                    player.teleportTo((ServerLevel) player.level(), arrival.x, arrival.y, arrival.z, Set.of(), 0.0F, 0.0F, true);
                    player.sendSystemMessage(Component.literal("【圣所】这里不是你的房间，已把你送回自己的圣所。").withStyle(ChatFormatting.GRAY));
                }
            }
        }
        synchronized (SanctumManager.class) {
            if (dirty) {
                save(server);
            }
        }
    }

    public static void registerProtection() {
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> !isSanctum(level));
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> isSanctum(level) ? InteractionResult.FAIL : InteractionResult.PASS);
    }

    private static void buildRoom(ServerLevel level, Room room) {
        int cx = room.centerX();
        int cz = room.centerZ();
        int cy = ROOM_CENTER_Y;
        // 强制加载房间中央 3x3 区块，保证方块和实体生成稳定
        int ccx = cx >> 4;
        int ccz = cz >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.getChunkAt(new BlockPos((ccx + dx) * 16 + 8, cy, (ccz + dz) * 16 + 8));
            }
        }
        BlockState blackstone = Blocks.POLISHED_BLACKSTONE.defaultBlockState();
        BlockState bricks = Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState();
        BlockState gilded = Blocks.GILDED_BLACKSTONE.defaultBlockState();
        BlockState gold = Blocks.GOLD_BLOCK.defaultBlockState();
        BlockState quartz = Blocks.CHISELED_QUARTZ_BLOCK.defaultBlockState();
        BlockState lantern = Blocks.SEA_LANTERN.defaultBlockState();
        BlockState amethyst = Blocks.AMETHYST_BLOCK.defaultBlockState();
        BlockState rod = Blocks.END_ROD.defaultBlockState();
        BlockState chiseled = Blocks.CHISELED_POLISHED_BLACKSTONE.defaultBlockState();
        int floorY = cy - 1;
        // 圆形地板
        for (int dx = -11; dx <= 11; dx++) {
            for (int dz = -11; dz <= 11; dz++) {
                double r = Math.sqrt(dx * dx + dz * dz);
                if (r > 10.6) {
                    continue;
                }
                BlockState state;
                if (r >= 9.2) {
                    state = bricks;
                } else if (r >= 5.8 && r <= 6.5) {
                    state = gilded;
                } else if (r <= 2.0) {
                    state = gold;
                } else if (r >= 7.5 && r <= 8.2) {
                    state = amethyst;
                } else {
                    state = blackstone;
                }
                level.setBlock(new BlockPos(cx + dx, floorY, cz + dz), state, 3);
            }
        }
        // 四个方位海晶灯
        for (int[] d : new int[][]{{9, 0}, {-9, 0}, {0, 9}, {0, -9}}) {
            level.setBlock(new BlockPos(cx + d[0], floorY, cz + d[1]), lantern, 3);
        }
        // 四根立柱（避开入口与出口方向）
        for (int[] p : new int[][]{{-7, -7}, {7, -7}, {-7, 7}, {7, 7}}) {
            int px = cx + p[0];
            int pz = cz + p[1];
            level.setBlock(new BlockPos(px, cy, pz), chiseled, 3);
            level.setBlock(new BlockPos(px, cy + 1, pz), bricks, 3);
            level.setBlock(new BlockPos(px, cy + 2, pz), amethyst, 3);
            level.setBlock(new BlockPos(px, cy + 3, pz), gold, 3);
            level.setBlock(new BlockPos(px, cy + 4, pz), lantern, 3);
            level.setBlock(new BlockPos(px, cy + 5, pz), rod, 3);
        }
        // 中央祭台
        level.setBlock(new BlockPos(cx, floorY, cz), gold, 3);
        level.setBlock(new BlockPos(cx, cy, cz), quartz, 3);
        level.setBlock(new BlockPos(cx, cy + 1, cz), gold, 3);
        // 清空祭台上方与入口/出口区域，避免残留方块挡住展示
        for (int dy = cy; dy <= cy + 5; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos p = new BlockPos(cx + dx, dy, cz + dz);
                    if (!(dx == 0 && (dz == 0 && dy <= cy + 1))) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
            // 出口位置 (0,+7) 与到达位置 (0,-5) 上方清空
            for (int dx = -1; dx <= 1; dx++) {
                level.setBlock(new BlockPos(cx + dx, dy, cz + 7), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(new BlockPos(cx + dx, dy, cz - 5), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(new BlockPos(cx + dx, dy, cz + 6), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(new BlockPos(cx + dx, dy, cz - 6), Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }
}
