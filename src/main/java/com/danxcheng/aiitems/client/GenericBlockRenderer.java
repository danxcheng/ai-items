package com.danxcheng.aiitems.client;

import com.danxcheng.aiitems.block.GenericBlockEntity;
import com.danxcheng.aiitems.content.ContentDefinition;
import com.danxcheng.aiitems.content.JsonUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import com.google.gson.JsonObject;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** GenericBlockEntity 通用渲染：按 content_id 的贴图渲染一个方块。 */
public class GenericBlockRenderer implements BlockEntityRenderer<GenericBlockEntity, GenericBlockRenderer.State> {
    public static class State extends BlockEntityRenderState {
        public String contentId = "";
    }

    public GenericBlockRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(GenericBlockEntity be, State state, float partialTick, Vec3 cameraPos,
                                   ModelFeatureRenderer.CrumblingOverlay breakProgress) {
        BlockEntityRenderState.extractBase(be, state, breakProgress);
        state.contentId = be.getContentId();
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState cameraState) {
        Identifier cid = Identifier.tryParse(state.contentId);
        ContentDefinition def = cid == null ? null : ClientContent.definition(cid);
        if (def == null) return;
        JsonObject vis = def.vis();
        String texIdStr = JsonUtil.assetIdToTexture(JsonUtil.str(vis, "texture", ""));
        Identifier texId = texIdStr == null ? null : Identifier.tryParse(texIdStr);
        if (texId == null) return;
        RenderType rt = RenderTypes.entityTranslucent(texId);
        final float e = 0.005f;
        float x0 = 0.0f + e, y0 = 0.0f + e, z0 = 0.0f + e, x1 = 1.0f - e, y1 = 1.0f - e, z1 = 1.0f - e;
        collector.submitCustomGeometry(poseStack, rt, (pose, vc) -> {
            face(vc, pose, new float[][]{{x0,y0,z1},{x1,y0,z1},{x1,y1,z1},{x0,y1,z1}}, 0,0,1);
            face(vc, pose, new float[][]{{x1,y0,z0},{x0,y0,z0},{x0,y1,z0},{x1,y1,z0}}, 0,0,-1);
            face(vc, pose, new float[][]{{x1,y0,z1},{x1,y0,z0},{x1,y1,z0},{x1,y1,z1}}, 1,0,0);
            face(vc, pose, new float[][]{{x0,y0,z0},{x0,y0,z1},{x0,y1,z1},{x0,y1,z0}}, -1,0,0);
            face(vc, pose, new float[][]{{x0,y1,z1},{x1,y1,z1},{x1,y1,z0},{x0,y1,z0}}, 0,1,0);
            face(vc, pose, new float[][]{{x0,y0,z0},{x1,y0,z0},{x1,y0,z1},{x0,y0,z1}}, 0,-1,0);
        });
    }

    private static void face(com.mojang.blaze3d.vertex.VertexConsumer vc, PoseStack.Pose pose,
                             float[][] v, float nx, float ny, float nz) {
        float[][] uv = {{0,1},{1,1},{1,0},{0,0}};
        for (int i = 0; i < 4; i++) {
            vc.addVertex(pose, v[i][0], v[i][1], v[i][2]).setColor(255,255,255,255)
                    .setUv(uv[i][0], uv[i][1]).setOverlay(0).setLight(0xF000F0).setNormal(pose, nx, ny, nz);
        }
    }
}
