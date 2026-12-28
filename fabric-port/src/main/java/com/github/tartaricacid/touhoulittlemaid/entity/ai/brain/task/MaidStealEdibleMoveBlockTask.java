package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import cn.sh1rocu.touhoulittlemaid.util.transfer.CombinedResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.api.block.IMaidEdibleBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.MaidEdibleBlockAction;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.MaidEdibleBlockManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingWork;
import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.VisibleForDebug;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Optional;

public class MaidStealEdibleMoveBlockTask extends MaidMoveToBlockTask {
    /**
     * 女仆偷吃方块的水平搜索范围比较小
     */
    private static final int HORIZONTAL_SEARCH_RANGE = 5;
    /**
     * 当搜索成功后，女仆下一次偷吃的检查间隔
     */
    private static final int NEXT_CHECK_TICK_COUNT = 45 * 20;
    /**
     * 仅供开发调试，用来缩短女仆偷吃方块的冷却时间
     */
    @VisibleForDebug
    public static boolean DEBUG = false;

    private final MemoryModuleType<MaidEdibleBlockAction> action;

    private @Nullable ItemStack placedStack;

    public MaidStealEdibleMoveBlockTask(float movementSpeed) {
        super(movementSpeed, 2);
        this.setMaxCheckRate(NEXT_CHECK_TICK_COUNT);
        this.action = InitBrains.MAID_EDIBLE_BLOCK_ACTION;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        if (!owner.getConfigManager().tableFoodAllowed() || owner.getItemManager().preparingAction()) return false;
        if (DEBUG) {
            return true;
        }
        // 刚生成或跳下台阶时地面导航尚不能接单。落稳再出发，避免白白等完一次点心间隔。
        return owner.onGround() && !owner.getItemManager().collectingLiquid() && !HanetsukiGame.ready(owner) && !CookingWork.working(owner)
                && super.checkExtraStartConditions(worldIn, owner);
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        Optional<MaidEdibleBlockAction> memory = maid.getBrain().getMemory(this.action);

        if (memory.isPresent() && memory.get() == MaidEdibleBlockAction.TRY_STEAL) {
            // 检查背包内有可放置食物么，有就切放置状态
            CombinedResourceHandler<ItemVariant> inv = maid.getAvailableInv(true);
            for (int i = 0; i < inv.size(); i++) {
                ItemStack stack = inv.getResource(i).toStack();
                if (stack.isEmpty()) {
                    continue;
                }
                for (IMaidEdibleBlock edibleBlock : MaidEdibleBlockManager.getEdibleBlocks()) {
                    if (edibleBlock.canPlaceAsFood(maid, stack, i)) {
                        this.placedStack = stack;
                        maid.getBrain().setMemory(this.action, MaidEdibleBlockAction.TRY_PLACE);
                        try {
                            this.searchForDestination(worldIn, maid, MaidBlockTarget.Kind.EDIBLE);
                        } finally {
                            this.placedStack = null;
                        }
                        return;
                    }
                }
            }

            // 如果没有，那么切偷吃状态
            maid.getBrain().setMemory(this.action, MaidEdibleBlockAction.TRY_STEAL);
        } else {
            // 初始状态为偷吃
            maid.getBrain().setMemory(this.action, MaidEdibleBlockAction.TRY_STEAL);
        }

        // 尝试搜索目标位置
        this.searchForDestination(worldIn, maid, MaidBlockTarget.Kind.EDIBLE);
    }

    @Override
    protected boolean shouldMoveTo(ServerLevel worldIn, EntityMaid maid, BlockPos pos) {
        BlockState blockState = worldIn.getBlockState(pos);
        MaidEdibleBlockAction memory = maid.getBrain().getMemory(this.action).orElse(MaidEdibleBlockAction.TRY_STEAL);
        for (IMaidEdibleBlock edibleBlock : MaidEdibleBlockManager.getEdibleBlocks()) {
            if (memory == MaidEdibleBlockAction.TRY_PLACE) {
                if (this.placedStack == null) {
                    return false;
                }
                if (edibleBlock.shouldPlaceTo(maid, pos, blockState, this.placedStack)) {
                    return true;
                }
            } else {
                if (edibleBlock.shouldMoveTo(maid, pos, blockState)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    protected boolean withinReach(EntityMaid maid, BlockPos pos) {
        return MaidBlockTarget.inReach(maid, pos, 2);
    }

    @Nullable
    @Override
    protected BlockPos destination(EntityMaid maid, MaidPathFindingBFS paths, BlockPos pos) {
        return MaidBlockTarget.approach(maid, paths, pos, 2);
    }

    @Override
    protected int getHorizontalSearchRange(EntityMaid maid) {
        int defaultRange = super.getHorizontalSearchRange(maid);
        return Math.min(defaultRange, HORIZONTAL_SEARCH_RANGE);
    }

    @Override
    protected void setNextCheckTickCount(int nextCheckTickCount) {
        super.setNextCheckTickCount(NEXT_CHECK_TICK_COUNT + nextCheckTickCount);
    }
}
