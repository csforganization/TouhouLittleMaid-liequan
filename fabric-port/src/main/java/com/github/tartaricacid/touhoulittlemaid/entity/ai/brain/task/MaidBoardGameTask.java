package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityBoard;
import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.block.IBoardGameBlock;
import com.github.tartaricacid.touhoulittlemaid.api.block.IBoardGameEntityBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitPoi;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public class MaidBoardGameTask extends MaidFurniture {
    public MaidBoardGameTask(float movementSpeed, int closeEnoughDist) {
        super(movementSpeed, closeEnoughDist, InitPoi.JOY_BLOCK, MaidBoardGameTask::isOccupied);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        return !HanetsukiGame.holdsRacket(maid) && super.checkExtraStartConditions(level, maid);
    }

    @Override
    protected void use(ServerLevel level, EntityMaid maid, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof IBoardGameBlock game) {
            game.startMaidSit(maid, state, level, pos);
            if (maid.isPassenger() && maid.getOwner() instanceof ServerPlayer player) {
                InitTrigger.MAID_EVENT.trigger(player, TriggerType.MAID_SIT_JOY);
            }
        }
    }

    private static boolean isOccupied(ServerLevel worldIn, BlockEntity te) {
        if (te instanceof BlockEntityBoard board && !board.match().canSeatMaid()) return true;
        if (te instanceof IBoardGameEntityBlock gameBlock) {
            return worldIn.getEntity(gameBlock.getSitId()) != null;
        }
        return true;
    }
}
