package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import cn.sh1rocu.touhoulittlemaid.util.transfer.CombinedResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.api.block.IMaidEdibleBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.MaidEdibleBlockAction;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.MaidEdibleBlockManager;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.Type;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.google.common.collect.ImmutableMap;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

public class MaidStealEdibleUseTask extends MaidHandTask {
    private final double closeEnoughDist;

    public MaidStealEdibleUseTask(double closeEnoughDist) {
        super(ImmutableMap.of(
                InitBrains.TARGET_POS, MemoryStatus.VALUE_PRESENT,
                InitBrains.MAID_EDIBLE_BLOCK_ACTION, MemoryStatus.VALUE_PRESENT
        ));
        this.closeEnoughDist = closeEnoughDist;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        return owner.getConfigManager().tableFoodAllowed() && !WorkHand.busy(owner)
                && MaidBlockTarget.arrived(owner, MaidBlockTarget.Kind.EDIBLE, closeEnoughDist);
    }

    @Override
    protected void start(ServerLevel world, EntityMaid maid, long gameTimeIn) {
        MaidBlockTarget.use(maid, pos -> maid.getBrain().getMemory(InitBrains.MAID_EDIBLE_BLOCK_ACTION)
                .ifPresent(action -> handle(world, maid, pos, action)));
    }

    private boolean canUse(ServerLevel world, EntityMaid maid, BlockPos pos) {
        if (!world.isLoaded(pos) || !world.getWorldBorder().isWithinBounds(pos) || !maid.isWithinHome(pos)) return false;
        if (maid.hasHome()) return true;
        var owner = maid.getOwner();
        return owner != null && owner.isAlive() && owner.level() == world && pos.closerToCenterThan(owner.position(), 8);
    }

    private void handle(ServerLevel world, EntityMaid maid, BlockPos blockPos, MaidEdibleBlockAction action) {
        if (!canUse(world, maid, blockPos)) return;
        maid.getLookControl().setLookAt(blockPos.getX() + 0.5, blockPos.getY() + 0.5, blockPos.getZ() + 0.5);
        BlockState blockState = world.getBlockState(blockPos);

        if (action == MaidEdibleBlockAction.TRY_STEAL) {
            for (IMaidEdibleBlock edibleBlock : MaidEdibleBlockManager.getEdibleBlocks()) {
                // 再进行一次方块确认
                if (edibleBlock.shouldMoveTo(maid, blockPos, blockState)) {
                    try (var hand = WorkHand.hold(maid, ItemStack.EMPTY)) {
                        if (edibleBlock.consume(maid, blockPos, blockState)) {
                            int points = edibleBlock.getFavorabilityPoints(maid, blockPos, blockState);
                            maid.getFavorabilityManager().apply(Type.STEAL_EDIBLE_BLOCK, points);
                            hand.swing();
                        }
                    }
                    return;
                }
            }
        } else {
            CombinedResourceHandler<ItemVariant> inv = maid.getAvailableInv(true);
            for (int i = 0; i < inv.size(); i++) {
                ItemVariant resource = inv.getResource(i);
                ItemStack stack = resource.toStack(inv.getAmountAsInt(i));
                if (stack.isEmpty()) {
                    continue;
                }
                for (IMaidEdibleBlock edibleBlock : MaidEdibleBlockManager.getEdibleBlocks()) {
                    // 搜索与到达之间，架子或上方空间可能已发生变化。
                    if (edibleBlock.canPlaceAsFood(maid, stack, i) && edibleBlock.shouldPlaceTo(maid, blockPos, blockState, stack)) {
                        prepare(maid, stack, held -> {
                            if (!maid.getConfigManager().tableFoodAllowed() || !canUse(world, maid, blockPos)
                                    || !MaidBlockTarget.inReach(maid, blockPos, closeEnoughDist)
                                    || !edibleBlock.canPlaceAsFood(maid, held, 0)
                                    || !edibleBlock.shouldPlaceTo(maid, blockPos, world.getBlockState(blockPos), held)) return held;
                            // handsFirst 的第 0 格是这次真正拿出的一件。兼容直接扣槽和只改参数两种联动。
                            var portion = held.copy();
                            if (edibleBlock.placeAsFood(maid, blockPos, portion, 0)) {
                                if (portion.isEmpty() && inv.getResource(0).equals(resource)) {
                                    ItemsUtil.extractItem(inv, 0, 1, false, null);
                                }
                                WorkHand.swing(maid, InteractionHand.MAIN_HAND);
                            }
                            return maid.equippedMainHand();
                        });
                        return;
                    }
                }
            }
        }
    }
}
