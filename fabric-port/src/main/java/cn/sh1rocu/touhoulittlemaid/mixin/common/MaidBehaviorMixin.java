package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidBehaviorPlan;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.schedule.Activity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.Set;

@Mixin(Brain.class)
public abstract class MaidBehaviorMixin<E extends LivingEntity> {
    @Shadow @Final private Map<Integer, Map<Activity, Set<BehaviorControl<? super E>>>> availableBehaviorsByPriority;
    @Unique private MaidBehaviorPlan<E> tlm$plan;

    @Inject(method = {"addActivity", "removeAllBehaviors"}, at = @At("HEAD"))
    private void tlm$invalidate(CallbackInfo ci) {
        tlm$plan = null;
    }

    @WrapWithCondition(method = "tick", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/ai/Brain;startEachNonRunningBehavior(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;)V"))
    private boolean tlm$start(Brain<E> brain, ServerLevel level, E entity) {
        if (!(entity instanceof EntityMaid)) return true;
        if (tlm$plan == null) tlm$plan = new MaidBehaviorPlan<>(availableBehaviorsByPriority);
        tlm$plan.start(level, entity, brain.getActiveActivities());
        return false;
    }

    @WrapWithCondition(method = "tick", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/ai/Brain;tickEachRunningBehavior(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;)V"))
    private boolean tlm$tick(Brain<E> brain, ServerLevel level, E entity) {
        return tlm$plan == null || !(entity instanceof EntityMaid) || !tlm$plan.tickRunning(level, entity);
    }
}
