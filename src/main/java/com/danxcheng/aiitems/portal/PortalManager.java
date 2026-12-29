package com.danxcheng.aiitems.portal;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.display.DisplayUtil;
import com.danxcheng.aiitems.staging.StagingManager;
import com.danxcheng.aiitems.registry.ModItems;
import com.danxcheng.aiitems.sanctum.SanctumManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 古一法阵风格传送门：ItemDisplay 动画圆环 + 服务端粒子环 + 音效 + 独立 AABB 进入判定。
 * 传送门只允许 owner 进入；入口门通向个人圣所，圣所里的出口门返回原位置。
 */
public final class PortalManager {
    public static final class Portal {
        public final String id;
        public final UUID owner;
        public final String deliveryId;
        public final ResourceKey<Level> world;
        public final Vec3 center;
        public final boolean exit;
        public final long expiresAt;
        public final Display.ItemDisplay display;

        public Portal(String id, UUID owner, String deliveryId, ResourceKey<Level> world,
                      Vec3 center, boolean exit, long expiresAt, Display.ItemDisplay display) {
            this.id = id;
            this.owner = owner;
            this.deliveryId = deliveryId;
            this.world = world;
            this.center = center;
            this.exit = exit;
            this.expiresAt = expiresAt;
            this.display = display;
        }
    }

    private static final Map<String, Portal> PORTALS = new LinkedHashMap<>();
    private static int nextId = 1;
    private static int tickCounter = 0;

    private PortalManager() {
    }

    public static Portal getPortal(String id) {
        return PORTALS.get(id);
    }

    public static void onServerStarted(MinecraftServer server) {
        DisplayUtil.cleanupTagged(server, "ai_items_");
        PORTALS.clear();
        nextId = 1;
    }

    public static String openEntryPortal(ServerLevel level, ServerPlayer player, String deliveryId) {
        closePortalsForOwner(player.getUUID(), false);
        Vec3 center = findPortalCenter(level, player);
        ItemStack visual = new ItemStack(ModItems.LEGACY_PORTAL_VISUAL);
        Display.ItemDisplay display = DisplayUtil.spawnItemDisplay(level, center.x, center.y, center.z,
                visual, 4.2F, true, "ai_items_portal");
        if (display == null) {
            return null;
        }
        String id = "port_" + (nextId++);
        Portal p = new Portal(id, player.getUUID(), deliveryId, level.dimension(), center, false,
                System.currentTimeMillis() + 180_000L, display);
        PORTALS.put(id, p);
        level.playSound(null, center.x, center.y, center.z, SoundEvents.END_PORTAL_SPAWN, SoundSource.BLOCKS, 0.9F, 1.25F);
        level.playSound(null, center.x, center.y, center.z, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7F, 1.4F);
        burst(level, p, player);
        AiItems.LOGGER.info("[ai_items] opened entry portal {} owner={} delivery={} at {},{},{}",
                id, player.getName().getString(), deliveryId,
                String.format("%.2f", center.x), String.format("%.2f", center.y), String.format("%.2f", center.z));
        return id;
    }

    public static String openExitPortal(ServerLevel level, ServerPlayer owner, String deliveryId, Vec3 center) {
        closePortalsForOwner(owner.getUUID(), true);
        ItemStack visual = new ItemStack(ModItems.LEGACY_PORTAL_VISUAL);
        Display.ItemDisplay display = DisplayUtil.spawnItemDisplay(level, center.x, center.y, center.z,
                visual, 3.6F, true, "ai_items_portal");
        if (display == null) {
            return null;
        }
        String id = "port_" + (nextId++);
        Portal p = new Portal(id, owner.getUUID(), deliveryId, level.dimension(), center, true,
                Long.MAX_VALUE, display);
        PORTALS.put(id, p);
        level.playSound(null, center.x, center.y, center.z, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 0.5F, 1.6F);
        burst(level, p, owner);
        AiItems.LOGGER.info("[ai_items] opened exit portal {} owner={} delivery={} at {},{},{}",
                id, owner.getName().getString(), deliveryId,
                String.format("%.2f", center.x), String.format("%.2f", center.y), String.format("%.2f", center.z));
        return id;
    }

