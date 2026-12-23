package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import cn.sh1rocu.touhoulittlemaid.util.transfer.CombinedResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.task.IFarmTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.google.common.collect.ImmutableMap;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.impl.transfer.item.ItemVariantImpl;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

public class MaidFarmPlantTask extends Behavior<EntityMaid> {
    private final IFarmTask task;

    public MaidFarmPlantTask(IFarmTask task) {
        super(ImmutableMap.of(InitBrains.TARGET_POS, MemoryStatus.VALUE_PRESENT));
        this.task = task;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        return MaidBlockTarget.arrived(owner, MaidBlockTarget.Kind.FARM, task.getCloseEnoughDist());
    }

    @SuppressWarnings("UnstableApiUsage")
    @Override
    protected void start(ServerLevel world, EntityMaid maid, long gameTimeIn) {
        MaidBlockTarget.use(maid, basePos -> {
            BlockPos cropPos = basePos.above();
            BlockState cropState = world.getBlockState(cropPos);
            if (maid.canDestroyBlock(cropPos) && task.canHarvest(maid, cropPos, cropState)) {
                task.harvest(maid, cropPos, cropState);
                maid.swing(InteractionHand.MAIN_HAND);
                if (maid.getOwner() instanceof ServerPlayer serverPlayer) {
                    InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.MAID_FARM);
                }
            }

            CombinedResourceHandler<ItemVariant> availableInv = maid.getAvailableInv(true);
            List<Integer> slots = ItemsUtil.getFilterStackSlots(availableInv, task::isSeed);
            if (!slots.isEmpty()) {
                for (int slot : slots) {
                    try (Transaction tx = Transaction.openOuter()) {
                        ItemVariant res = availableInv.getResource(slot);
                        if (res.isBlank()) continue;
                        int seedCount = availableInv.extract(slot, res, ItemVariantImpl.getMaxStackSize(res), tx);
                        if (seedCount == 0) continue;
                        ItemStack seed = res.toStack(seedCount);
                        BlockState baseState = world.getBlockState(basePos);
                        if (task.canPlant(maid, basePos, baseState, seed)) {
                            ItemStack remain = task.plant(maid, basePos, baseState, seed);
                            availableInv.insert(slot, res, remain.getCount(), tx);
                            maid.swing(InteractionHand.MAIN_HAND);
                            if (maid.getOwner() instanceof ServerPlayer serverPlayer) {
                                InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.MAID_FARM);
                            }
                            tx.commit();
                            return;
                        }
                    }
                }
            }
        });
    }
}
