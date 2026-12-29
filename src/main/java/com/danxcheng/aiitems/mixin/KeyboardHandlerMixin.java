package com.danxcheng.aiitems.mixin;

import com.danxcheng.aiitems.client.AIChatScreen;
import net.minecraft.client.KeyboardHandler;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 全局输入最小入口：仅拦截 Shift+T（无 Screen 时）打开 AIChatScreen；T 原版行为完全保留。 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {
    @Shadow @Final private Minecraft minecraft;

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void aiitems$onKeyPress(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (action != 1 && action != 2) return;
        if (event == null || event.key() != InputConstants.KEY_T) return;
        if (!event.hasShiftDown()) return;
        if (minecraft == null || minecraft.gui.screen() != null) return;
        if (minecraft.player == null) return;
        minecraft.gui.setScreen(new AIChatScreen());
        ci.cancel();
    }
}
