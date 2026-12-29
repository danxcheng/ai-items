package com.danxcheng.aiitems.display;

import com.danxcheng.aiitems.AiItems;
import com.mojang.math.Transformation;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.lang.reflect.Method;

/**
 * 26.3 Display.ItemDisplay 的反射封装。
 * 26.3 里 Display#setTransformation / setItemStack 等是 private（Fabric Loom 用 access widener 打开，
 * 我们纯 javac 构建不经过 Loom，所以运行时用反射调用；这些类在 unnamed module，setAccessible 可用）。
 */
public final class DisplayUtil {
    private DisplayUtil() {
    }

    public static Display.ItemDisplay spawnItemDisplay(ServerLevel level, double x, double y, double z,
                                                       ItemStack stack, float scale, boolean verticalBillboard,
                                                       String extraTag) {
        try {
            Display.ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.COMMAND);
            if (display == null) {
                AiItems.LOGGER.warn("[ai_items] failed to create item_display entity");
                return null;
            }
            display.setPos(x, y, z);
            display.setNoGravity(true);
            display.addTag("ai_items_display");
            if (extraTag != null && !extraTag.isBlank()) {
                display.addTag(extraTag);
            }
            invoke(display, Display.ItemDisplay.class, "setItemStack", new Class[]{ItemStack.class}, stack.copy());
            invoke(display, Display.ItemDisplay.class, "setItemTransform", new Class[]{ItemDisplayContext.class}, ItemDisplayContext.FIXED);
            Transformation tr = new Transformation(new Vector3f(0, 0, 0), new Quaternionf(),
                    new Vector3f(scale, scale, scale), new Quaternionf());
            invoke(display, Display.class, "setTransformation", new Class[]{Transformation.class}, tr);
            invoke(display, Display.class, "setBillboardConstraints", new Class[]{Display.BillboardConstraints.class},
                    verticalBillboard ? Display.BillboardConstraints.VERTICAL : Display.BillboardConstraints.FIXED);
            invoke(display, Display.class, "setViewRange", new Class[]{float.class}, 4.0f);
            invoke(display, Display.class, "setWidth", new Class[]{float.class}, Math.max(1.0f, scale));
            invoke(display, Display.class, "setHeight", new Class[]{float.class}, Math.max(1.0f, scale));
            invoke(display, Display.class, "setBrightnessOverride", new Class[]{Brightness.class}, new Brightness(15, 15));
            level.addFreshEntity(display);
            return display;
        } catch (Throwable t) {
            AiItems.LOGGER.error("[ai_items] failed to spawn item display: {}", t.toString());
            return null;
        }
    }

    private static void invoke(Object target, Class<?> cls, String name, Class<?>[] types, Object value) throws Exception {
        Method m = cls.getDeclaredMethod(name, types);
        m.setAccessible(true);
        m.invoke(target, value);
    }

    public static void cleanupTagged(MinecraftServer server, String tagPrefix) {
        for (ServerLevel level : server.getAllLevels()) {
            try {
                for (Entity entity : level.getAllEntities()) {
                    boolean hit = false;
                    for (String tag : entity.entityTags()) {
                        if (tag.startsWith(tagPrefix)) {
                            hit = true;
                            break;
                        }
                    }
                    if (hit) {
                        entity.discard();
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
