package com.danxcheng.aiitems.client;

import com.danxcheng.aiitems.content.ContentDefinition;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.entity.GenericEntity;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;

/** GenericEntity 通用 Renderer：一个 EntityType 根据 content_id 渲染不同 Cuboid SceneGraph。 */
public class GenericEntityRenderer extends EntityRenderer<GenericEntity, GenericEntityRenderer.State> {
    public static class State extends EntityRenderState {
        public String contentId = "";
        public float age;
        public float yRot;
    }

    public GenericEntityRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(GenericEntity entity, State state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        state.contentId = entity.getContentId();
        state.age = entity.ageTicks + entity.tickCount + partialTick;
        state.yRot = entity.getYRot();
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState cameraState) {
        Identifier cid = Identifier.tryParse(state.contentId);
        ContentDefinition def = cid == null ? null : ClientContent.definition(cid);
        if (def == null) return;
        JsonObject vis = def.vis();
        String texAsset = JsonUtil.str(vis, "texture", "");
        String texIdStr = JsonUtil.assetIdToTexture(texAsset);
        Identifier texId = texIdStr == null ? Identifier.fromNamespaceAndPath("minecraft", "textures/block/stone.png") : Identifier.tryParse(texIdStr);
        if (texId == null) return;
        RenderType rt = RenderTypes.entityTranslucent(texId);
        JsonArray parts = JsonUtil.arr(vis, "parts");
        if (parts == null) return;
        float yawRad = (float) Math.toRadians(-state.yRot);
        for (JsonElement pel : parts) {
            if (!pel.isJsonObject()) continue;
            JsonObject part = pel.getAsJsonObject();
            double[] pivot = vec3(JsonUtil.arr(part, "pivot"));
            double[] speed = vec3(JsonUtil.arr(part, "rotation_speed"));
            poseStack.pushPose();
            poseStack.translate(pivot[0] / 16.0, pivot[1] / 16.0, pivot[2] / 16.0);
            if (speed != null) {
                if (speed[0] != 0) poseStack.rotate(com.mojang.math.Axis.XP.rotationDegrees((float) (speed[0] * state.age)));
                if (speed[1] != 0) poseStack.rotate(com.mojang.math.Axis.YP.rotationDegrees((float) (speed[1] * state.age)));
                if (speed[2] != 0) poseStack.rotate(com.mojang.math.Axis.ZP.rotationDegrees((float) (speed[2] * state.age)));
            }
            poseStack.translate(-pivot[0] / 16.0, -pivot[1] / 16.0, -pivot[2] / 16.0);
            JsonArray cuboids = JsonUtil.arr(part, "cuboids");
            if (cuboids != null) {
                for (JsonElement cel : cuboids) {
                    if (!cel.isJsonObject()) continue;
                    JsonObject cub = cel.getAsJsonObject();
                    double[] from = vec3(JsonUtil.arr(cub, "from"));
                    double[] to = vec3(JsonUtil.arr(cub, "to"));
                    if (from == null || to == null) continue;
                    float x0 = (float) (from[0] / 16.0), y0 = (float) (from[1] / 16.0), z0 = (float) (from[2] / 16.0);
                    float x1 = (float) (to[0] / 16.0), y1 = (float) (to[1] / 16.0), z1 = (float) (to[2] / 16.0);
                    collector.submitCustomGeometry(poseStack, rt, (pose, vc) -> {
                        vc.addVertex(pose, x0, y0, z1).setColor(255,255,255,255).setUv(0,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,0,1);
                        vc.addVertex(pose, x1, y0, z1).setColor(255,255,255,255).setUv(1,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,0,1);
                        vc.addVertex(pose, x1, y1, z1).setColor(255,255,255,255).setUv(1,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,0,1);
                        vc.addVertex(pose, x0, y1, z1).setColor(255,255,255,255).setUv(0,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,0,1);
                        vc.addVertex(pose, x1, y0, z0).setColor(255,255,255,255).setUv(0,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,0,-1);
                        vc.addVertex(pose, x0, y0, z0).setColor(255,255,255,255).setUv(1,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,0,-1);
                        vc.addVertex(pose, x0, y1, z0).setColor(255,255,255,255).setUv(1,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,0,-1);
                        vc.addVertex(pose, x1, y1, z0).setColor(255,255,255,255).setUv(0,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,0,-1);
                        vc.addVertex(pose, x1, y0, z1).setColor(255,255,255,255).setUv(0,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, 1,0,0);
                        vc.addVertex(pose, x1, y0, z0).setColor(255,255,255,255).setUv(1,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, 1,0,0);
                        vc.addVertex(pose, x1, y1, z0).setColor(255,255,255,255).setUv(1,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, 1,0,0);
                        vc.addVertex(pose, x1, y1, z1).setColor(255,255,255,255).setUv(0,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, 1,0,0);
                        vc.addVertex(pose, x0, y0, z0).setColor(255,255,255,255).setUv(0,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, -1,0,0);
                        vc.addVertex(pose, x0, y0, z1).setColor(255,255,255,255).setUv(1,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, -1,0,0);
                        vc.addVertex(pose, x0, y1, z1).setColor(255,255,255,255).setUv(1,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, -1,0,0);
                        vc.addVertex(pose, x0, y1, z0).setColor(255,255,255,255).setUv(0,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, -1,0,0);
                        vc.addVertex(pose, x0, y1, z1).setColor(255,255,255,255).setUv(0,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,1,0);
                        vc.addVertex(pose, x1, y1, z1).setColor(255,255,255,255).setUv(1,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,1,0);
                        vc.addVertex(pose, x1, y1, z0).setColor(255,255,255,255).setUv(1,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,1,0);
                        vc.addVertex(pose, x0, y1, z0).setColor(255,255,255,255).setUv(0,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,1,0);
                        vc.addVertex(pose, x0, y0, z0).setColor(255,255,255,255).setUv(0,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,-1,0);
                        vc.addVertex(pose, x1, y0, z0).setColor(255,255,255,255).setUv(1,1).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,-1,0);
                        vc.addVertex(pose, x1, y0, z1).setColor(255,255,255,255).setUv(1,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,-1,0);
                        vc.addVertex(pose, x0, y0, z1).setColor(255,255,255,255).setUv(0,0).setOverlay(0).setLight(0xF000F0).setNormal(pose, 0,-1,0);
                    });
                }
            }
            poseStack.popPose();
        }
    }

    private static double[] vec3(JsonArray a) {
        if (a == null || a.size() < 3) return null;
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            try { out[i] = a.get(i).getAsDouble(); } catch (Exception e) { return null; }
        }
        return out;
    }
}
