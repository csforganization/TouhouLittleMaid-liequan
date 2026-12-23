package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.google.common.collect.ImmutableMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.BiConsumer;

public class MaidArriveAtBlockTask extends Behavior<EntityMaid> {
    private final double closeEnoughDist;
    private final BiConsumer<EntityMaid, BlockPos> arriveAction;

    public MaidArriveAtBlockTask(double closeEnoughDist, @Nullable BiConsumer<EntityMaid, BlockPos> arriveAction) {
        super(ImmutableMap.of(InitBrains.TARGET_POS, MemoryStatus.VALUE_PRESENT));
        this.closeEnoughDist = closeEnoughDist;
        this.arriveAction = Objects.requireNonNullElse(arriveAction, (m, b) -> {
        });
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        return MaidBlockTarget.arrived(owner, MaidBlockTarget.Kind.GENERIC, closeEnoughDist);
    }

    @Override
    protected void start(ServerLevel world, EntityMaid maid, long gameTimeIn) {
        MaidBlockTarget.use(maid, pos -> arriveAction.accept(maid, pos));
    }
}
