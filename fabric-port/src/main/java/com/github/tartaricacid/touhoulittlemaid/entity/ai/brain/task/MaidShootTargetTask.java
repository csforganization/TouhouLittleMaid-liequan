package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.api.task.IRangedAttackTask;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskDanmakuAttack;
import com.github.tartaricacid.touhoulittlemaid.init.InitAttribute;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.enchantment.Enchantments;

import java.math.BigDecimal;
import java.util.Optional;

import static com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys.getEnchantmentLevel;

public class MaidShootTargetTask extends Behavior<EntityMaid> {
    private int attackTime = -1;
    private int seeTime;
    private int goheiCharge;
    private FractionalDraw fractional;

    /** 仅非整数蓄力需要此状态，跟随当前射击行为，不建立全服实体表。 */
    private static final class FractionalDraw {
        final int base, level, whole;
        final double reduction;
        final BigDecimal fraction;
        BigDecimal credit = BigDecimal.ZERO;

        FractionalDraw(int base, double reduction, int level) {
            this.base = base;
            this.reduction = reduction;
            this.level = level;
            var interval = MaidGoheiConfig.interval(base, reduction, level);
            whole = interval.intValue() - MaidGoheiConfig.DEFAULT_COOLDOWN;
            fraction = interval.remainder(BigDecimal.ONE);
        }

        int next() {
            credit = credit.subtract(fraction);
            if (credit.signum() >= 0) return whole;
            credit = credit.add(BigDecimal.ONE);
            return whole + 1;
        }
    }

    private int drawTicks(int level) {
        int base = MaidGoheiConfig.INTERVAL.get();
        double reduction = level == 0 ? 0 : MaidGoheiConfig.QUICK_CHARGE.get();
        double saved = level * reduction;
        if (saved == (int) saved || saved >= base - MaidGoheiConfig.DEFAULT_COOLDOWN - 1) {
            fractional = null;
            return Math.max(1, base - MaidGoheiConfig.DEFAULT_COOLDOWN - (int) saved);
        }
        if (fractional == null || fractional.base != base || fractional.reduction != reduction || fractional.level != level) {
            fractional = new FractionalDraw(base, reduction, level);
        }
        return fractional.next();
    }

    public MaidShootTargetTask() {
        super(ImmutableMap.of(MemoryModuleType.LOOK_TARGET, MemoryStatus.REGISTERED,
                MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_PRESENT), 1200);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        Optional<LivingEntity> memory = owner.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET);
        if (memory.isPresent()) {
            LivingEntity target = memory.get();
            return owner.getMainHandItem().getItem() instanceof ProjectileWeaponItem
                    && owner.getTask() instanceof IRangedAttackTask task && task.isWeapon(owner, owner.getMainHandItem())
                    && owner.getCombatManager().canUseWeapon(this)
                    && owner.canSee(target);
        }
        return false;
    }

    @Override
    protected boolean canStillUse(ServerLevel worldIn, EntityMaid entityIn, long gameTimeIn) {
        return entityIn.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET) && this.checkExtraStartConditions(worldIn, entityIn);
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid entityIn, long gameTimeIn) {
        entityIn.getCombatManager().startAiming(this);
    }

    @Override
    protected void tick(ServerLevel worldIn, EntityMaid owner, long gameTime) {
        owner.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).ifPresent((target) -> {
            // 强行看见并朝向
            owner.getLookControl().setLookAt(target.getX(), target.getY(), target.getZ());
            boolean canSee = owner.canSee(target);
            boolean seeTimeMoreThanZero = this.seeTime > 0;

            // 如果两者不一致，重置看见时间
            if (canSee != seeTimeMoreThanZero) {
                this.seeTime = 0;
            }
            // 如果看见了对方，增加看见时间，否则减少
            if (canSee) {
                ++this.seeTime;
            } else {
                --this.seeTime;
            }

            // 如果实体手部处于激活状态
            if (owner.isUsingItem()) {
                // 如果看不见对方超时 60，重置激活状态
                if (!canSee && this.seeTime < -60) {
                    owner.stopUsingItem();
                } else if (canSee) {
                    // 否则开始进行远程攻击
                    int ticksUsingItem = owner.getTicksUsingItem();
                    // 御币每次起手只查一次附魔和配置。本轮已经拉起的武器沿用本轮时长。
                    int required = goheiCharge;
                    if (required == 0) {
                        var weapon = owner.getMainHandItem();
                        int level = getEnchantmentLevel(owner.level.registryAccess(), Enchantments.QUICK_CHARGE, weapon);
                        if (owner.getTask() instanceof TaskDanmakuAttack) {
                            required = goheiCharge = drawTicks(level);
                        } else {
                            required = 20 - level * 5;
                        }
                    }
                    if (ticksUsingItem >= required) {
                        owner.stopUsingItem();
                        int powerTime = Math.max(ticksUsingItem, 20);
                        owner.performRangedAttack(target, BowItem.getPowerForTime(powerTime));
                        // 依据属性调整攻击间隔
                        AttributeInstance attributeInstance = owner.getAttribute(InitAttribute.MAID_SHOOT_COOLDOWN);
                        if (attributeInstance != null) {
                            this.attackTime = (int) attributeInstance.getValue();
                        } else {
                            this.attackTime = 2;
                        }
                    }
                }
            } else if (--this.attackTime <= 0 && this.seeTime >= -60) {
                // 非激活状态，但是时长合适，开始激活手部
                goheiCharge = 0;
                owner.getCombatManager().startWeaponUse(this);
            }
        });
    }

    @Override
    protected void stop(ServerLevel worldIn, EntityMaid entityIn, long gameTimeIn) {
        this.seeTime = 0;
        this.attackTime = -1;
        goheiCharge = 0;
        fractional = null;
        entityIn.getCombatManager().stopWeaponUse(this);
    }
}
