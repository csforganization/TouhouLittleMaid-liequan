package com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity;

import com.github.tartaricacid.touhoulittlemaid.api.client.render.MaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityStatue;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity.state.StatueRenderState;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import com.github.tartaricacid.touhoulittlemaid.util.EntityCacheUtil;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.LegacyPreview;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ExecutionException;

import static com.github.tartaricacid.touhoulittlemaid.util.EntityCacheUtil.clearMaidDataResidue;
import static net.minecraft.util.ProblemReporter.DISCARDING;

public class StatueRenderer implements BlockEntityRenderer<BlockEntityStatue, StatueRenderState> {
    private final EntityRenderDispatcher dispatcher;

    public StatueRenderer(BlockEntityRendererProvider.Context context) {
        this.dispatcher = context.entityRenderer();
    }

    @Override
    public StatueRenderState createRenderState() {
        return new StatueRenderState();
    }

    @Override
    public void extractRenderState(BlockEntityStatue te, StatueRenderState state, float partialTick, Vec3 cameraPos,
                                   ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(te, state, partialTick, cameraPos, breakProgress);
        state.isCoreBlock = te.isCoreBlock();
        state.facing = te.getBlockState().getValue(HorizontalDirectionalBlock.FACING);
        state.size = te.getSize().getScale();
        state.statueSize = te.getSize();
        state.extraMaidData = te.getExtraMaidData();
        state.entityRenderState = null;

        // 提取实体渲染状态
        if (state.extraMaidData == null) {
            return;
        }
        Level world = te.getLevel();
        if (world == null) {
            return;
        }
        LegacyPreview.type(state.extraMaidData, world).ifPresent(type -> {
            try {
                extractEntityRenderState(te, state, state.extraMaidData, world, type, partialTick);
            } catch (ExecutionException | RuntimeException | LinkageError | StackOverflowError failure) {
                state.entityRenderState = null;
                LegacyPreview.failed(state.extraMaidData, type, te.getBlockPos(), failure);
            }
        });
    }

    @SuppressWarnings("unchecked,rawtypes")
    private void extractEntityRenderState(BlockEntityStatue te, StatueRenderState state, CompoundTag data,
                                          Level level, EntityType type, float partialTick) throws ExecutionException {
        Entity entity;
        if (type.equals(InitEntities.MAID)) {
            long key = te.getBlockPos().asLong();
            entity = EntityCacheUtil.getMaidInStatue(key, level);
        } else {
            entity = EntityCacheUtil.getEntity(type, (l, _) ->
                    new EntityMaid(l), level, EntitySpawnReason.COMMAND);
        }

        RegistryAccess access = entity.registryAccess();
        ValueInput valueInput = TagValueInput.create(DISCARDING, access, data);
        entity.load(valueInput);

        if (entity instanceof EntityMaid maid) {
            clearMaidDataResidue(maid, true);
            maid.renderState = MaidRenderState.STATUE;
            maid.tickCount = 0;
        }

        state.entityRenderState = this.dispatcher.extractEntity(entity, partialTick);
        state.entityRenderState.lightCoords = state.lightCoords;
    }

    @Override
    public void submit(StatueRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (!state.isCoreBlock) {
            return;
        }

        // 渲染底座模型
        poseStack.pushPose();
        try {
            translateBase(state, poseStack);
            StatueBaseRenderer.submit(poseStack, collector, state.size, state.lightCoords, OverlayTexture.NO_OVERLAY, 0, state.breakProgress);
        } finally {
            poseStack.popPose();
        }

        // 渲染实体预览
        if (state.entityRenderState != null) {
            renderEntityPart(state, poseStack, collector, camera);
        }
    }

    private void renderEntityPart(StatueRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.entityRenderState == null) {
            return;
        }

        float size = state.statueSize.getScale();
        float offset = 0;
        if (state.statueSize == BlockEntityStatue.Size.MIDDLE) {
            offset = 1.0f / 4.0f;
        } else if (state.statueSize == BlockEntityStatue.Size.BIG) {
            offset = 1.0f / 3.0f;
        }

        poseStack.pushPose();
        poseStack.scale(size, size, size);
        poseStack.translate(0.5 / size, 0.21328125, 0.5 / size);
        switch (state.facing) {
            case EAST:
                poseStack.mulPose(Axis.YP.rotationDegrees(90));
                break;
            case WEST:
                poseStack.mulPose(Axis.YP.rotationDegrees(270));
                break;
            case SOUTH:
                break;
            case NORTH:
            default:
                poseStack.mulPose(Axis.YP.rotationDegrees(180));
                break;
        }
        this.dispatcher.submit(state.entityRenderState, camera, offset, 0, -offset, poseStack, collector);
        poseStack.popPose();
    }

    private void translateBase(StatueRenderState state, PoseStack poseStack) {
        float size = state.size;
        float offset = 0;
        if (state.statueSize == BlockEntityStatue.Size.MIDDLE) {
            offset = 1.0f / 4.0f;
        } else if (state.statueSize == BlockEntityStatue.Size.BIG) {
            offset = 1.0f / 3.0f;
        }

        switch (state.facing) {
            case EAST:
                poseStack.translate(-offset * size, 0, -offset * size);
                break;
            case NORTH:
                poseStack.translate(-offset * size, 0, offset * size);
                break;
            case WEST:
                poseStack.translate(offset * size, 0, offset * size);
                break;
            case SOUTH:
                poseStack.translate(offset * size, 0, -offset * size);
                break;
            default:
                poseStack.translate(0, 0, 0);
        }
    }

    @Override
    public boolean shouldRenderOffScreen() {
        return true;
    }

    // TODO
//    @Override
//    public AABB getRenderBoundingBox(BlockEntityStatue blockEntity) {
//        BlockPos pos = blockEntity.getBlockPos();
//        float scale = blockEntity.getSize().getScale();
//        int size = Math.round(2 * scale);
//        int height = Math.round(3 * scale);
//        return RenderHelper.getAABB(
//                pos.offset(-size, -1, -size),
//                pos.offset(size, height, size)
//        );
//    }
}
