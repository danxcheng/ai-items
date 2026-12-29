package com.danxcheng.aiitems.registry;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.block.GenericBlock;
import com.danxcheng.aiitems.block.GenericBlockEntity;
import com.danxcheng.aiitems.block.GenericBlockItem;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;

public final class ModBlocks {
    public static final Identifier BLOCK_ID = Identifier.fromNamespaceAndPath("ai_items", "generic_block");
    public static final Identifier ITEM_ID = Identifier.fromNamespaceAndPath("ai_items", "generic_block_item");

    public static final Block GENERIC_BLOCK = Registry.register(
            BuiltInRegistries.BLOCK,
            BLOCK_ID,
            new GenericBlock(BlockBehaviour.Properties.of()
                    .setId(ResourceKey.create(Registries.BLOCK, BLOCK_ID))
                    .strength(2.0f)
                    .sound(SoundType.STONE)
                    .noOcclusion()
                    .lightLevel(state -> 7))
    );

    public static final BlockEntityType<GenericBlockEntity> GENERIC_BLOCK_ENTITY = Registry.register(
            BuiltInRegistries.BLOCK_ENTITY_TYPE,
            Identifier.fromNamespaceAndPath("ai_items", "generic_block_entity"),
            FabricBlockEntityTypeBuilder.create(GenericBlockEntity::new, GENERIC_BLOCK).build()
    );

    public static final Item GENERIC_BLOCK_ITEM = Registry.register(
            BuiltInRegistries.ITEM,
            ITEM_ID,
            new GenericBlockItem(GENERIC_BLOCK, new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, ITEM_ID))
                    .stacksTo(64)
                    .rarity(Rarity.COMMON))
    );

    private ModBlocks() {}

    public static void init() {
        AiItems.LOGGER.info("[ai_items] registered generic block {} + block item + block entity", BLOCK_ID);
    }
}
