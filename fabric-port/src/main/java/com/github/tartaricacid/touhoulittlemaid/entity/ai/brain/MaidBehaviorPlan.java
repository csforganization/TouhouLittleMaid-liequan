package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidRunOne;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.schedule.Activity;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

/** 只缓存行为的排列。行为可能在启动时切换活动，在运行时停止别的行为。 */
public final class MaidBehaviorPlan<E extends LivingEntity> {
    private record Group(Activity activity, int end) {}

    private final Group[] groups;
    private final BehaviorControl<? super E>[] ordered;
    private final BehaviorControl<? super E>[] running;
    private boolean ticking;

    @SuppressWarnings("unchecked")
    public MaidBehaviorPlan(Map<Integer, Map<Activity, Set<BehaviorControl<? super E>>>> priorities) {
        var groups = new ArrayList<Group>();
        var ordered = new ArrayList<BehaviorControl<? super E>>();
        for (var priority : priorities.values()) {
            for (var entry : priority.entrySet()) {
                ordered.addAll(entry.getValue());
                groups.add(new Group(entry.getKey(), ordered.size()));
            }
        }
        this.groups = groups.toArray(Group[]::new);
        this.ordered = ordered.toArray(BehaviorControl[]::new);
        this.running = (BehaviorControl<? super E>[]) new BehaviorControl<?>[ordered.size()];
    }

    public void start(ServerLevel level, E entity, Set<Activity> active) {
        long time = level.getGameTime();
        int first = 0;
        for (var group : groups) {
            // 与原版一样逐组读取本刻的活动集，不能在循环外快照。
            if (active.contains(group.activity)) {
                for (int j = first; j < group.end; j++) {
                    var behavior = ordered[j];
                    // Behavior 的 tryStart 和 tickOrStop 是 final。常规行为走专用入口，组合与自定义行为仍调用接口。
                    if (behavior instanceof Behavior<? super E> task) {
                        if (task.getStatus() == Behavior.Status.STOPPED) task.tryStart(level, entity, time);
                    } else if (behavior.getStatus() == Behavior.Status.STOPPED) {
                        behavior.tryStart(level, entity, time);
                    }
                }
            }
            first = group.end;
        }
    }

    public boolean tickRunning(ServerLevel level, E entity) {
        // 第三方行为重入时让原版取独立快照，不能清空外层正在使用的列表。
        if (ticking) return false;
        long time = level.getGameTime();
        ticking = true;
        try {
            int count = 0;
            for (var behavior : ordered) {
                var status = behavior instanceof Behavior<?> task ? task.getStatus() : behavior.getStatus();
                if (status == Behavior.Status.RUNNING) running[count++] = behavior;
            }
            for (int i = 0; i < count; i++) {
                var behavior = running[i];
                if (behavior instanceof Behavior<? super E> task) {
                    task.tickOrStop(level, entity, time);
                } else if (behavior.getClass() == MaidRunOne.class && entity instanceof EntityMaid maid) {
                    ((MaidRunOne) behavior).tickSelected(level, maid, time);
                } else {
                    behavior.tickOrStop(level, entity, time);
                }
            }
            return true;
        } finally {
            // running 只引用本表 ordered 中的行为，更新行为时两者一起替换。
            ticking = false;
        }
    }
}
