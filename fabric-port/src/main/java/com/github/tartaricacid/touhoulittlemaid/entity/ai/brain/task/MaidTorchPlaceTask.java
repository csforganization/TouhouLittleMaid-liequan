package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.google.common.collect.ImmutableMap;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

public class MaidTorchPlaceTask extends Behavior<EntityMaid> {
    private final double closeEnoughDist;

    public MaidTorchPlaceTask(double closeEnoughDist) {
        super(ImmutableMap.of(InitBrains.TARGET_POS, MemoryStatus.VALUE_PRESENT));
        this.closeEnoughDist = closeEnoughDist;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        return MaidBlockTarget.arrived(owner, MaidBlockTarget.Kind.TORCH, closeEnoughDist);
    }

    @Override
    protected void start(ServerLevel world, EntityMaid maid, long gameTimeIn) {
        MaidBlockTarget.use(maid, base -> placeTorch(world, maid, base));
    }

    private void placeTorch(ServerLevel world, EntityMaid maid, BlockPos base) {
        if (!MaidTorchMoveTask.canPlaceTorch(world, maid, base)) {
            return;
        }
        ItemStack torch = MaidTorchMoveTask.getTorchItem(maid);
        if (torch.isEmpty()) {
            return;
        }
        BlockPos pos = base.above();
        BlockState torchState = Blocks.TORCH.defaultBlockState();
        try (Transaction tx = Transaction.openOuter()) {
            if (maid.getAvailableInv(false).extract(ItemVariant.of(torch), 1, tx) != 1
                    || !world.setBlock(pos, torchState, Block.UPDATE_ALL_IMMEDIATE)
                    || !world.getBlockState(pos).is(Blocks.TORCH)) {
                return;
            }
            tx.commit();
        }
        SoundType soundType = torchState.getSoundType();
        world.playSound(null, pos, soundType.getPlaceSound(), SoundSource.BLOCKS,
                (soundType.getVolume() + 1.0F) / 2.0F, soundType.getPitch() * 0.8F);
        maid.swing(InteractionHand.MAIN_HAND);
    }
}
