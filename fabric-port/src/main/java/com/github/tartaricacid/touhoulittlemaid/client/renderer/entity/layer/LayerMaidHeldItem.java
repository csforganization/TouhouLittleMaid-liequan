package com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.layer;

import com.github.tartaricacid.simplebedrockmodel.client.bedrock.model.BedrockPart;
import com.github.tartaricacid.touhoulittlemaid.client.model.bedrock.EntityMaidModel;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.EntityMaidRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Items;

public class LayerMaidHeldItem extends RenderLayer<EntityMaidRenderState, EntityMaidModel> {
    public LayerMaidHeldItem(EntityMaidRenderer maidRenderer) {
        super(maidRenderer);
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector submitNode, int light, EntityMaidRenderState state, float yRot, float xRot) {
        var model = getParentModel();
        if (!state.rightHandItemState.isEmpty() && model.hasRightArm()) {
            this.renderArmWithItem(state, state.rightHandItemState, HumanoidArm.RIGHT, poseStack, submitNode);
        }
        if (!state.leftHandItemState.isEmpty() && model.hasLeftArm()) {
            this.renderArmWithItem(state, state.leftHandItemState, HumanoidArm.LEFT, poseStack, submitNode);
        }
    }

    private void renderArmWithItem(EntityMaidRenderState state, ItemStackRenderState itemRender,
                                   HumanoidArm handSide, PoseStack poseStack, SubmitNodeCollector submitNode) {
        poseStack.pushPose();
        EntityMaidModel parentModel = this.getParentModel();

        // 依据 root 模型的位移对整体进行物品进行偏移、旋转和缩放
        if (parentModel.root() instanceof BedrockPart part) {
            part.translateAndRotate(poseStack);
        }

        parentModel.translateToHand(handSide, poseStack);
        if (parentModel.hasArmPositioningModel(handSide)) {
            parentModel.translateToPositioningHand(handSide, poseStack);
            poseStack.mulPose(Axis.XP.rotationDegrees(-90.0F));
            poseStack.mulPose(Axis.YP.rotationDegrees(180.0F));
            poseStack.translate(0, 0.125, -0.0625);
        } else {
            boolean isLeft = handSide == HumanoidArm.LEFT;
            poseStack.mulPose(Axis.XP.rotationDegrees(-90.0F));
            poseStack.mulPose(Axis.YP.rotationDegrees(180.0F));
            poseStack.translate((isLeft ? -1 : 1) / 16.0, 0.125, -0.525);
        }

        positionWorkItem(state, itemRender, poseStack);
        itemRender.submit(poseStack, submitNode, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
        poseStack.popPose();
    }

    /** 保留原有桶的渲染入口，以便其他模型层调用。 */
    public static void positionBucket(EntityMaidRenderState state, ItemStackRenderState item, PoseStack poses) {
        if (bucket(state)) positionWorkItem(state, item, poses);
    }

    private static boolean bucket(EntityMaidRenderState state) {
        var stack = state.getMainHandItemStack();
        return stack.is(Items.BUCKET) || stack.is(Items.MILK_BUCKET) || stack.getItem() instanceof BucketItem;
    }

    /** 平放的食材和桶从侧面几乎不可见。原生、Gecko 和外部模型共用同一套主手修正。 */
    public static void positionWorkItem(EntityMaidRenderState state, ItemStackRenderState item, PoseStack poses) {
        if (item != state.getMainHandItemState() || state.taskId == null || item.usesBlockLight()) return;
        boolean bucket = bucket(state);
        switch (state.taskId) {
            case "collect_liquid", "milk" -> {
                if (!bucket) return;
            }
            case "cooking", "farm", "feed", "feed_animal", "honey" -> {}
            default -> { return; }
        }
        // 只提起第三人称下仍然平放的薄片。已竖持的刀和锅铲、立体模型沿用各自的物品变换。
        var box = item.getModelBoundingBox();
        if (box.getZsize() > 0.065 || box.getXsize() < 0.08 || box.getYsize() < 0.08) return;
        int side = item == state.rightHandItemState ? 1 : -1;
        poses.translate(side * 0.035, 0.19, 0.035);
        poses.mulPose(Axis.ZP.rotationDegrees(-58 * side));
        poses.mulPose(Axis.XP.rotationDegrees(bucket ? 100 : 78));
        poses.translate(0, -3 / 16.0, -1 / 16.0);
    }
}
