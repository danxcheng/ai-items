package com.danxcheng.aiitems.mixin;

import com.danxcheng.aiitems.client.ClientEffects;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 相机正常更新完成后覆盖演出相机（不改玩家实体位置；停止后自动恢复原版相机）。 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void aiitems$applyCameraOverride(CameraRenderState state, DeltaTracker delta, CallbackInfo ci) {
        ClientEffects.applyCamera(state);
    }
}
