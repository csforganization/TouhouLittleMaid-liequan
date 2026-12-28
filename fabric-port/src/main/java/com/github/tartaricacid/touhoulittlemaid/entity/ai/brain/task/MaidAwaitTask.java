package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;

public class MaidAwaitTask extends Behavior<EntityMaid> {
    public MaidAwaitTask() {
        super(ImmutableMap.of());
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        var brain = maid.getBrain();
        return brain.hasMemoryValue(MemoryModuleType.WALK_TARGET)
                || maid.hasHome() && brain.hasMemoryValue(MemoryModuleType.LOOK_TARGET);
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        Brain<?> brain = maid.getBrain();
        var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        if (walk != null && walk.getTarget() instanceof EntityTracker tracker && !tracker.getEntity().isAlive()) {
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            walk = null;
        }
        if (walk != null && !HanetsukiGame.onCourt(maid) && !maid.isWithinHome(walk.getTarget().currentBlockPosition())) {
            brain.eraseMemory(MemoryModuleType.PATH);
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            walk = null;
        }
        // 换班、放弃路径或交互完成后，不能让残留的地面目标占用接下来数秒的视线。
        if (maid.hasHome() && !brain.hasMemoryValue(InitBrains.TARGET_POS)
                && brain.getMemory(MemoryModuleType.LOOK_TARGET).orElse(null) instanceof BlockPosTracker block
                && (walk == null || walk.getTarget() != block)
                && !maid.onClimbable() && !maid.getSwimManager().isGoingToBreath()) {
            brain.eraseMemory(MemoryModuleType.LOOK_TARGET);
        }
    }
}
