package com.danxcheng.aiitems.item;

import com.danxcheng.aiitems.content.ContentDefinition;
import com.danxcheng.aiitems.content.ContentStore;
import com.danxcheng.aiitems.registry.ModComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public class GenericItem extends Item {
    public GenericItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        Identifier cid = stack.get(ModComponents.CONTENT_ID);
        if (cid == null) return InteractionResult.PASS;
        if (level instanceof ServerLevel sl) {
            ContentDefinition def = ContentStore.definition(cid);
            if (def == null) return InteractionResult.PASS;
            ItemFactory.runActions(def, sl, player, player.getX(), player.getY(), player.getZ());
            return InteractionResult.SUCCESS_SERVER;
        }
        return InteractionResult.SUCCESS;
    }
}
