package com.danxcheng.aiitems.registry;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.entity.GenericEntity;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

public final class ModEntities {
    public static final Identifier GENERIC_ENTITY_ID = Identifier.fromNamespaceAndPath("ai_items", "generic_entity");

    public static final EntityType<GenericEntity> GENERIC_ENTITY = Registry.register(
            BuiltInRegistries.ENTITY_TYPE,
            GENERIC_ENTITY_ID,
            EntityType.Builder.<GenericEntity>of(GenericEntity::new, MobCategory.MISC)
                    .sized(0.9f, 1.4f)
                    .clientTrackingRange(10)
                    .build(ResourceKey.create(Registries.ENTITY_TYPE, GENERIC_ENTITY_ID))
    );

    private ModEntities() {}

    public static void init() {
        AiItems.LOGGER.info("[ai_items] registered generic entity {}", GENERIC_ENTITY_ID);
    }
}
