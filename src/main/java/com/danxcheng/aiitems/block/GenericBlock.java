package com.danxcheng.aiitems.block;

import com.danxcheng.aiitems.content.ContentDefinition;
import com.danxcheng.aiitems.content.ContentStore;
import com.danxcheng.aiitems.item.ItemFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public class GenericBlock extends Block implements EntityBlock {
    public GenericBlock(Properties props) {
        super(props);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new GenericBlockEntity(pos, state);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel sl && sl.getBlockEntity(pos) instanceof GenericBlockEntity be) {
            String cid = be.getContentId();
            if (!cid.isBlank()) {
                var id = net.minecraft.resources.Identifier.tryParse(cid);
                ContentDefinition def = id == null ? null : ContentStore.definition(id);
                if (def != null) ItemFactory.runActions(def, sl, player, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
            }
        }
        return InteractionResult.SUCCESS;
    }
}
