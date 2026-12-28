package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;

/** 一次感知中的牧场路线。只在选点的调用栈上使用，不跨刻保留动物、坐标或寻路结果。 */
public final class MaidHerdRoute {
    @Nullable private Map<BlockPos, LivingEntity> others;

    /** 感知结果按距离排序。最近一只可达时不建表、不再遍历剩余动物。 */
    public boolean reachableFirst(EntityMaid maid, LivingEntity animal) {
        if (others == null) {
            if (maid.canPathReach(animal)) return true;
            others = new HashMap<>(4);
        } else {
            others.putIfAbsent(animal.blockPosition(), animal);
        }
        return false;
    }

    /** 围栏对面的整群动物共用一次多目标搜索，不能按每只动物各跑一次寻路。 */
    @Nullable
    public LivingEntity alternative(EntityMaid maid) {
        if (others == null || others.isEmpty()) return null;
        var path = maid.getNavigation().createPath(others.keySet(), 0);
        if (path == null || !path.canReach()) return null;
        var target = others.get(path.getTarget());
        return target != null && target.isAlive() && target.level() == maid.level()
                && target.blockPosition().equals(path.getTarget()) && maid.isWithinHome(target.blockPosition()) ? target : null;
    }
}
