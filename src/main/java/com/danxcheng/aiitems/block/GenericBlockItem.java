package com.danxcheng.aiitems.block;

import com.danxcheng.aiitems.registry.ModComponents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;

public class GenericBlockItem extends BlockItem {
    public GenericBlockItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public InteractionResult place(BlockPlaceContext ctx) {
        Identifier cid = ctx.getItemInHand().get(ModComponents.CONTENT_ID);
        InteractionResult res = super.place(ctx);
        if (res.consumesAction() && ctx.getLevel() instanceof ServerLevel sl && cid != null) {
            BlockPos pos = ctx.getClickedPos();
            if (sl.getBlockEntity(pos) instanceof GenericBlockEntity be) {
                be.setContentId(cid.toString());
            }
        }
        return res;
    }
}
