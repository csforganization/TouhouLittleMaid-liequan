package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;

import java.util.function.Consumer;

/** 一次搜索的目标。工作和偷吃会同时运行，坐标或上次的偷吃动作不能说明目标属于谁。 */
final class MaidBlockTarget extends BlockPosTracker {
    enum Kind { GENERIC, FARM, TORCH, EDIBLE }

    private final Kind kind;

    MaidBlockTarget(BlockPos pos, Kind kind) {
        super(pos);
        this.kind = kind;
    }

    static boolean arrived(EntityMaid maid, Kind kind, double distance) {
        var brain = maid.getBrain();
        var target = brain.getMemory(InitBrains.TARGET_POS).orElse(null);
        if (!(target instanceof MaidBlockTarget block) || block.kind != kind) {
            return false;
        }
        var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        boolean close = maid.distanceToSqr(block.currentPosition()) <= distance * distance;
        // 到达后导航可以已结束；改道则不再执行旧任务，即便新目标坐标相同。
        if (walk == null ? !close : walk.getTarget() != block) {
            brain.eraseMemory(InitBrains.TARGET_POS);
            return false;
        }
        return close;
    }

    static void use(EntityMaid maid, Consumer<BlockPos> action) {
        var brain = maid.getBrain();
        brain.getMemory(InitBrains.TARGET_POS).ifPresent(target -> {
            action.accept(target.currentBlockPosition());
            // 物品或落点失效也要结束这次搜索；回调设置的新目标不能清除。
            if (brain.isMemoryValue(InitBrains.TARGET_POS, target)) {
                brain.eraseMemory(InitBrains.TARGET_POS);
            }
            if (brain.getMemory(MemoryModuleType.WALK_TARGET).filter(walk -> walk.getTarget() == target).isPresent()) {
                brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            }
        });
    }
}
