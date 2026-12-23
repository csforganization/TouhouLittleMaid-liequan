package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import cn.sh1rocu.touhoulittlemaid.util.transfer.CombinedResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.api.block.IMaidEdibleBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.MaidEdibleBlockAction;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.MaidEdibleBlockManager;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.Type;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.google.common.collect.ImmutableMap;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

public class MaidStealEdibleUseTask extends Behavior<EntityMaid> {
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
        return MaidBlockTarget.arrived(owner, MaidBlockTarget.Kind.EDIBLE, closeEnoughDist);
    }

    @Override
    protected void start(ServerLevel world, EntityMaid maid, long gameTimeIn) {
        MaidBlockTarget.use(maid, pos -> maid.getBrain().getMemory(InitBrains.MAID_EDIBLE_BLOCK_ACTION)
                .ifPresent(action -> handle(world, maid, pos, action)));
    }

    private void handle(ServerLevel world, EntityMaid maid, BlockPos blockPos, MaidEdibleBlockAction action) {
        BlockState blockState = world.getBlockState(blockPos);

        if (action == MaidEdibleBlockAction.TRY_STEAL) {
            for (IMaidEdibleBlock edibleBlock : MaidEdibleBlockManager.getEdibleBlocks()) {
                // 再进行一次方块确认
                if (edibleBlock.shouldMoveTo(maid, blockPos, blockState)) {
                    boolean result = edibleBlock.consume(maid, blockPos, blockState);
                    if (result) {
                        int points = edibleBlock.getFavorabilityPoints(maid, blockPos, blockState);
                        maid.getFavorabilityManager().apply(Type.STEAL_EDIBLE_BLOCK, points);
                        maid.swing(InteractionHand.MAIN_HAND);
                    }
                    return;
                }
            }
        } else {
            CombinedResourceHandler<ItemVariant> inv = maid.getAvailableInv(true);
            for (int i = 0; i < inv.size(); i++) {
                ItemVariant resource = inv.getResource(i);
                ItemStack stack = resource.toStack(inv.getAmountAsInt(i));
                int originalAmount = stack.count();
                if (stack.isEmpty()) {
                    continue;
                }
                for (IMaidEdibleBlock edibleBlock : MaidEdibleBlockManager.getEdibleBlocks()) {
                    // 搜索与到达之间，架子或上方空间可能已发生变化。
                    if (edibleBlock.canPlaceAsFood(maid, stack, i) && edibleBlock.shouldPlaceTo(maid, blockPos, blockState, stack)) {
                        boolean result = edibleBlock.placeAsFood(maid, blockPos, stack, i);
                        if (result) {
                            maid.swing(InteractionHand.MAIN_HAND);
                            //Fixme 替换可变的ItemStack
                            ItemsUtil.extractItem(inv, i, originalAmount - stack.count(), false, null);
                        }
                        return;
                    }
                }
            }
        }
    }
}
