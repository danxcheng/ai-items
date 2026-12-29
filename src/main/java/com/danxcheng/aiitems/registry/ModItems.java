package com.danxcheng.aiitems.registry;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.item.GenericItem;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;

public final class ModItems {
    public static final Identifier GENERIC_ITEM_ID = Identifier.fromNamespaceAndPath("ai_items", "generic_item");

    public static final Item GENERIC_ITEM = Registry.register(
            BuiltInRegistries.ITEM,
            GENERIC_ITEM_ID,
            new GenericItem(new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, GENERIC_ITEM_ID))
                    .stacksTo(1))
    );

    // ---- 0.11 旧版静态载体物品：仅为旧世界存档兼容注册（不再用于 0.12 新内容） ----
    public static final Item LEGACY_DYNAMIC_WEAPON = registerLegacy("dynamic_weapon",
            new GenericItem(new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("ai_items", "dynamic_weapon")))
                    .stacksTo(1).durability(1000)));
    public static final Item LEGACY_DYNAMIC_TOOL = registerLegacy("dynamic_tool",
            new GenericItem(new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("ai_items", "dynamic_tool")))
                    .stacksTo(1).durability(1000)));
    public static final Item LEGACY_DYNAMIC_CONSUMABLE = registerLegacy("dynamic_consumable",
            new GenericItem(new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("ai_items", "dynamic_consumable")))
                    .stacksTo(16)));
    public static final Item LEGACY_PORTAL_VISUAL = registerLegacy("portal_visual",
            new Item(new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("ai_items", "portal_visual")))
                    .stacksTo(1)));

    private static Item registerLegacy(String name, Item item) {
        Identifier id = Identifier.fromNamespaceAndPath("ai_items", name);
        Item registered = Registry.register(BuiltInRegistries.ITEM, id, item);
        AiItems.LOGGER.info("[ai_items] registered legacy compatibility item {}", id);
        return registered;
    }

    private ModItems() {}

    public static void init() {
        AiItems.LOGGER.info("[ai_items] registered generic item {}", GENERIC_ITEM_ID);
    }
}
