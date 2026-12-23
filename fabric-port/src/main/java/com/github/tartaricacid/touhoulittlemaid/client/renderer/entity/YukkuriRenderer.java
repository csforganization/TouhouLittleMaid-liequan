package com.github.tartaricacid.touhoulittlemaid.client.renderer.entity;

import com.github.tartaricacid.touhoulittlemaid.client.model.bedrock.SimpleBedrockEntityModel;
import com.github.tartaricacid.touhoulittlemaid.client.resource.bedrock.InternalBedrockModelRegistry;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.VanillaConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.AbstractCubeMobRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.SlimeRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.monster.cubemob.AbstractCubeMob;
import net.minecraft.world.entity.monster.cubemob.MagmaCube;

public final class YukkuriRenderer<T extends AbstractCubeMob> extends AbstractCubeMobRenderer<T, SlimeRenderState, SimpleBedrockEntityModel<SlimeRenderState>> {
    private final AbstractCubeMobRenderer<T, SlimeRenderState, ?> vanilla;
    private final Identifier texture;

    public YukkuriRenderer(EntityRendererProvider.Context context, Identifier modelId, AbstractCubeMobRenderer<T, SlimeRenderState, ?> vanilla) {
        super(context, InternalBedrockModelRegistry.getEntityModel(modelId));
        this.vanilla = vanilla;
        this.texture = modelId.withPath("textures/" + modelId.getPath() + ".png");
    }

    @Override
    public SlimeRenderState createRenderState() {
        return new SlimeRenderState();
    }

    @Override
    protected int getBlockLightLevel(T entity, BlockPos pos) {
        return entity instanceof MagmaCube ? 15 : super.getBlockLightLevel(entity, pos);
    }

    @Override
    protected void scale(SlimeRenderState state, PoseStack pose) {
        downscaleSlightly(pose);
        super.scale(state, pose);
    }

    @Override
    public Identifier getTextureLocation(SlimeRenderState state) {
        return texture;
    }

    @Override
    public void submit(SlimeRenderState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (VanillaConfig.REPLACE_SLIME_MODEL.get()) {
            super.submit(state, pose, collector, camera);
        } else {
            vanilla.submit(state, pose, collector, camera);
        }
    }
}
