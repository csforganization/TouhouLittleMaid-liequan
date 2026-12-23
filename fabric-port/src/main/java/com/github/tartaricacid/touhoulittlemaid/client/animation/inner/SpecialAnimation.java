package com.github.tartaricacid.touhoulittlemaid.client.animation.inner;

import com.github.tartaricacid.simplebedrockmodel.client.bedrock.model.BedrockPart;
import com.github.tartaricacid.touhoulittlemaid.api.animation.IAnimation;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;

import static com.github.tartaricacid.touhoulittlemaid.client.animation.inner.InnerAnimation.INNER_ANIMATION;

public final class SpecialAnimation {
    public static void init() {
        INNER_ANIMATION.put(Identifier.parse("touhou_little_maid:animation/special/hecatia_dimension.js"), getSpecialHecatia());
        INNER_ANIMATION.put(Identifier.parse("touhou_little_maid:animation/special/wakasagihime_sit.js"), getSpecialWakasagihime());
        INNER_ANIMATION.put(Identifier.parse("authors_and_credits:animation/arm.js"), getPajinyiArms());
        INNER_ANIMATION.put(Identifier.parse("authors_and_credits:animation/float.js"), getPajinyiFloat());
    }

    private static IAnimation<EntityMaidRenderState> getPajinyiArms() {
        return (state, models) -> {
            BedrockPart left = models.get("armLeft");
            BedrockPart right = models.get("armRight");
            float sway = (float) (Math.cos(state.ageInTicks * 0.05) * 0.05 - 0.4);
            if (left != null) {
                left.xRot = left.getInitRotX();
                left.yRot = 0;
                left.zRot = sway;
            }
            if (right != null) {
                right.xRot = right.getInitRotX();
                right.yRot = 0;
                right.zRot = -sway;
            }
            // 原脚本以副手而非实体惯用手的左右来判断左臂。
            BedrockPart swinging = state.attackArm != state.mainArm ? left : right;
            if (state.attackTime > 0 && swinging != null) {
                MaidBaseAnimation.applyAttack(swinging, state.attackTime);
            }
        };
    }

    private static IAnimation<EntityMaidRenderState> getPajinyiFloat() {
        return (state, models) -> {
            BedrockPart leg = models.get("floatLeg");
            BedrockPart left = models.get("left");
            BedrockPart right = models.get("right");
            double stride = Math.atan(state.walkAnimationSpeed);
            if (leg != null) {
                leg.xRot = (float) (leg.getInitRotX() + stride * 1.25);
            }
            if (left != null) {
                left.xRot = left.getInitRotX() + (state.sitting ? 0.3f : 0);
                left.zRot = (float) (left.getInitRotZ() + (state.sitting ? 0.25 : stride * 0.75));
            }
            if (right != null) {
                right.zRot = (float) (right.getInitRotZ() - (state.sitting ? 0.5 : stride * 0.75));
            }
            if (state.sitting) {
                BedrockPart armLeft = models.get("armLeft");
                BedrockPart armRight = models.get("armRight");
                if (armLeft != null) {
                    armLeft.xRot = armLeft.getInitRotX() - 1;
                    armLeft.yRot = armLeft.getInitRotY() + 0.75f;
                }
                if (armRight != null) {
                    armRight.xRot = armRight.getInitRotX() - 0.5f;
                    armRight.yRot = armRight.getInitRotY() - 0.25f;
                    armRight.zRot = armRight.getInitRotZ() + 0.25f;
                }
            }
            // 根骨同时驱动模型、手持物和背包层；每帧由 resetPose 重置。
            BedrockPart root = IAnimation.root(models);
            if (root != null) {
                root.offsetY += state.sleeping ? 0.5f : (float) (0.1 * Math.sin(state.ageInTicks * 0.075) - 0.1);
            }
        };
    }

    public static IAnimation<EntityMaidRenderState> getSpecialHecatia() {
        return (state, models) -> {
            var dim = state.dimension;
            if (dim == null) {
                return;
            }

            BedrockPart earthHair = models.get("earthHair");
            BedrockPart logoEarth = models.get("logoEarth");
            BedrockPart earthTop = models.get("earthTop");
            BedrockPart earthSideLeft = models.get("earthSideLeft");
            BedrockPart earthSideRight = models.get("earthSideRight");

            BedrockPart moonHair = models.get("moonHair");
            BedrockPart logoMoon = models.get("logoMoon");
            BedrockPart moonTop = models.get("moonTop");
            BedrockPart moonSideLeft = models.get("moonSideLeft");
            BedrockPart moonSideRight = models.get("moonSideRight");

            BedrockPart otherHair = models.get("otherHair");
            BedrockPart logoOther = models.get("logoOther");
            BedrockPart otherTop = models.get("otherTop");
            BedrockPart otherSideLeft = models.get("otherSideLeft");
            BedrockPart otherSideRight = models.get("otherSideRight");

            if (dim.equals(Level.OVERWORLD)) {
                setVisible(earthHair, true);
                setVisible(logoEarth, true);
                setVisible(earthTop, true);
                setVisible(earthSideLeft, false);
                setVisible(earthSideRight, false);

                setVisible(moonHair, false);
                setVisible(logoMoon, false);
                setVisible(moonTop, false);
                setVisible(moonSideLeft, false);
                setVisible(moonSideRight, true);

                setVisible(otherHair, false);
                setVisible(logoOther, false);
                setVisible(otherTop, false);
                setVisible(otherSideLeft, true);
                setVisible(otherSideRight, false);
            } else if (dim.equals(Level.NETHER)) {
                setVisible(earthHair, false);
                setVisible(logoEarth, false);
                setVisible(earthTop, false);
                setVisible(earthSideLeft, true);
                setVisible(earthSideRight, false);

                setVisible(moonHair, true);
                setVisible(logoMoon, true);
                setVisible(moonTop, true);
                setVisible(moonSideLeft, false);
                setVisible(moonSideRight, false);

                setVisible(otherHair, false);
                setVisible(logoOther, false);
                setVisible(otherTop, false);
                setVisible(otherSideLeft, false);
                setVisible(otherSideRight, true);
            } else {
                setVisible(earthHair, false);
                setVisible(logoEarth, false);
                setVisible(earthTop, false);
                setVisible(earthSideLeft, true);
                setVisible(earthSideRight, false);

                setVisible(moonHair, false);
                setVisible(logoMoon, false);
                setVisible(moonTop, false);
                setVisible(moonSideLeft, false);
                setVisible(moonSideRight, true);

                setVisible(otherHair, true);
                setVisible(logoOther, true);
                setVisible(otherTop, true);
                setVisible(otherSideLeft, false);
                setVisible(otherSideRight, false);
            }

            if (!state.headEquipment.isEmpty()) {
                setVisible(earthTop, false);
                setVisible(moonTop, false);
                setVisible(otherTop, false);
            }
        };
    }

    public static IAnimation<EntityMaidRenderState> getSpecialWakasagihime() {
        return (state, models) -> {
            if (!state.sitting) {
                return;
            }

            BedrockPart armLeft = models.get("armLeft");
            if (armLeft != null) {
                armLeft.xRot = -0.798f;
                armLeft.zRot = 0.274f;
            }

            BedrockPart armRight = models.get("armRight");
            if (armRight != null) {
                armRight.xRot = -0.798f;
                armRight.zRot = -0.274f;
            }
        };
    }

    private static void setVisible(BedrockPart part, boolean visible) {
        if (part != null) {
            part.visible = visible;
        }
    }
}
