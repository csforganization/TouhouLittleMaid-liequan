package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;

import javax.annotation.Nullable;
import java.util.Map;

/** 牧场与蜂房的连续工作。只有上一轮确实要走过去或完成了操作，才在下次检查前暂停闲逛。 */
public abstract class MaidChoreTask extends MaidHandTask {
    private boolean continuing;

    protected MaidChoreTask(Map<MemoryModuleType<?>, MemoryStatus> conditions) {
        super(conditions);
    }

    public final boolean continuing() {
        return continuing;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        if (!super.checkExtraStartConditions(level, maid)) return false;
        continuing = false;
        if (!maid.canBrainMoving() || WorkHand.busy(maid)) return false;
        if (!maid.onGround() && !maid.isInWater()) {
            afterWalk(maid);
            return false;
        }
        return true;
    }

    protected static boolean stillNear(ServerLevel level, EntityMaid maid, LivingEntity target) {
        return target.level() == level && target.isAlive() && target.closerThan(maid, 2)
                && maid.isWithinHome(target.blockPosition()) && MaidInteraction.visible(maid, target);
    }

    protected final void afterAction(EntityMaid maid) {
        MaidActivityRewards.onWork(maid);
        continuing = true;
    }

    protected final void afterWalk(EntityMaid maid) {
        // 有 WALK_TARGET 时检查倒计时不走，抵达后只需短暂停顿，不能再等一整轮空场搜索。
        continuing = true;
        setNextCheckTickCount(maid.getRandom().nextIntBetweenInclusive(4, 8));
    }

    protected final void approach(EntityMaid maid, @Nullable LivingEntity animal, float speed) {
        if (animal == null) return;
        BehaviorUtils.setWalkAndLookTargetMemories(maid, animal, speed, 1);
        afterWalk(maid);
    }
}
