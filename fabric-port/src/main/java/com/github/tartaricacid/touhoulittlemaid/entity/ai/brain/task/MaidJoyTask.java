package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.block.BlockJoy;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityJoy;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitPoi;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public class MaidJoyTask extends MaidFurniture {
    public MaidJoyTask(float movementSpeed, int closeEnoughDist) {
        super(movementSpeed, closeEnoughDist, InitPoi.JOY_BLOCK, MaidJoyTask::isOccupied);
    }

    @Override
    protected void use(ServerLevel level, EntityMaid maid, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof BlockJoy joy) {
            joy.startMaidSit(maid, state, level, pos);
            if (maid.isPassenger() && maid.getOwner() instanceof ServerPlayer player) {
                InitTrigger.MAID_EVENT.trigger(player, TriggerType.MAID_SIT_JOY);
            }
        }
    }

    private static boolean isOccupied(ServerLevel worldIn, BlockEntity te) {
        if (te instanceof BlockEntityJoy joy) {
            return worldIn.getEntity(joy.getSitId()) != null;
        }
        return true;
    }
}
