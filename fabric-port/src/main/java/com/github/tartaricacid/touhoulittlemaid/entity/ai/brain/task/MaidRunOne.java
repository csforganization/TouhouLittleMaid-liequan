package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntitySit;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.datafixers.util.Pair;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.RunOne;

import java.util.List;
import java.util.function.Predicate;

public class MaidRunOne extends RunOne<EntityMaid> {
    private final Predicate<EntityMaid> enableCondition;

    public MaidRunOne(List<Pair<? extends BehaviorControl<? super EntityMaid>, Integer>> entryCondition, Predicate<EntityMaid> enableCondition) {
        super(entryCondition);
        this.enableCondition = enableCondition;
    }

    public MaidRunOne(List<Pair<? extends BehaviorControl<? super EntityMaid>, Integer>> entryCondition) {
        this(entryCondition, maid -> true);
    }

    /** 只由女仆自己的调度器调用，按本轮洗牌后的顺序遍历，保留原版启动和停止逻辑。 */
    public void tickSelected(ServerLevel level, EntityMaid maid, long time) {
        var entries = behaviors.entries;
        for (int i = 0; i < entries.size(); i++) {
            var behavior = entries.get(i).getData();
            if (behavior.getStatus() == Behavior.Status.RUNNING) behavior.tickOrStop(level, maid, time);
        }
        // 子行为能停止或启动另一个子行为，检查最终状态才能决定是否退出。
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).getData().getStatus() == Behavior.Status.RUNNING) return;
        }
        doStop(level, maid, time);
    }

    @Override
    public boolean tryStart(ServerLevel pLevel, EntityMaid maid, long pGameTime) {
        if (!enableCondition.test(maid)) {
            return false;
        }
        return !maid.isBegging() && !maid.isSleeping() && !(maid.getVehicle() instanceof EntitySit) && super.tryStart(pLevel, maid, pGameTime);
    }
}