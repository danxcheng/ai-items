package com.danxcheng.aiitems.client;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.network.Payloads;
import com.danxcheng.aiitems.registry.ModBlocks;
import com.danxcheng.aiitems.registry.ModEntities;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.DeltaTracker;
import net.minecraft.resources.Identifier;

public class AiItemsClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        AiItems.LOGGER.info("[ai_items/client] initializing AI Content Runtime client");
        ClientContent.registerReceivers();
        ClientEffects.registerReceivers();
        ClientPlayNetworking.registerGlobalReceiver(Payloads.AIChatResponseS2C.TYPE, (payload, ctx) ->
                ctx.client().execute(() -> AIChatState.onResponse(payload)));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.DeliveryCardS2C.TYPE, (payload, ctx) ->
                ctx.client().execute(() -> AIChatState.onCard(payload)));
        EntityRendererRegistry.register(ModEntities.GENERIC_ENTITY, GenericEntityRenderer::new);
        BlockEntityRendererRegistry.register(ModBlocks.GENERIC_BLOCK_ENTITY, GenericBlockRenderer::new);
        EffectRenderer.register();
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("ai_items", "post_overlay"), AiItemsClient::renderPostOverlay);
        ClientContent.loadLocal();
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ClientContent.tickPackApply();
        });
    }

    // ---- 开发/VM 探针辅助入口（生产环境无害） ----
    public static void probeOpenAiChat() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) mc.gui.setScreen(new AIChatScreen());
    }

    public static void probeCloseScreen() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) mc.gui.setScreen(null);
    }

    public static void probeKeyTap(int key, int modifiers) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        long handle = mc.getWindow().handle();
        mc.keyboardHandler.keyPress(handle, 1, new net.minecraft.client.input.KeyEvent(key, 0, modifiers));
        mc.keyboardHandler.keyPress(handle, 0, new net.minecraft.client.input.KeyEvent(key, 0, modifiers));
    }

    public static void probeKeyAction(int key, int modifiers, int action) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        mc.keyboardHandler.keyPress(mc.getWindow().handle(), action, new net.minecraft.client.input.KeyEvent(key, 0, modifiers));
    }

    public static String probeScreenName() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gui.screen() == null) return "none";
        return mc.gui.screen().getClass().getName();
    }

    private static void renderPostOverlay(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || ClientEffects.isEmpty()) return;
        ClientEffects.PostState ps = ClientEffects.postState(mc);
        int w = g.guiWidth(), h = g.guiHeight();
        if (ps.tintAlpha > 0.001 && ps.tintColor != 0) {
            int c = ps.tintColor;
            int a = (int) Math.round(ps.tintAlpha * 255) & 0xFF;
            int argb = (a << 24) | (c & 0xFFFFFF);
            g.fill(0, 0, w, h, argb);
        }
        if (ps.vignetteStrength > 0.001) {
            int c = ps.vignetteColor;
            int baseA = (int) Math.min(255, ps.vignetteStrength * 200);
            int argb = (baseA << 24) | (c & 0xFFFFFF);
            int edge = Math.max(24, Math.min(w, h) / 9);
            g.fillGradient(0, 0, w, edge, argb, argb & 0x00FFFFFF);
            g.fillGradient(0, h - edge, w, h, argb & 0x00FFFFFF, argb);
            g.fillGradient(0, edge, edge, h - edge, argb, argb & 0x00FFFFFF);
            g.fillGradient(w - edge, edge, w, h - edge, argb & 0x00FFFFFF, argb);
        }
    }
}
