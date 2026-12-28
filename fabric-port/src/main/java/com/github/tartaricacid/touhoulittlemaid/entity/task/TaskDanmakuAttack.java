package com.github.tartaricacid.touhoulittlemaid.entity.task;

import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.api.task.IRangedAttackTask;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidAttackStrafingTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidRangedWalkToTarget;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidShootTargetTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.DanmakuShoot;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.github.tartaricacid.touhoulittlemaid.item.ItemGohei;
import com.github.tartaricacid.touhoulittlemaid.util.SoundUtil;
import com.google.common.collect.Lists;
import com.mojang.datafixers.util.Pair;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.StopAttackingIfTargetInvalid;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

import static com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys.getEnchantmentLevel;

public class TaskDanmakuAttack implements IRangedAttackTask {
    public static final Identifier UID = IdentifierUtil.modLoc("danmaku_attack");

    @Override
    public Identifier getUid() {
        return UID;
    }

    @Override
    public ItemStack getIcon() {
        return InitItems.HAKUREI_GOHEI.getDefaultInstance();
    }

    @Nullable
    @Override
    public SoundEvent getAmbientSound(EntityMaid maid) {
        return SoundUtil.attackSound(maid, InitSounds.MAID_DANMAKU_ATTACK, 0.5f);
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createBrainTasks(EntityMaid maid) {
        BehaviorControl<EntityMaid> supplementedTask = IRangedAttackTask.startAttacking(e -> hasGohei(e));
        BehaviorControl<EntityMaid> findTargetTask = StopAttackingIfTargetInvalid.create((level, target) -> !hasGohei(maid) || farAway(target, maid));
        BehaviorControl<EntityMaid> moveToTargetTask = MaidRangedWalkToTarget.create(0.6f);
        BehaviorControl<EntityMaid> maidAttackStrafingTask = new MaidAttackStrafingTask();
        BehaviorControl<EntityMaid> shootTargetTask = new MaidShootTargetTask();

        return Lists.newArrayList(
                Pair.of(5, supplementedTask),
                Pair.of(5, findTargetTask),
                Pair.of(5, moveToTargetTask),
                Pair.of(5, maidAttackStrafingTask),
                Pair.of(5, shootTargetTask)
        );
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createRideBrainTasks(EntityMaid maid) {
        BehaviorControl<EntityMaid> supplementedTask = IRangedAttackTask.startAttacking(e -> hasGohei(e));
        BehaviorControl<EntityMaid> findTargetTask = StopAttackingIfTargetInvalid.create((level, target) -> !hasGohei(maid) || farAway(target, maid));
        BehaviorControl<EntityMaid> shootTargetTask = new MaidShootTargetTask();

        return Lists.newArrayList(
                Pair.of(5, supplementedTask),
                Pair.of(5, findTargetTask),
                Pair.of(5, shootTargetTask)
        );
    }

    @Override
    public boolean canSee(EntityMaid maid, LivingEntity target) {
        return IRangedAttackTask.targetConditionsTest(maid, target, ServerConfig.maidGoheiRange());
    }

    @Override
    public AABB searchDimension(EntityMaid maid) {
        if (hasGohei(maid)) {
            float searchRange = this.searchRadius(maid);
            if (maid.hasHome()) {
                return new AABB(maid.getHomePosition()).inflate(searchRange);
            } else {
                return maid.getBoundingBox().inflate(searchRange);
            }
        }
        return IRangedAttackTask.super.searchDimension(maid);
    }

    @Override
    public float searchRadius(EntityMaid maid) {
        return ServerConfig.maidGoheiRange();
    }

    private enum Pattern { BASE, SMALL, LARGE }

    private Pattern pattern(EntityMaid shooter, LivingEntity target, List<LivingEntity> nearby) {
        int small = MaidGoheiConfig.SMALL_AT.get();
        // 处理服主直接修改 TOML 后两档门槛颠倒的情况。面板提交另有整批校验。
        int large = Math.max(small + 1, MaidGoheiConfig.LARGE_AT.get());
        int count = 0;
        for (var other : nearby) {
            // 走本任务的可见性判断，保留联动的筛选。内置任务的 forCombat 已检查 canAttack。
            if (other.getType() != target.getType() || !canSee(shooter, other)) continue;
            if (++count == large) return Pattern.LARGE;
        }
        return count >= small ? Pattern.SMALL : Pattern.BASE;
    }

    @Override
    public void performRangedAttack(EntityMaid shooter, LivingEntity target, float distanceFactor) {
        ItemStack weapon = shooter.getMainHandItem();
        if (!ItemGohei.isGohei(weapon)) return;
        Pattern pattern = Pattern.BASE;
        if (MaidGoheiConfig.GROUP_FIRE.get()) {
            var nearby = shooter.getBrain().getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES).orElse(null);
            if (nearby == null) return;
            pattern = pattern(shooter, target, nearby);
        }
        RegistryAccess access = shooter.level().registryAccess();
        boolean enchanted = weapon.isEnchanted();
        int extra = enchanted && pattern == Pattern.BASE && getEnchantmentLevel(access, Enchantments.MULTISHOT, weapon) > 0
                ? MaidGoheiConfig.MULTISHOT.get() : 0;
        int count = switch (pattern) {
            case BASE -> MaidGoheiConfig.baseCount(MaidGoheiConfig.BULLETS.get(), extra);
            case SMALL -> MaidGoheiConfig.SMALL_BULLETS.get();
            case LARGE -> MaidGoheiConfig.LARGE_BULLETS.get();
        };
        // 更改发数不会误切弹型。将大群改为 3 发也不会套用多重射击的伤害或散布。
        float damage = ServerConfig.MAID_GOHEI_DAMAGE.get().floatValue();
        if (damage < 0) {
            AttributeInstance attack = shooter.getAttribute(Attributes.ATTACK_DAMAGE);
            float attackValue = attack == null ? 2.0f : (float) attack.getBaseValue();
            float bonus = pattern == Pattern.LARGE ? 1.5f : pattern == Pattern.SMALL || extra > 0 ? 1.2f : 1.0f;
            damage = attackValue * (distanceFactor + bonus);
        }
        float scale = extra > 0 ? MaidGoheiConfig.MULTISHOT_DAMAGE.get().floatValue() : 1;
        int speedy = enchanted ? getEnchantmentLevel(access, EnchantmentKeys.SPEEDY, weapon) : 0;
        boolean ender = enchanted && MaidGoheiConfig.ENDERS_ENDER.get()
                && getEnchantmentLevel(access, EnchantmentKeys.ENDERS_ENDER, weapon) > 0;
        float distance = shooter.distanceTo(target);
        float speed = 0.3f * (distanceFactor + 1);
        if (speedy > 0) speed *= speedy * MaidGoheiConfig.SPEEDY.get().floatValue() + 1;
        speed = (speed + Mth.clamp(distance / 40f - 0.4f, 0, 2.4f)) * MaidGoheiConfig.SPEED.get().floatValue();
        float inaccuracy = (1 - Mth.clamp(distance / 100f, 0, 0.8f)) * MaidGoheiConfig.INACCURACY.get().floatValue();

        var shot = DanmakuShoot.create().setWorld(shooter.level()).setThrower(shooter)
                .setTarget(target).setRandomColor().setRandomType()
                .setDamage(damage * scale).setMagicDamage(ServerConfig.MAID_GOHEI_MAGIC_DAMAGE.get().floatValue() * scale)
                .setGravity(0).setVelocity(speed).setHurtEnderman(ender)
                .setInaccuracy(extra > 0 ? inaccuracy : inaccuracy / 5).setLifetime(MaidGoheiConfig.LIFETIME.get());
        int impeding = enchanted ? getEnchantmentLevel(access, EnchantmentKeys.IMPEDING, weapon) : 0;
        if (impeding > 0) {
            int duration = MaidGoheiConfig.slowTicks(impeding, MaidGoheiConfig.IMPEDING_BASE.get(), MaidGoheiConfig.IMPEDING_TICKS.get());
            int slow = MaidGoheiConfig.slowLevel(impeding, MaidGoheiConfig.IMPEDING_LEVEL.get());
            shot.setImpeding(slow - 1, duration);
        }
        if (count == 1) {
            shot.aimedShot();
        } else {
            double angle = switch (pattern) {
                case BASE -> MaidGoheiConfig.SINGLE_ANGLE.get();
                case SMALL -> MaidGoheiConfig.SMALL_ANGLE.get();
                case LARGE -> MaidGoheiConfig.LARGE_ANGLE.get();
            };
            shot.setFanNum(count).setYawTotal(Math.toRadians(angle)).fanShapedShot();
        }
        weapon.hurtAndBreak(1, shooter, EquipmentSlot.MAINHAND);
    }

    @Override
    public boolean isWeapon(EntityMaid maid, ItemStack stack) {
        return ItemGohei.isGohei(stack);
    }

    @Override
    public List<Pair<String, Predicate<EntityMaid>>> getConditionDescription(EntityMaid maid) {
        return Collections.singletonList(Pair.of("has_gohei", this::hasGohei));
    }

    private boolean hasGohei(EntityMaid maid) {
        return ItemGohei.isGohei(maid.getMainHandItem());
    }

    private boolean farAway(LivingEntity target, EntityMaid maid) {
        return maid.distanceTo(target) > this.searchRadius(maid);
    }

    @Override
    public String getMaidActionSummary() {
        return "Use gohei to fire danmaku attack entities";
    }
}
