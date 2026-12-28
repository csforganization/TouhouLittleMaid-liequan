package com.github.tartaricacid.touhoulittlemaid.entity.task;

import com.github.tartaricacid.touhoulittlemaid.api.task.IFarmTask;
import com.github.tartaricacid.touhoulittlemaid.api.task.ISpecialCropHandler;
import com.github.tartaricacid.touhoulittlemaid.compat.kaleidoscope.crop.SickleHarvest;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagItem;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.FieldCrops;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.SpecialCropManager;
import com.github.tartaricacid.touhoulittlemaid.mixin.accessor.CropBlockAccessor;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

public class TaskNormalFarm implements IFarmTask {
    private static final Identifier NAME = IdentifierUtil.modLoc("farm");

    @Override
    public Identifier getUid() {
        return NAME;
    }

    @Override
    public ItemStack getIcon() {
        return Items.IRON_HOE.getDefaultInstance();
    }

    @Override
    public boolean isSeed(ItemStack stack) {
        Item item = stack.getItem();
        if (item instanceof BlockItem bi && bi.getBlock().defaultBlockState().is(TagBlock.MAID_FARM_EXCLUDED)) return false;
        // 先判断特殊作物
        ISpecialCropHandler handler = SpecialCropManager.getItemSeedHandlers().get(item);
        if (handler != null) {
            return handler.isSeed(stack);
        }
        return item instanceof BlockItem bi && (bi.getBlock() instanceof CropBlock || stack.is(TagItem.MAID_PLANTABLE_SEEDS))
                || FieldCrops.extraSeed(stack);
    }

    @Override
    public boolean canHarvest(EntityMaid maid, BlockPos cropPos, BlockState cropState) {
        if (cropState.isAir() || cropState.is(TagBlock.MAID_FARM_EXCLUDED)) return false;
        if (cropState.is(TagBlock.MAID_HAND_PICK_CROPS)) return FieldCrops.ready(maid, cropPos, cropState);
        Block block = cropState.getBlock();
        // 先判断特殊情况
        ISpecialCropHandler handler = SpecialCropManager.getBlockCropHandlers().get(block);
        if (handler != null) {
            return handler.canHarvest(maid, cropPos, cropState);
        }
        // 其他情况
        if (FieldCrops.specialHarvest(cropState)) return FieldCrops.ready(maid, cropPos, cropState);
        if (FieldCrops.skipBase(cropState)) return false;
        return block instanceof CropBlock crop && crop.isMaxAge(cropState);
    }

    @Override
    public @Nullable Predicate<ItemStack> harvestTool(EntityMaid maid, BlockState cropState) {
        return FieldCrops.harvestTool(cropState);
    }

    @Override
    public void harvest(EntityMaid maid, BlockPos cropPos, BlockState cropState) {
        // 联动回调可能先一步采收、补种或替换目标。不要用旧作物覆盖现场或二次结算。
        if (cropState.is(TagBlock.MAID_FARM_EXCLUDED) || !maid.level.isLoaded(cropPos)
                || maid.level.getBlockState(cropPos) != cropState) return;
        if (cropState.is(TagBlock.MAID_HAND_PICK_CROPS)) {
            if (FieldCrops.ready(maid, cropPos, cropState)) FieldCrops.harvest(maid, cropPos, cropState);
            return;
        }
        if (SickleHarvest.tryHarvest(this, maid, cropPos, cropState)) return;
        boolean isDestroyMode = maid.getMainHandItem().getItem() instanceof HoeItem;
        Block cropBlock = cropState.getBlock();
        // 先判断特殊情况
        ISpecialCropHandler handler = SpecialCropManager.getBlockCropHandlers().get(cropBlock);
        if (handler != null) {
            handler.harvest(maid, cropPos, cropState, isDestroyMode);
            return;
        }
        // 其他情况
        if (FieldCrops.harvest(maid, cropPos, cropState)) return;
        if (isDestroyMode) {
            BlockEntity blockEntity = cropState.hasBlockEntity() ? maid.level.getBlockEntity(cropPos) : null;
            if (maid.destroyBlock(cropPos, false)) {
                maid.dropResourcesToMaidInv(cropState, maid.level, cropPos, blockEntity, maid.getMainHandItem());
            }
        } else if (cropBlock instanceof CropBlockAccessor crop) {
            var age = crop.tlmAgeProperty();
            if (!cropState.hasProperty(age)) return;
            var replanted = cropState.setValue(age, age.getPossibleValues().getFirst());
            // 不假定所有联动作物从 0 开始。重置失败时不能重复结算同一植株的掉落。
            if (replanted == cropState || ((CropBlock) cropBlock).isMaxAge(replanted)) return;
            BlockEntity blockEntity = cropState.hasBlockEntity() ? maid.level.getBlockEntity(cropPos) : null;
            try (var hand = WorkHand.forHarvest(maid)) {
                if (!maid.level.setBlock(cropPos, replanted, Block.UPDATE_ALL)) return;
                maid.dropResourcesToMaidInv(cropState, maid.level, cropPos, blockEntity, maid.getMainHandItem());
                hand.swing();
            }
            maid.level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, cropPos, Block.getId(cropState));
            maid.level.gameEvent(maid, GameEvent.BLOCK_CHANGE, cropPos);
        }
    }

    @Override
    public boolean canPlant(EntityMaid maid, BlockPos basePos, BlockState baseState, ItemStack seed) {
        // 先判断特殊情况
        ISpecialCropHandler handler = SpecialCropManager.getItemSeedHandlers().get(seed.getItem());
        if (handler != null) {
            return handler.canPlant(maid, basePos, baseState, seed);
        }

        // 其他情况
        BlockPos abovePos = basePos.above();
        BlockState aboveState = maid.level.getBlockState(abovePos);
        if (FieldCrops.isVine(seed)) return FieldCrops.emptyTrellis(aboveState) && FieldCrops.trellisSoil(baseState);
        if (FieldCrops.mushroom(seed) && !FieldCrops.Soil.MUSHROOM.accepts(baseState)) return false;
        // 果实也是食物，只在整好的耕地上补种灌木，避免铺满住处周围的普通草地。
        if (!FieldCrops.Soil.FARM.accepts(baseState) && (FieldCrops.orchardSeed(seed) || FieldCrops.inferredSeed(seed))) return false;
        if (!aboveState.canBeReplaced() || aboveState.liquid()) {
            return false;
        }
        if (seed.getItem() instanceof BlockItem blockNamedItem) {
            BlockState plantBlockState = blockNamedItem.getBlock().defaultBlockState();
            return !plantBlockState.is(TagBlock.MAID_FARM_EXCLUDED) && plantBlockState.canSurvive(maid.level, abovePos);
        }
        return false;
    }

    @Override
    public ItemStack plant(EntityMaid maid, BlockPos basePos, BlockState baseState, ItemStack seed) {
        // 先判断特殊作物
        Item item = seed.getItem();
        ISpecialCropHandler handler = SpecialCropManager.getItemSeedHandlers().get(item);
        if (handler != null) {
            return handler.plant(maid, basePos, baseState, seed);
        }
        // 然后是默认情况
        if (FieldCrops.isVine(seed)) return MaidInteraction.use(maid, basePos.above(), seed, false);
        if (item instanceof BlockItem) {
            maid.placeItemBlock(basePos.above(), seed);
        }
        return seed;
    }

    @Override
    public double getCloseEnoughDist() {
        return 2.75;
    }

    @Override
    public String getMaidActionSummary() {
        return "Plant and harvest crops";
    }
}
