package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.block.BlockMaidBed;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitPoi;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;

public class MaidBedTask extends MaidFurniture {
    public MaidBedTask(float movementSpeed, int closeEnoughDist) {
        super(movementSpeed, closeEnoughDist, InitPoi.MAID_BED, (level, bed) -> false);
    }

    @Override
    protected void use(ServerLevel level, EntityMaid maid, BlockPos pos, BlockState state) {
        if (state.is(TagBlock.MAID_BED) && state.getValue(BlockMaidBed.PART) == BedPart.HEAD && !state.getValue(BedBlock.OCCUPIED)) {
            maid.startSleeping(pos);
            maid.setPos(pos.getX() + 0.5, pos.getY() + 0.8, pos.getZ() + 0.5);
        }
    }
}
