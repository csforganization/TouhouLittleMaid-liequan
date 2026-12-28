package com.github.tartaricacid.touhoulittlemaid.api.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.behavior.StartAttacking;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.Optional;
import java.util.function.Predicate;

public interface IRangedAttackTask extends IAttackTask {
    /**
     * 可见性校验工具，来自于 Sensor
     */
    TargetingConditions TARGET_CONDITIONS = TargetingConditions.forCombat();

    /**
     * 寻找第一个可见目标，使用独立的方法，区别于 IAttackTask
     *
     * @param maid 女仆
     * @return 第一个可视对象
     */
    static Optional<? extends LivingEntity> findFirstValidAttackTarget(EntityMaid maid) {
        return findFirst(maid, target -> maid.canAttack(target) && maid.canSee(target));
    }

    static BehaviorControl<EntityMaid> startAttacking(Predicate<EntityMaid> equipped) {
        return StartAttacking.create((level, maid) -> maid.getCombatManager().canSearchRangedTarget() && equipped.test(maid),
                (level, maid) -> {
                    var target = findFirstCombatTarget(maid);
                    if (target.isEmpty()) maid.getCombatManager().retryRangedSearch(level.getGameTime());
                    else maid.getCombatManager().wakeRangedSearch();
                    return target;
                });
    }

    // 内置远程任务的 canSee 使用原版 forCombat，它已经检查了 canAttack、同盟、隐身、距离和视线。
    // 自定义远程任务仍可使用上面的通用入口。
    static Optional<? extends LivingEntity> findFirstCombatTarget(EntityMaid maid) {
        if (!(maid.getTask() instanceof IRangedAttackTask task)) return Optional.empty();
        return findFirst(maid, target -> task.canSee(maid, target));
    }

    private static Optional<? extends LivingEntity> findFirst(EntityMaid maid, Predicate<LivingEntity> valid) {
        // 先检查攻击女仆的对象
        LivingEntity lastAttacker = maid.getLastHurtByMob();
        if (lastAttacker != null && valid.test(lastAttacker)) {
            return Optional.of(lastAttacker);
        }
        // 再检查记忆中的可见对象
        var memory = maid.getBrain().getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES);
        if (memory.isEmpty()) {
            return Optional.empty();
        }
        // 改回 for 循环，避免 stream 带来的额外开销
        var entities = memory.get();
        for (int i = 0; i < entities.size(); i++) {
            var e = entities.get(i);
            if (e != lastAttacker && valid.test(e)) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }

    /**
     * 依据配置文件和 TargetingConditions 来检验攻击目标是否符合条件
     *
     * @param maid        女仆
     * @param target      女仆将要攻击的对象
     * @param configRange 相关距离的配置文件
     * @return 能够攻击
     */
    static boolean targetConditionsTest(EntityMaid maid, LivingEntity target, ModConfigSpec.IntValue configRange) {
        return targetConditionsTest(maid, target, configRange.get());
    }

    static boolean targetConditionsTest(EntityMaid maid, LivingEntity target, int range) {
        TARGET_CONDITIONS.range(range);
        if (maid.level() instanceof ServerLevel serverLevel) {
            return TARGET_CONDITIONS.test(serverLevel, maid, target);
        }
        return false;
    }

    /**
     * 执行射击动作
     *
     * @param shooter        射击者
     * @param target         射击目标
     * @param distanceFactor 距离因素，即弓箭的蓄力值
     */
    void performRangedAttack(EntityMaid shooter, LivingEntity target, float distanceFactor);

    /**
     * 女仆是否能看到敌人
     * <p>
     * 因为原版默认的攻击识别范围是固定死的 16 格，但是一些远程武器我们希望获得超视距打击
     * 通过修改此处来获得更远的攻击距离
     *
     * @param maid   女仆
     * @param target 攻击目标
     * @return 是否在可视范围内
     */
    default boolean canSee(EntityMaid maid, LivingEntity target) {
        return BehaviorUtils.canSee(maid, target);
    }
}
