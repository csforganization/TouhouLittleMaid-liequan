package com.github.tartaricacid.touhoulittlemaid.client.renderer.entity;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.VanillaConfig;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ExperienceOrbRenderer;
import net.minecraft.client.renderer.entity.state.ExperienceOrbRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;

public final class PointItemRenderer extends ExperienceOrbRenderer {
    private static final RenderType POINT = RenderTypes.entityCutout(IdentifierUtil.modLoc("textures/entity/point_item.png"));

    public PointItemRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public void submit(ExperienceOrbRenderState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (!VanillaConfig.REPLACE_XP_TEXTURE.get()) {
            super.submit(state, pose, collector, camera);
            return;
        }
        float u = state.icon % 4 * 0.25F;
        float v = state.icon / 4 * 0.25F;
        int light = state.lightCoords;
        pose.pushPose();
        pose.translate(0, 0.1F, 0);
        pose.mulPose(camera.orientation);
        pose.scale(0.3F, 0.3F, 0.3F);
        collector.submitCustomGeometry(pose, POINT, (matrix, buffer) -> {
            vertex(buffer, matrix, -0.5F, -0.25F, u, v + 0.25F, light);
            vertex(buffer, matrix, 0.5F, -0.25F, u + 0.25F, v + 0.25F, light);
            vertex(buffer, matrix, 0.5F, 0.75F, u + 0.25F, v, light);
            vertex(buffer, matrix, -0.5F, 0.75F, u, v, light);
        });
        pose.popPose();
        submitNameDisplay(state, pose, collector, camera);
    }

    private static void vertex(VertexConsumer buffer, PoseStack.Pose pose, float x, float y, float u, float v, int light) {
        buffer.addVertex(pose, x, y, 0).setColor(255, 255, 255, 128).setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0, 1, 0);
    }
}
