package com.danxcheng.aiitems.command;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.chat.DeliveryCardManager;
import com.danxcheng.aiitems.content.ContentDefinition;
import com.danxcheng.aiitems.content.ContentStore;
import com.danxcheng.aiitems.content.EffectDefinition;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.effect.EffectManager;
import com.danxcheng.aiitems.entity.GenericEntity;
import com.danxcheng.aiitems.item.ItemFactory;
import com.danxcheng.aiitems.registry.ModBlocks;
import com.danxcheng.aiitems.registry.ModEntities;
import com.danxcheng.aiitems.block.GenericBlockEntity;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

public final class AiCommands {
    private AiCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("aiitems")
                .then(Commands.literal("list").executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    src.sendSuccess(() -> Component.literal("[ai_items] revision=" + ContentStore.revision()
                            + " definitions=" + ContentStore.definitions().keySet()
                            + " effects=" + ContentStore.effects().keySet()), false);
                    return 1;
                }))
                .then(Commands.literal("play")
                        .then(Commands.argument("id", StringArgumentType.word()).executes(ctx -> {
                            CommandSourceStack src = ctx.getSource();
                            ServerPlayer player = src.getPlayerOrException();
                            Identifier id = Identifier.tryParse(StringArgumentType.getString(ctx, "id"));
                            EffectDefinition def = id == null ? null : ContentStore.effect(id);
                            if (def == null) { src.sendFailure(Component.literal("unknown effect")); return 0; }
                            JsonObject r = EffectManager.play(src.getServer(), def, player.level(), player.position(), player, null);
                            src.sendSuccess(() -> Component.literal("[ai_items] " + r), false);
                            return JsonUtil.bool(r, "ok", false) ? 1 : 0;
                        })))
                .then(Commands.literal("stop").executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    var ids = EffectManager.stopAllActive(src.getServer(), "CANCELLED");
                    src.sendSuccess(() -> Component.literal("[ai_items] stopped " + ids), false);
                    return 1;
                }))
                .then(Commands.literal("give")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .then(Commands.argument("id", StringArgumentType.word()).executes(ctx -> {
                                    CommandSourceStack src = ctx.getSource();
                                    ServerPlayer p = src.getServer().getPlayerList().getPlayer(StringArgumentType.getString(ctx, "player"));
                                    if (p == null) { src.sendFailure(Component.literal("player offline")); return 0; }
                                    Identifier id = Identifier.tryParse(StringArgumentType.getString(ctx, "id"));
                                    ContentDefinition def = id == null ? null : ContentStore.definition(id);
                                    if (def == null) { src.sendFailure(Component.literal("unknown content")); return 0; }
                                    ItemStack stack = def.kind().equals("block") ? ItemFactory.blockItem(def) : ItemFactory.create(def, 1);
                                    if (!p.getInventory().add(stack)) p.level().addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(p.level(), p.getX(), p.getY(), p.getZ(), stack));
                                    src.sendSuccess(() -> Component.literal("[ai_items] gave " + def.id()), false);
                                    return 1;
                                }))))
                .then(Commands.literal("place")
                        .then(Commands.argument("id", StringArgumentType.word()).executes(ctx -> {
                            CommandSourceStack src = ctx.getSource();
                            ServerPlayer p = src.getPlayerOrException();
                            Identifier id = Identifier.tryParse(StringArgumentType.getString(ctx, "id"));
                            ContentDefinition def = id == null ? null : ContentStore.definition(id);
                            if (def == null || !def.kind().equals("block")) { src.sendFailure(Component.literal("unknown block content")); return 0; }
                            BlockPos pos = p.blockPosition().relative(p.getDirection(), 2);
                            ServerLevel level = p.level();
                            level.setBlock(pos, ModBlocks.GENERIC_BLOCK.defaultBlockState(), 3);
                            if (level.getBlockEntity(pos) instanceof GenericBlockEntity be) be.setContentId(def.id().toString());
                            src.sendSuccess(() -> Component.literal("[ai_items] placed " + def.id() + " at " + pos), false);
                            return 1;
                        })))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("id", StringArgumentType.word()).executes(ctx -> {
                            CommandSourceStack src = ctx.getSource();
                            ServerPlayer p = src.getPlayerOrException();
                            Identifier id = Identifier.tryParse(StringArgumentType.getString(ctx, "id"));
                            ContentDefinition def = id == null ? null : ContentStore.definition(id);
                            if (def == null || !def.kind().equals("entity")) { src.sendFailure(Component.literal("unknown entity content")); return 0; }
                            ServerLevel level = p.level();
                            GenericEntity e = ModEntities.GENERIC_ENTITY.create(level, EntitySpawnReason.COMMAND);
                            if (e == null) { src.sendFailure(Component.literal("spawn failed")); return 0; }
                            Vec3 pos = p.position().add(p.getLookAngle().scale(2.5));
                            e.setPos(pos.x, pos.y, pos.z);
                            e.setContentId(def.id().toString());
                            level.addFreshEntity(e);
                            src.sendSuccess(() -> Component.literal("[ai_items] spawned " + def.id() + " uuid=" + e.getUUID()), false);
                            return 1;
                        })))
                .then(Commands.literal("rollback").executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    JsonObject r = ContentStore.rollback(src.getServer());
                    src.sendSuccess(() -> Component.literal("[ai_items] " + r), false);
                    return JsonUtil.bool(r, "ok", false) ? 1 : 0;
                }))
                .then(Commands.literal("card")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .then(Commands.argument("title", StringArgumentType.greedyString()).executes(ctx -> {
                                    CommandSourceStack src = ctx.getSource();
                                    JsonObject r = DeliveryCardManager.send(src.getServer(), StringArgumentType.getString(ctx, "player"),
                                            StringArgumentType.getString(ctx, "title"), "请选择操作", "立即领取", "稍后", "取消");
                                    src.sendSuccess(() -> Component.literal("[ai_items] " + r), false);
                                    return JsonUtil.bool(r, "ok", false) ? 1 : 0;
                                }))))
        );
    }
}
