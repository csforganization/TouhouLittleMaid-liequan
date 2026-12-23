package com.github.tartaricacid.touhoulittlemaid.client.renderer.backpack;

import com.github.tartaricacid.touhoulittlemaid.api.backpack.MaidBackpackRenderData;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.resource.bedrock.InternalBedrockModelRegistry;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.model.EntityModel;
import net.minecraft.resources.Identifier;

public final class UtilityBackpackRenderData extends MaidBackpackRenderData {
    private final Identifier model;
    private final Identifier texture;
    private final boolean tank;

    public UtilityBackpackRenderData(Identifier id) {
        this.model = id.withPrefix("bedrock/entity/backpack/");
        this.texture = model.withPrefix("textures/").withSuffix(".png");
        this.tank = id.getPath().equals("tank_backpack");
    }

    @Override
    public EntityModel<EntityMaidRenderState> getBackpackModel() {
        return InternalBedrockModelRegistry.getEntityModel(model);
    }

    @Override
    public Identifier getBackpackTexture() {
        return texture;
    }

    @Override
    public void offsetBackpackItem(PoseStack poseStack) {
        if (tank) {
            poseStack.mulPose(Axis.XP.rotationDegrees(-7.5F));
        }
        poseStack.translate(0, 0.625, tank ? -0.25 : 0.25);
    }
}
