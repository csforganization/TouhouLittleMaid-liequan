package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;

import javax.annotation.Nullable;
import java.util.Map;

/** 只索引不可变的前置条件。记忆的实时值和检查顺序与 Behavior 一致。 */
public abstract class MaidBehavior extends Behavior<EntityMaid> {
    private static final boolean LITHIUM = FabricLoader.getInstance().isModLoaded("lithium");

    @Nullable
    private final ImmutableList<Map.Entry<MemoryModuleType<?>, MemoryStatus>> requirements;

    protected MaidBehavior(Map<MemoryModuleType<?>, MemoryStatus> conditions) {
        this(conditions, DEFAULT_DURATION);
    }

    protected MaidBehavior(Map<MemoryModuleType<?>, MemoryStatus> conditions, int duration) {
        this(conditions, duration, duration);
    }

    protected MaidBehavior(Map<MemoryModuleType<?>, MemoryStatus> conditions, int minDuration, int maxDuration) {
        super(conditions, minDuration, maxDuration);
        // Lithium 自己跟踪记忆变化。外部任务传入的可变 Map 也需要保持原版行为。
        requirements = !LITHIUM && entryCondition instanceof ImmutableMap<MemoryModuleType<?>, MemoryStatus> map
                ? map.entrySet().asList() : null;
    }

    @Override
    protected boolean hasRequiredMemories(EntityMaid maid) {
        if (requirements == null) return super.hasRequiredMemories(maid);
        var brain = maid.getBrain();
        for (int i = 0; i < requirements.size(); i++) {
            var entry = requirements.get(i);
            if (!brain.checkMemory(entry.getKey(), entry.getValue())) return false;
        }
        return true;
    }
}
