package com.danxcheng.aiitems.item;

import com.danxcheng.aiitems.content.ContentDefinition;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.content.Params;
import com.danxcheng.aiitems.registry.ModComponents;
import com.danxcheng.aiitems.registry.ModItems;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

public final class ItemFactory {
    private ItemFactory() {}

    public static ItemStack create(ContentDefinition def, int count) {
        ItemStack stack = new ItemStack(ModItems.GENERIC_ITEM, Math.max(1, count));
        stack.set(ModComponents.CONTENT_ID, def.id());
        String name = def.name();
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        if (!def.description().isBlank()) {
            List<Component> lines = new ArrayList<>();
            for (String line : def.description().split("\\n")) lines.add(Component.literal(line));
            stack.set(DataComponents.LORE, new ItemLore(lines));
        }
        stack.set(DataComponents.RARITY, switch (def.rarity()) {
            case "uncommon" -> Rarity.UNCOMMON;
            case "rare" -> Rarity.RARE;
            case "epic" -> Rarity.EPIC;
            default -> Rarity.COMMON;
        });
        String model = def.itemModel();
        if (!model.isBlank()) {
            Identifier mid = Identifier.tryParse(model);
            if (mid != null) stack.set(DataComponents.ITEM_MODEL, mid);
        }
        return stack;
    }

    public static ItemStack blockItem(ContentDefinition def) {
        ItemStack stack = new ItemStack(ModBlocksHolder.GENERIC_BLOCK_ITEM);
        stack.set(ModComponents.CONTENT_ID, def.id());
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(def.name()));
        if (!def.description().isBlank()) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal(def.description()));
            stack.set(DataComponents.LORE, new ItemLore(lines));
        }
        String model = def.itemModel();
        if (!model.isBlank()) {
            Identifier mid = Identifier.tryParse(model);
            if (mid != null) stack.set(DataComponents.ITEM_MODEL, mid);
        }
        return stack;
    }

    public static void runActions(ContentDefinition def, ServerLevel level, net.minecraft.world.entity.player.Player player,
                                  double x, double y, double z) {
        var actions = JsonUtil.arr(def.behavior(), "on_use");
        if (actions == null) return;
        for (var el : actions) {
            if (!el.isJsonObject()) continue;
            applyAction(el.getAsJsonObject(), level, player, x, y, z);
        }
    }

    public static void applyAction(com.google.gson.JsonObject a, ServerLevel level, net.minecraft.world.entity.player.Player player,
                                   double x, double y, double z) {
        String type = JsonUtil.str(a, "type", "");
        switch (type) {
            case "heal" -> { if (player != null) player.heal((float) JsonUtil.num(a, "amount", 4)); }
            case "effect" -> {
                if (player == null) return;
                String eff = JsonUtil.str(a, "effect", "minecraft:speed");
                var holder = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.get(Identifier.tryParse(eff));
                if (holder.isPresent()) {
                    player.addEffect(new net.minecraft.world.effect.MobEffectInstance(holder.get(),
                            JsonUtil.i(a, "duration_ticks", 100), JsonUtil.i(a, "amplifier", 0)));
                }
            }
            case "message" -> { if (player != null) player.sendSystemMessage(Component.literal(JsonUtil.str(a, "text", ""))); }
            case "sound" -> level.playSound(null, x, y, z, SoundUtil.sound(JsonUtil.str(a, "sound", "minecraft:block.amethyst_block.chime")),
                    net.minecraft.sounds.SoundSource.PLAYERS, (float) JsonUtil.num(a, "volume", 0.8), 1.0f);
            case "particle" -> SoundUtil.particles(level, x, y, z, JsonUtil.str(a, "particle", "end_rod"),
                    JsonUtil.i(a, "count", 16), JsonUtil.num(a, "radius", 1.5));
            default -> {}
        }
    }
}
