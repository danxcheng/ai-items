package com.danxcheng.aiitems;

import com.danxcheng.aiitems.chat.AIChatServer;
import com.danxcheng.aiitems.chat.DeliveryCardManager;
import com.danxcheng.aiitems.command.AiCommands;
import com.danxcheng.aiitems.content.ActionQueue;
import com.danxcheng.aiitems.content.CapabilityManager;
import com.danxcheng.aiitems.content.ContentStore;
import com.danxcheng.aiitems.content.ContentSync;
import com.danxcheng.aiitems.content.ScriptHostService;
import com.danxcheng.aiitems.effect.EffectManager;
import com.danxcheng.aiitems.portal.PortalManager;
import com.danxcheng.aiitems.sanctum.SanctumManager;
import com.danxcheng.aiitems.staging.StagingManager;
import com.danxcheng.aiitems.http.AiItemsConfig;
import com.danxcheng.aiitems.http.HttpApiServer;
import com.danxcheng.aiitems.network.Payloads;
import com.danxcheng.aiitems.registry.ModBlocks;
import com.danxcheng.aiitems.registry.ModComponents;
import com.danxcheng.aiitems.registry.ModEntities;
import com.danxcheng.aiitems.registry.ModItems;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AiItems implements ModInitializer {
    public static final String MOD_ID = "ai_items";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    public static final String VERSION = "0.14.0";

    @Override
    public void onInitialize() {
        LOGGER.info("[ai_items] initializing AI Content Runtime {} (MC 26.3 Fabric)", VERSION);
        ModComponents.init();
        ModBlocks.init();
        ModItems.init();
        ModEntities.init();

        // payload registration
        PayloadTypeRegistry.serverboundPlay().register(Payloads.ContentAckC2S.TYPE, Payloads.ContentAckC2S.STREAM_CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.AIChatRequestC2S.TYPE, Payloads.AIChatRequestC2S.STREAM_CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.CardActionC2S.TYPE, Payloads.CardActionC2S.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.ContentBeginS2C.TYPE, Payloads.ContentBeginS2C.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.ContentFileS2C.TYPE, Payloads.ContentFileS2C.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.ContentCompleteS2C.TYPE, Payloads.ContentCompleteS2C.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.AIChatResponseS2C.TYPE, Payloads.AIChatResponseS2C.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.DeliveryCardS2C.TYPE, Payloads.DeliveryCardS2C.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.EffectStateS2C.TYPE, Payloads.EffectStateS2C.STREAM_CODEC);

        ServerPlayNetworking.registerGlobalReceiver(Payloads.ContentAckC2S.TYPE, (payload, ctx) ->
                ContentSync.onAck(ctx.server(), ctx.player(), payload.revision(), payload.ok(), payload.error()));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.AIChatRequestC2S.TYPE, (payload, ctx) ->
                AIChatServer.handle(ctx.server(), ctx.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(Payloads.CardActionC2S.TYPE, (payload, ctx) ->
                DeliveryCardManager.onAction(ctx.server(), ctx.player(), payload));

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> AiCommands.register(dispatcher));
        SanctumManager.registerProtection();

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ContentStore.init(server);
            CapabilityManager.init(server);
            ActionQueue.init(server);
            ScriptHostService.init(server);
            DeliveryCardManager.init(server);
            EffectManager.init(server);
            SanctumManager.onServerStarted(server);
            PortalManager.onServerStarted(server);
            StagingManager.init(server);
            AiItemsConfig.Loaded cfg = AiItemsConfig.loadOrCreate();
            AIChatServer.init(server, cfg.bridgeUrl());
            HttpApiServer.start(server);
            LOGGER.info("[ai_items] server started: content revision={} defs={} effects={} bridge={}",
                    ContentStore.revision(), ContentStore.definitions().size(), ContentStore.effects().size(), cfg.bridgeUrl());
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            ActionQueue.tick(server);
            EffectManager.tick(server);
            PortalManager.onServerTick(server);
            SanctumManager.onServerTick(server);
            StagingManager.tick(server);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ContentSync.pushOnJoin(handler.getPlayer());
            EffectManager.sendActiveTo(server, handler.getPlayer());
            SanctumManager.onPlayerJoin(server, handler.getPlayer());
            LOGGER.info("[ai_items] player {} joined; content sync rev={}", handler.getPlayer().getName().getString(), ContentStore.revision());
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> ContentSync.onDisconnect(handler.getPlayer()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            ActionQueue.cancel(null, "SERVER_STOP");
            EffectManager.stopAll();
            CapabilityManager.save();
            SanctumManager.onServerStopping(server);
            StagingManager.save();
            HttpApiServer.stop();
        });
    }
}
