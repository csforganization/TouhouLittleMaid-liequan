package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.block.BlockPicnicMat;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityPicnicMat;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitPoi;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.UUID;

public class MaidFindHomeMealTask extends MaidFurniture {
    public MaidFindHomeMealTask(float movementSpeed, int closeEnoughDist) {
        super(movementSpeed, closeEnoughDist, InitPoi.HOME_MEAL_BLOCK, MaidFindHomeMealTask::isOccupied);
    }

    @Override
    protected void use(ServerLevel level, EntityMaid maid, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof BlockPicnicMat mat) {
            mat.startMaidSit(maid, state, level, pos);
        }
    }

    private static boolean isOccupied(ServerLevel worldIn, BlockEntity te) {
        if (te instanceof BlockEntityPicnicMat picnicMat) {
            for (UUID uuid : picnicMat.getSitIds()) {
                if (uuid.equals(Util.NIL_UUID)) {
                    return false;
                }
                if (worldIn.getEntity(uuid) == null) {
                    return false;
                }
            }
        }
        return true;
    }
}
