package com.github.tartaricacid.touhoulittlemaid.client.renderer.item;

import com.github.tartaricacid.touhoulittlemaid.api.client.render.MaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity.StatueBaseRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity.state.GarageKitRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import com.github.tartaricacid.touhoulittlemaid.item.ItemGarageKit;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.util.EntityCacheUtil;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.LegacyPreview;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.serialization.MapCodec;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

import static com.github.tartaricacid.touhoulittlemaid.util.EntityCacheUtil.clearMaidDataResidue;

/**
 * GarageKit 物品的特殊模型渲染器，替代旧版 BlockEntityWithoutLevelRenderer
 * <p>
 * 参考 GarageKitRenderer 的实体渲染模式实现。
 * 实体预览通过 EntityRenderDispatcher.submit() 渲染。
 */
public class GarageKitItemRenderer implements SpecialModelRenderer<GarageKitRenderState> {
    public static final Identifier GARAGE_KIT_ITEM_RENDERER = IdentifierUtil.modLoc("garage_kit_item");

    @Override
    public GarageKitRenderState extractArgument(ItemStack stack) {
        GarageKitRenderState state = new GarageKitRenderState();
        CustomData data = ItemGarageKit.getMaidData(stack);
        var original = LegacyRecord.source(data);
        state.entityRenderState = null;

        // 提取实体渲染状态
        if (original.isEmpty()) {
            return state;
        }
        Level world = Minecraft.getInstance().level;
        if (world == null) {
            return state;
        }
        LegacyPreview.type(original, world).ifPresent(type -> {
            try {
                state.extraData = data.copyTag();
                extractEntityRenderState(state, state.extraData, world, type);
            } catch (ExecutionException | RuntimeException | LinkageError | StackOverflowError failure) {
                state.entityRenderState = null;
                LegacyPreview.failed(original, type, null, failure);
            }
        });
        return state;
    }

    @SuppressWarnings("unchecked,rawtypes")
    private void extractEntityRenderState(GarageKitRenderState state, CompoundTag data,
                                          Level world, EntityType<?> type) throws ExecutionException {
        Entity entity;
        if (type.equals(InitEntities.MAID)) {
            entity = EntityCacheUtil.getMaid(world, EntitySpawnReason.LOAD);
        } else {
            entity = EntityCacheUtil.getEntity((EntityType) type, (l, e) ->
                    new EntityMaid(l), world, EntitySpawnReason.LOAD);
        }

        entity.load(TagValueInput.create(ProblemReporter.DISCARDING, entity.registryAccess(), data));
        if (entity instanceof EntityMaid maid) {
            clearMaidDataResidue(maid, true);
            maid.renderState = MaidRenderState.GARAGE_KIT_ITEM;
            maid.tickCount = 0;
        }

        EntityRenderDispatcher dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
        state.entityRenderState = dispatcher.extractEntity(entity, 0);
        state.entityRenderState.lightCoords = LightCoordsUtil.FULL_BRIGHT;
    }

    @Override
    public void submit(
            @Nullable GarageKitRenderState state,
            PoseStack poseStack,
            SubmitNodeCollector collector,
            int lightCoords,
            int overlayCoords,
            boolean hasFoil,
            int outlineColor
    ) {
        StatueBaseRenderer.submit(poseStack, collector, 0.5f, lightCoords, overlayCoords, outlineColor, null);
        if (state != null && state.entityRenderState != null) {
            renderEntityPart(state, poseStack, collector);
        }
    }

    private void renderEntityPart(GarageKitRenderState state, PoseStack poseStack, SubmitNodeCollector collector) {
        if (state.entityRenderState == null) {
            return;
        }
        poseStack.pushPose();
        poseStack.scale(0.5f, 0.5f, 0.5f);
        poseStack.translate(1, 0.21328125, 1);
        // 在底座中心缩放预览，不改变底座、非女仆实体或摆放后的大小。
        if (state.entityRenderState instanceof EntityMaidRenderState maid && maid.modelInfo != null) {
            float scale = maid.modelInfo.getRenderItemScale();
            if (scale > 0 && Float.isFinite(scale)) {
                poseStack.scale(scale, scale, scale);
            }
        }
        poseStack.mulPose(Axis.YP.rotationDegrees(180));

        EntityRenderDispatcher dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
        CameraRenderState camera = new CameraRenderState();
        dispatcher.submit(state.entityRenderState, camera, 0, 0, 0, poseStack, collector);
        poseStack.popPose();
    }

    @Override
    public void getExtents(Consumer<Vector3fc> output) {
        StatueBaseRenderer.getKitExtents(output);
    }

    public record Unbaked() implements SpecialModelRenderer.Unbaked<GarageKitRenderState> {
        public static final Identifier ID = IdentifierUtil.modLoc("garage_kit");
        public static final MapCodec<GarageKitItemRenderer.Unbaked> MAP_CODEC = MapCodec.unit(GarageKitItemRenderer.Unbaked::new);

        @Override
        public MapCodec<GarageKitItemRenderer.Unbaked> type() {
            return MAP_CODEC;
        }

        @Override
        public GarageKitItemRenderer bake(SpecialModelRenderer.BakingContext context) {
            return new GarageKitItemRenderer();
        }
    }
}
