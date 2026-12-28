package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

import static net.minecraft.world.level.block.Block.canSupportCenter;

public class MaidTorchMoveTask extends MaidMoveToBlockTask {
    private static final int LOW_BRIGHTNESS = 9;
    private final BlockPos.MutableBlockPos above = new BlockPos.MutableBlockPos();

    public MaidTorchMoveTask(float movementSpeed) {
        super(movementSpeed, 2);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        return !maid.guiOpening && !maid.getItemManager().holdingWorkItem() && (continueWithoutDelay() || super.checkExtraStartConditions(level, maid));
    }

    @Override
    MaidWorkSections candidateSections(ServerLevel level, BlockPos center, int range, int height) {
        // 火把需要下方的支撑。先排除空气，再读取下一格的亮度。
        return new MaidWorkSections(level, center, range, height + 1, height, state -> !state.isAir());
    }

    @Override
    protected boolean shouldMoveTo(ServerLevel worldIn, EntityMaid entityIn, BlockPos pos) {
        return canPlaceTorch(worldIn, entityIn, pos, above.setWithOffset(pos, Direction.UP));
    }

    @Override
    protected boolean withinReach(EntityMaid maid, BlockPos pos) {
        return MaidBlockTarget.inReach(maid, pos.above(), 2);
    }

    @Nullable
    @Override
    protected BlockPos destination(EntityMaid maid, MaidPathFindingBFS paths, BlockPos pos) {
        return MaidBlockTarget.approach(maid, paths, pos.above(), 2);
    }

    static boolean canPlaceTorch(ServerLevel worldIn, EntityMaid entityIn, BlockPos pos) {
        return canPlaceTorch(worldIn, entityIn, pos, pos.above());
    }

    private static boolean canPlaceTorch(ServerLevel worldIn, EntityMaid entityIn, BlockPos pos, BlockPos posUp) {
        if (worldIn.getMaxLocalRawBrightness(posUp) < LOW_BRIGHTNESS && worldIn.getWorldBorder().isWithinBounds(posUp)
                && entityIn.isWithinHome(posUp) && entityIn.canPlaceBlock(posUp)) {
            BlockState stateUp = worldIn.getBlockState(posUp);
            return canSupportCenter(worldIn, pos, Direction.UP) && !stateUp.liquid();
        }
        return false;
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        if (!maid.guiOpening && !getTorchItem(maid).isEmpty()) {
            searchForDestination(worldIn, maid, MaidBlockTarget.Kind.TORCH);
        } else {
            cancelSearch();
        }
    }

    static ItemStack getTorchItem(EntityMaid entityMaid) {
        return WorkInventory.peekItem(entityMaid, entityMaid.getAvailableInv(false), Items.TORCH);
    }
}
