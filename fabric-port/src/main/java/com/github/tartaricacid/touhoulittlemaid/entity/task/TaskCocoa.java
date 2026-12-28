package com.github.tartaricacid.touhoulittlemaid.entity.task;

import com.github.tartaricacid.touhoulittlemaid.api.task.IFarmTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFarmPlantTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFarmSurroundingMoveTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.github.tartaricacid.touhoulittlemaid.util.TaskEquipUtil;
import com.google.common.collect.Lists;
import com.mojang.datafixers.util.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.List;
import java.util.function.Predicate;

public class TaskCocoa implements IFarmTask {
    public static final Identifier UID = IdentifierUtil.modLoc("cocoa");

    @Override
    public Identifier getUid() {
        return UID;
    }

    @Override
    public ItemStack getIcon() {
        return Items.COCOA_BEANS.getDefaultInstance();
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createBrainTasks(EntityMaid maid) {
        MaidFarmSurroundingMoveTask maidFarmSurroundingMoveTask = new MaidFarmSurroundingMoveTask(this, 0.6f);
        MaidFarmPlantTask maidFarmPlantTask = new MaidFarmPlantTask(this);
        return Lists.newArrayList(Pair.of(5, maidFarmSurroundingMoveTask), Pair.of(6, maidFarmPlantTask));
    }

    @Override
    public boolean isSeed(ItemStack stack) {
        return stack.getItem() == Items.COCOA_BEANS;
    }

    @Override
    public boolean canHarvest(EntityMaid maid, BlockPos cropPos, BlockState cropState) {
        return cropState.is(Blocks.COCOA) && cropState.getValue(CocoaBlock.AGE) >= 2;
    }

    @Override
    public Predicate<ItemStack> harvestTool(EntityMaid maid, BlockState cropState) {
        return stack -> stack.is(ItemTags.AXES);
    }

    @Override
    public void harvest(EntityMaid maid, BlockPos cropPos, BlockState cropState) {
        TaskEquipUtil.harvestBlock(maid, cropPos, cropState, harvestTool(maid, cropState), true);
    }

    private static boolean free(EntityMaid maid, BlockPos pos) {
        return maid.level().isLoaded(pos) && maid.level().getWorldBorder().isWithinBounds(pos)
                && maid.isWithinHome(pos) && maid.canPlaceBlock(pos);
    }

    @Override
    public boolean canPlant(EntityMaid maid, BlockPos basePos, BlockState baseState, ItemStack seed) {
        if (!seed.is(Items.COCOA_BEANS)) return false;
        var log = basePos.above();
        if (!maid.level().getBlockState(log).is(BlockTags.JUNGLE_LOGS)) return false;
        for (var direction : Direction.Plane.HORIZONTAL) {
            if (free(maid, log.relative(direction))) return true;
        }
        return false;
    }

    /** 搜索站位和实际下种都要看得到空着的树干侧面，不能站在正面穿过原木种背面。 */
    @Nullable
    public static Direction visibleFace(EntityMaid maid, BlockPos log, Vec3 eye) {
        var center = Vec3.atCenterOf(log);
        for (var face : Direction.Plane.HORIZONTAL) {
            double offset = (eye.x - center.x) * face.getStepX() + (eye.z - center.z) * face.getStepZ();
            if (offset <= 0.5 || !free(maid, log.relative(face))) continue;
            var hit = MaidInteraction.clip(maid, eye, log, center.relative(face, 0.499));
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(log) && hit.getDirection() == face) {
                return face;
            }
        }
        return null;
    }

    @Override
    public ItemStack plant(EntityMaid maid, BlockPos basePos, BlockState baseState, ItemStack seed) {
        if (!seed.is(Items.COCOA_BEANS)) return seed;
        var log = basePos.above();
        var level = maid.level();
        if (!level.isLoaded(log) || !level.getBlockState(log).is(BlockTags.JUNGLE_LOGS)
                || !log.closerToCenterThan(maid.getEyePosition(), getCloseEnoughDist())) return seed;
        var face = visibleFace(maid, log, maid.getEyePosition());
        if (face == null) return seed;
        var pos = log.relative(face);
        var cocoa = Blocks.COCOA.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, face.getOpposite());
        if (!cocoa.canSurvive(level, pos) || !level.setBlock(pos, cocoa, Block.UPDATE_ALL_IMMEDIATE)
                || !level.getBlockState(pos).is(Blocks.COCOA)) return seed;
        maid.getLookControl().setLookAt(Vec3.atCenterOf(log).relative(face, 0.5));
        SoundType sound = cocoa.getSoundType();
        level.playSound(null, pos, sound.getPlaceSound(), SoundSource.BLOCKS,
                (sound.getVolume() + 1.0F) / 2.0F, sound.getPitch() * 0.8F);
        seed.shrink(1);
        return seed;
    }

    @Override
    public double getCloseEnoughDist() {
        return 2.5;
    }

    @Override
    public boolean checkCropPosAbove() {
        return false;
    }

    @Override
    public String getMaidActionSummary() {
        return "Plant and harvest cocoa";
    }
}
