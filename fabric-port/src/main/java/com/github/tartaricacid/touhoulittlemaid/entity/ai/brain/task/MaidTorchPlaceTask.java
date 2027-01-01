package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.google.common.collect.ImmutableMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

public class MaidTorchPlaceTask extends MaidHandTask {
    private final double closeEnoughDist;
    private long nextPlacement;

    public MaidTorchPlaceTask(double closeEnoughDist) {
        super(ImmutableMap.of(InitBrains.TARGET_POS, MemoryStatus.VALUE_PRESENT));
        this.closeEnoughDist = closeEnoughDist;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        return worldIn.getGameTime() >= nextPlacement && !WorkHand.busy(owner)
                && MaidBlockTarget.arrived(owner, MaidBlockTarget.Kind.TORCH, closeEnoughDist);
    }

    @Override
    protected void start(ServerLevel world, EntityMaid maid, long gameTimeIn) {
        MaidBlockTarget.use(maid, base -> placeTorch(world, maid, base));
    }

    private void placeTorch(ServerLevel world, EntityMaid maid, BlockPos base) {
        if (!canUse(world, maid, base)) return;
        ItemStack torch = MaidTorchMoveTask.getTorchItem(maid);
        if (torch.isEmpty()) {
            return;
        }
        BlockPos pos = base.above();
        maid.getLookControl().setLookAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        prepare(maid, torch, held -> {
            if (!canUse(world, maid, base) || !MaidBlockTarget.inReach(maid, pos, closeEnoughDist)) return held;
            BlockState torchState = Blocks.TORCH.defaultBlockState();
            if (!world.setBlock(pos, torchState, Block.UPDATE_ALL_IMMEDIATE) || !world.getBlockState(pos).is(Blocks.TORCH)) return held;
            WorkHand.swing(maid, InteractionHand.MAIN_HAND);
            MaidActivityRewards.onWork(maid);
            SoundType soundType = torchState.getSoundType();
            world.playSound(null, pos, soundType.getPlaceSound(), SoundSource.BLOCKS,
                    (soundType.getVolume() + 1.0F) / 2.0F, soundType.getPitch() * 0.8F);
            nextPlacement = world.getGameTime() + maid.getRandom().nextIntBetweenInclusive(6, 10);
            return ItemStack.EMPTY;
        });
    }

    private boolean canUse(ServerLevel world, EntityMaid maid, BlockPos base) {
        if (maid.guiOpening || !maid.isWithinHome(base) || !world.isLoaded(base)
                || !MaidTorchMoveTask.canPlaceTorch(world, maid, base)) return false;
        if (maid.hasHome()) return true;
        var owner = maid.getOwner();
        return owner != null && owner.isAlive() && owner.level() == world && base.closerToCenterThan(owner.position(), 8);
    }
}
