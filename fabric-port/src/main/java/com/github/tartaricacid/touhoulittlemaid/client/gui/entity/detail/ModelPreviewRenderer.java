package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.detail;

import com.github.tartaricacid.touhoulittlemaid.client.model.DebugFloorModel;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;

/** 共用一个深度缓冲，避免坐骑、乘客和参照地板按贴图顺序互相覆盖。 */
public final class ModelPreviewRenderer extends PictureInPictureRenderer<ModelPreviewRenderer.State> {
    private static final Identifier FLOOR_TEXTURE = IdentifierUtil.modLoc("textures/entity/debug_floor.png");
    private final EntityRenderDispatcher dispatcher;

    public ModelPreviewRenderer(EntityRenderDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    record Companion(EntityRenderState entity, float offsetFromFloor) {}

    record State(ScreenRectangle bounds, float scale, float panX, float panY, float yaw, float pitch,
                 EntityRenderState entity, @Nullable Companion companion, @Nullable DebugFloorModel floor)
            implements PictureInPictureRenderState {
        @Override public int x0() { return bounds.left(); }
        @Override public int y0() { return bounds.top(); }
        @Override public int x1() { return bounds.right(); }
        @Override public int y1() { return bounds.bottom(); }
        @Override public ScreenRectangle scissorArea() { return bounds; }
    }

    static EntityRenderState extract(LivingEntity entity) {
        var renderer = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(entity);
        EntityRenderState state = renderer.createRenderState(entity, 1.0F);
        state.shadowPieces.clear();
        state.outlineColor = 0;
        state.lightCoords = LightCoordsUtil.FULL_BRIGHT;
        if (state instanceof LivingEntityRenderState living) {
            // 拖拽旋转的是整幅场景，不再给预览实体叠加一次转头/转身。
            living.bodyRot = living.yRot = living.xRot = 0;
        }
        return state;
    }

    @Override
    public Class<State> getRenderStateClass() {
        return State.class;
    }

    @Override
    protected float getTranslateY(int height, int guiScale) {
        return height / 2.0F;
    }

    @Override
    protected void renderToTexture(State state, PoseStack pose, SubmitNodeCollector collector) {
        Minecraft.getInstance().gameRenderer.lighting().setupFor(Lighting.Entry.ENTITY_IN_UI);
        // 画中画已按 GUI 比例和模型倍率缩放；拖动量和初始偏移仍是 GUI 像素。
        pose.translate(state.panX / state.scale, state.panY / state.scale, 0);
        var tilt = Axis.XP.rotationDegrees(-state.pitch);
        pose.mulPose(Axis.ZP.rotationDegrees(-180).mul(Axis.YP.rotationDegrees(state.yaw).mul(tilt)));
        var camera = new CameraRenderState();
        camera.orientation = tilt.rotateY((float) Math.PI);
        dispatcher.submit(state.entity, camera, 0, 0, 0, pose, collector);

        pose.translate(0, 0.5F, 0);
        if (state.floor != null) {
            collector.submitModel(state.floor, Unit.INSTANCE, pose, state.floor.renderType(FLOOR_TEXTURE),
                    LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0, null);
        }
        if (state.companion != null) {
            dispatcher.submit(state.companion.entity, camera, 0, state.companion.offsetFromFloor, 0, pose, collector);
        }
    }

    @Override
    protected String getTextureLabel() {
        return "touhou_little_maid:model_preview";
    }
}