    public static void ensureExitPortalForPlayer(MinecraftServer server, ServerPlayer player) {
        if (!SanctumManager.isSanctum(player.level())) {
            return;
        }
        String deliveryId = StagingManager.activeEnteredDeliveryId(player.getUUID());
        if (deliveryId == null) {
            deliveryId = "return";
        }
        for (Portal p : PORTALS.values()) {
            if (p.exit && p.owner.equals(player.getUUID()) && p.deliveryId.equals(deliveryId)) {
                return;
            }
        }
        SanctumManager.Room room = SanctumManager.getOrCreateRoom(server, player.getUUID());
        openExitPortal((ServerLevel) player.level(), player, deliveryId, room.exitCenter());
    }

    public static void closePortal(String id) {
        Portal p = PORTALS.remove(id);
        if (p == null) {
            return;
        }
        if (p.display != null && p.display.isAlive()) {
            p.display.discard();
        }
        ServerLevel level = p.display == null ? null : (ServerLevel) p.display.level();
        if (level != null) {
            level.playSound(null, p.center.x, p.center.y, p.center.z, SoundEvents.ENDERMAN_TELEPORT,
                    SoundSource.BLOCKS, 0.7F, 1.3F);
        }
    }

    private static void closePortalsForOwner(UUID owner, boolean onlyExit) {
        List<Portal> list = new ArrayList<>(PORTALS.values());
        for (Portal p : list) {
            if (p.owner.equals(owner) && (!onlyExit || p.exit)) {
                closePortal(p.id);
            }
        }
    }

    public static void closeExitPortal(UUID owner, String deliveryId) {
        List<Portal> list = new ArrayList<>(PORTALS.values());
        for (Portal p : list) {
            if (p.exit && p.owner.equals(owner) && p.deliveryId.equals(deliveryId)) {
                closePortal(p.id);
            }
        }
    }

    public static void onPortalExpired(MinecraftServer server, Portal p) {
        if (p.exit) {
            return;
        }
        PortalManager.closePortal(p.id);
        StagingManager.onPortalExpired(server, p.deliveryId);
    }

    public static void onServerTick(MinecraftServer server) {
        if (PORTALS.isEmpty()) {
            return;
        }
        tickCounter++;
        if (server.getPlayerList() == null) {
            return;
        }
        List<Portal> snapshot = new ArrayList<>(PORTALS.values());
        for (Portal p : snapshot) {
            if (System.currentTimeMillis() > p.expiresAt) {
                if (p.exit) {
                    closePortal(p.id);
                } else {
                    onPortalExpired(server, p);
                }
                continue;
            }
            ServerLevel level = server.getLevel(p.world);
            if (level == null) {
                closePortal(p.id);
                continue;
            }
            ServerPlayer owner = server.getPlayerList().getPlayer(p.owner);
            if (owner != null && tickCounter % 2 == 0) {
                emitParticles(level, p, owner);
            }
            if (owner != null && owner.level().dimension().equals(p.world)) {
                Vec3 d = owner.position().subtract(p.center);
                double horiz2 = d.x * d.x + d.z * d.z;
                double vert = Math.abs((owner.getY() + 1.0) - p.center.y);
                if (horiz2 <= 1.9 * 1.9 && vert <= 2.4) {
                    closePortal(p.id);
                    if (p.exit) {
                        SanctumManager.returnToOrigin(server, owner, p.deliveryId);
                    } else {
                        SanctumManager.enterSanctum(server, owner, p.deliveryId);
                    }
                }
            }
        }
    }

