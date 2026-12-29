package com.danxcheng.aiitems.item;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

import java.util.Map;

public final class SoundUtil {
    private SoundUtil() {}

    private static final Map<String, SoundEvent> SOUNDS = Map.ofEntries(
            Map.entry("minecraft:block.beacon.activate", SoundEvents.BEACON_ACTIVATE),
            Map.entry("minecraft:block.beacon.ambient", SoundEvents.BEACON_AMBIENT),
            Map.entry("minecraft:block.end_portal.spawn", SoundEvents.END_PORTAL_SPAWN),
            Map.entry("minecraft:block.end_portal_frame.fill", SoundEvents.END_PORTAL_FRAME_FILL),
            Map.entry("minecraft:entity.lightning_bolt.thunder", SoundEvents.LIGHTNING_BOLT_THUNDER),
            Map.entry("minecraft:block.amethyst_block.chime", SoundEvents.AMETHYST_BLOCK_CHIME),
            Map.entry("minecraft:block.amethyst_block.resonate", SoundEvents.AMETHYST_BLOCK_RESONATE),
            Map.entry("minecraft:block.conduit.activate", SoundEvents.CONDUIT_ACTIVATE),
            Map.entry("minecraft:entity.wither.spawn", SoundEvents.WITHER_SPAWN),
            Map.entry("minecraft:item.trident.thunder", SoundEvents.LIGHTNING_BOLT_THUNDER),
            Map.entry("minecraft:entity.enderman.teleport", SoundEvents.ENDERMAN_TELEPORT),
            Map.entry("minecraft:block.respawn_anchor.charge", SoundEvents.RESPAWN_ANCHOR_CHARGE),
            Map.entry("minecraft:entity.experience_orb.pickup", SoundEvents.EXPERIENCE_ORB_PICKUP),
            Map.entry("minecraft:entity.ender_dragon.growl", SoundEvents.ENDER_DRAGON_GROWL)
    );

    private static final Map<String, ParticleOptions> PARTICLES = Map.ofEntries(
            Map.entry("end_rod", ParticleTypes.END_ROD),
            Map.entry("flame", ParticleTypes.FLAME),
            Map.entry("soul_fire_flame", ParticleTypes.SOUL_FIRE_FLAME),
            Map.entry("electric_spark", ParticleTypes.ELECTRIC_SPARK),
            Map.entry("enchant", ParticleTypes.ENCHANT),
            Map.entry("end_portal", ParticleTypes.PORTAL),
            Map.entry("portal", ParticleTypes.PORTAL),
            Map.entry("reverse_portal", ParticleTypes.REVERSE_PORTAL),
            Map.entry("glistering", ParticleTypes.GLOW),
            Map.entry("happy_villager", ParticleTypes.HAPPY_VILLAGER),
            Map.entry("smoke", ParticleTypes.SMOKE),
            Map.entry("cloud", ParticleTypes.CLOUD),
            Map.entry("dragon_breath", ParticleTypes.WITCH),
            Map.entry("witch", ParticleTypes.WITCH),
            Map.entry("instant_effect", ParticleTypes.ENCHANT),
            Map.entry("firework", ParticleTypes.FIREWORK)
    );

    public static SoundEvent sound(String id) {
        return SOUNDS.getOrDefault(id, SoundEvents.AMETHYST_BLOCK_CHIME);
    }

    public static ParticleOptions particle(String id) {
        return PARTICLES.getOrDefault(id, ParticleTypes.END_ROD);
    }

    public static void particles(ServerLevel level, double x, double y, double z, String particle, int count, double radius) {
        ParticleOptions type = particle(particle);
        level.sendParticles(type, x, y, z, Math.max(1, Math.min(count, 500)),
                radius, radius * 0.5, radius, 0.02);
    }
}
