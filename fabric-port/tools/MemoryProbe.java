package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.entity.ai.IExtraMaidBrain;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.ExtraMaidBrainManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.datafixers.util.Pair;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;

import java.util.List;

/** A test-only, serializable memory slot. No behavior sets, restores or refreshes its value. */
public final class MemoryProbe implements ILittleMaid, IExtraMaidBrain {
    @Override
    public void addExtraMaidBrain(ExtraMaidBrainManager manager) {
        manager.addExtraMaidBrain(this);
    }

    @Override
    public List<MemoryModuleType<?>> getExtraMemoryTypes() {
        return List.of(MemoryModuleType.GOLEM_DETECTED_RECENTLY);
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> getCoreBehaviors() {
        System.out.println("TLM_TEST assembling core behaviors");
        return List.of();
    }
}