    private static Vec3 findPortalCenter(ServerLevel level, ServerPlayer player) {
        Vec3 look = player.getLookAngle();
        double lx = look.x;
        double lz = look.z;
        double len = Math.sqrt(lx * lx + lz * lz);
        if (len < 1e-4) {
            lx = 0;
            lz = 1;
            len = 1;
        }
        lx /= len;
        lz /= len;
        int feetY = player.blockPosition().getY();
        double[] angles = {0, 0.5, -0.5, 1.0, -1.0, 1.57, -1.57, 3.14};
        double[] dists = {3.0, 4.0, 2.5, 5.0};
        Vec3 fallback = null;
        for (double dist : dists) {
            for (double ang : angles) {
                double ca = Math.cos(ang), sa = Math.sin(ang);
                double dx = lx * ca - lz * sa;
                double dz = lx * sa + lz * ca;
                int bx = (int) Math.floor(player.getX() + dx * dist);
                int bz = (int) Math.floor(player.getZ() + dz * dist);
                Vec3 center = new Vec3(bx + 0.5, feetY + 2.0, bz + 0.5);
                if (fallback == null) {
                    fallback = center;
                }
                if (isOpenColumn(level, bx, feetY, bz)) {
                    return center;
                }
            }
        }
        return fallback != null ? fallback : new Vec3(player.getX() + lx * 3, player.getY() + 2.0, player.getZ() + lz * 3);
    }

    private static boolean isOpenColumn(ServerLevel level, int bx, int feetY, int bz) {
        for (int dy = 0; dy <= 3; dy++) {
            BlockPos p = new BlockPos(bx, feetY + dy, bz);
            if (!level.getBlockState(p).isAir()) {
                return false;
            }
        }
        return true;
    }

    private static void basis(Portal p, ServerPlayer owner, double[] tangentOut, double[] upOut) {
        double dx = p.center.x - owner.getX();
        double dz = p.center.z - owner.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-4) {
            dx = 0;
            dz = 1;
            len = 1;
        }
        dx /= len;
        dz /= len;
        tangentOut[0] = -dz;
        tangentOut[1] = dx;
        upOut[0] = 0;
        upOut[1] = 1;
    }

    private static void emitParticles(ServerLevel level, Portal p, ServerPlayer owner) {
        double[] tangent = new double[2];
        double[] up = new double[2];
        basis(p, owner, tangent, up);
        double radius = p.exit ? 1.45 : 1.7;
        double phase = (tickCounter * 0.12) % (Math.PI * 2);
        int points = 10;
        for (int i = 0; i < points; i++) {
            double a = phase + i * Math.PI * 2 / points;
            double ox = tangent[0] * Math.cos(a) * radius;
            double oz = tangent[1] * Math.cos(a) * radius;
            double oy = Math.sin(a) * radius;
            double x = p.center.x + ox;
            double y = p.center.y + oy;
            double z = p.center.z + oz;
            level.sendParticles(ParticleTypes.COPPER_FIRE_FLAME, x, y, z, 1, 0.03, 0.03, 0.03, 0.01);
            if (i % 3 == 0) {
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, x, y, z, 1, 0.02, 0.02, 0.02, 0.01);
            }
            if (i % 5 == 0) {
                level.sendParticles(ParticleTypes.END_ROD, x, y, z, 1, 0.01, 0.01, 0.01, 0.005);
            }
        }
        if (tickCounter % 8 == 0) {
            level.sendParticles(ParticleTypes.FLAME, p.center.x, p.center.y, p.center.z, 2, 0.4, 0.8, 0.4, 0.01);
        }
    }

    private static void burst(ServerLevel level, Portal p, ServerPlayer owner) {
        double[] tangent = new double[2];
        double[] up = new double[2];
        basis(p, owner, tangent, up);
        double radius = 1.7;
        for (int i = 0; i < 32; i++) {
            double a = i * Math.PI * 2 / 32;
            double x = p.center.x + tangent[0] * Math.cos(a) * radius;
            double z = p.center.z + tangent[1] * Math.cos(a) * radius;
            double y = p.center.y + Math.sin(a) * radius;
            level.sendParticles(ParticleTypes.COPPER_FIRE_FLAME, x, y, z, 2, 0.08, 0.08, 0.08, 0.02);
            if (i % 2 == 0) {
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, x, y, z, 1, 0.05, 0.05, 0.05, 0.02);
            }
            if (i % 4 == 0) {
                level.sendParticles(ParticleTypes.END_ROD, x, y, z, 1, 0.05, 0.05, 0.05, 0.02);
            }
        }
        level.sendParticles(ParticleTypes.FLAME, p.center.x, p.center.y, p.center.z, 12, 0.6, 1.2, 0.6, 0.03);
    }
}
