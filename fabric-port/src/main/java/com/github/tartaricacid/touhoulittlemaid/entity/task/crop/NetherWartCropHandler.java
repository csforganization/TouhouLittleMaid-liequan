package com.github.tartaricacid.touhoulittlemaid.entity.task.crop;

import cn.sh1rocu.touhoulittlemaid.util.transfer.CombinedResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.api.task.ISpecialCropHandler;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;

import org.jetbrains.annotations.NotNull;

public class NetherWartCropHandler implements ISpecialCropHandler {
    @Override
    public boolean canHarvest(@NotNull EntityMaid maid, @NotNull BlockPos cropPos, @NotNull BlockState cropState) {
        return cropState.getValue(NetherWartBlock.AGE) >= NetherWartBlock.MAX_AGE;
    }

    @Override
    public void harvest(@NotNull EntityMaid maid, @NotNull BlockPos cropPos, @NotNull BlockState cropState, boolean isDestroyMode) {
        if (!maid.level.isLoaded(cropPos) || maid.level.getBlockState(cropPos) != cropState
                || !canHarvest(maid, cropPos, cropState)) return;
        if (isDestroyMode) {
            if (maid.destroyBlock(cropPos, false)) {
                maid.dropResourcesToMaidInv(cropState, maid.level, cropPos, null, maid.getMainHandItem());
            }
            return;
        }
        try (var hand = WorkHand.hold(maid, ItemStack.EMPTY)) {
            if (!maid.level.setBlock(cropPos, Blocks.NETHER_WART.defaultBlockState(), Block.UPDATE_ALL)) return;
            CombinedResourceHandler<ItemVariant> availableInv = maid.getAvailableInv(false);

            ItemStack dropItemStack = new ItemStack(Items.NETHER_WART);
            ItemStack remindItemStack = WorkInventory.store(maid, availableInv, dropItemStack, false, null);
            if (!remindItemStack.isEmpty()) {
                Block.popResource(maid.level, cropPos, remindItemStack);
            }
            hand.swing();
        }
        maid.level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, cropPos, Block.getId(cropState));
        maid.level.gameEvent(maid, GameEvent.BLOCK_CHANGE, cropPos);
    }
}
