package com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.layer;

import com.github.tartaricacid.simplebedrockmodel.client.bedrock.model.BedrockPart;
import com.github.tartaricacid.touhoulittlemaid.client.model.bedrock.EntityMaidModel;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.EntityMaidRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** 共享模型此时已应用当前女仆的动作，原版会在所有层结束后提交拴绳。 */
public final class LayerMaidLeash extends RenderLayer<EntityMaidRenderState, EntityMaidModel> {
    public LayerMaidLeash(EntityMaidRenderer renderer) {
        super(renderer);
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, int light, EntityMaidRenderState state, float yRot, float xRot) {
        if (state.leashStates == null || state.leashStates.size() != 1 || state.modelInfo == null) {
            return;
        }
        EntityMaidModel model = getParentModel();
        float scale = state.modelInfo.getRenderEntityScale();
        Vec3 local;
        if (model.hasRightArm() || model.hasLeftArm()) {
            HumanoidArm side = model.hasRightArm() ? HumanoidArm.RIGHT : HumanoidArm.LEFT;
            Vector3f arm = rotatedPivot(side == HumanoidArm.RIGHT ? model.getRightArm() : model.getLeftArm());
            BedrockPart hand = model.getArmPositioningModel(side);
            if (hand != null) {
                arm.add(rotatedPivot(hand));
            } else {
                arm.y += 0.5f;
            }
            local = new Vec3(arm.x * scale, (1.5 - arm.y) * scale, arm.z * scale);
        } else if (model.hasHead()) {
            BedrockPart head = model.getHead();
            local = new Vec3(head.x * scale, (1.5 - head.y / 16) * scale, head.z * scale);
        } else {
            return;
        }

        var leash = state.leashStates.getFirst();
        leash.offset = local.yRot((float) Math.toRadians(-state.bodyRot));
        leash.start = leash.offset.add(state.x, state.y, state.z);
    }

    // 沿用旧模型的约定：分别旋转手臂和定位骨的平移向量，再相加。
    private static Vector3f rotatedPivot(BedrockPart part) {
        Vector3f pivot = new Vector3f(part.x / 16 + part.offsetX, part.y / 16 + part.offsetY, part.z / 16 + part.offsetZ);
        return new Quaternionf().rotationZYX(part.zRot, part.yRot, part.xRot).transform(pivot);
    }
}
