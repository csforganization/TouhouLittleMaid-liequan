package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import cn.sh1rocu.touhoulittlemaid.util.enchant.EnchantmentUtil;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidAttackEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidDamageEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidHurtEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidHurtTarget;
import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.api.task.IRangedAttackTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidUseShieldTask;
import com.github.tartaricacid.touhoulittlemaid.init.InitAttribute;
import com.github.tartaricacid.touhoulittlemaid.util.functional.TriFunction;
import com.github.tartaricacid.touhoulittlemaid.util.functional.TriPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.stats.Stats;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.BlocksAttacks;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import org.apache.commons.lang3.mutable.MutableFloat;

import javax.annotation.Nullable;
import java.util.List;
import java.util.function.BiPredicate;

@MaidManagerDef(alias = "combatManager", exposeView = true)
public class MaidCombatManager {
    private final EntityMaid maid;
    private final ItemCooldowns cooldowns;
    // 只记射线曾经穿过的格子。是否仍为完整碰撞箱必须按本刻的上下文重新判断。
    private record Obstacle(Vec3 from, Vec3 to, BlockPos pos, boolean crossesCube) {}
    private static final int SIGHT_SLOTS = 32;
    private Obstacle[] obstacles;
    private BlockPos lastSearch;
    private long retrySearch;

    // 只延迟空手而归的整群扫描。受击、新一轮感知或移格立即唤醒，已有目标的校验和射击不经过这里。
    public boolean canSearchRangedTarget() {
        if (maid.getLastHurtByMob() != null) return true;
        return (lastSearch == null || maid.level().getGameTime() >= retrySearch || !lastSearch.equals(maid.blockPosition()))
                && maid.getBrain().hasMemoryValue(MemoryModuleType.NEAREST_LIVING_ENTITIES);
    }

    public void retryRangedSearch(long time) {
        lastSearch = maid.blockPosition();
        retrySearch = time + 4 - Math.floorMod(time + maid.getId(), 4);
    }

    public void wakeRangedSearch() {
        lastSearch = null;
    }

    @Nullable
    private Behavior<EntityMaid> combatUseTask;
    // 骑乘和步行各有一套射击行为。两箭之间手已空闲，但瞄准和冷却仍归同一个行为。
    @Nullable
    private Behavior<EntityMaid> aimingTask;
    private ItemStack drawnWeapon = ItemStack.EMPTY;
    private int passiveUseShieldTick = 0;

    public MaidCombatManager(EntityMaid maid) {
        this.maid = maid;
        this.cooldowns = new ItemCooldowns();
    }

    private static boolean sameEyePosition(Entity entity, Vec3 previous) {
        var eye = entity.getEyePosition();
        return previous.x == eye.x && previous.y == eye.y && previous.z == eye.z;
    }

    boolean hasRangedSight(ServerLevel level, Entity target) {
        if (target.level() != level) return false;
        int slot = target.getId() & (SIGHT_SLOTS - 1);
        Obstacle previous = obstacles == null ? null : obstacles[slot];
        // 仅在两端眼位均未变化时复用已验证过的线段。碰撞上下文仍按当刻的装备、姿态等重新创建。
        if (previous != null && sameEyePosition(maid, previous.from) && sameEyePosition(target, previous.to)) {
            var pos = previous.pos;
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null) {
                var state = chunk.getBlockState(pos);
                var shape = ClipContext.Block.COLLIDER.get(state, level, pos, CollisionContext.of(maid));
                // 只对原版完整立方体单例复用交点。台阶、门、活动方块等仍逐次求交。
                boolean cube = shape == Shapes.block();
                if (cube && previous.crossesCube) return false;
                if (level.clipWithInteractionOverride(previous.from, previous.to, pos, shape, state) != null) {
                    if (cube) obstacles[slot] = new Obstacle(previous.from, previous.to, pos, true);
                    return false;
                }
            }
        }
        Vec3 from = maid.getEyePosition();
        Vec3 to = target.getEyePosition();
        if (to.distanceTo(from) > 128) return false;
        var hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, maid));
        if (hit.getType() == HitResult.Type.MISS) {
            if (previous != null) obstacles[slot] = null;
            return true;
        }
        if (obstacles == null) obstacles = new Obstacle[SIGHT_SLOTS];
        obstacles[slot] = new Obstacle(from, to, hit.getBlockPos().immutable(), false);
        return false;
    }

    public ItemCooldowns cooldowns() {
        return cooldowns;
    }

    void tick() {
        Profiler.get().push("maidCooldowns");
        this.cooldowns.tick();
        Profiler.get().pop();
    }

    void aiStep() {
        if (passiveUseShieldTick > 0 && --passiveUseShieldTick == 0) {
            maid.stopUsingItem();
        }
    }

    private boolean tryRaiseShield() {
        if (maid.isUsingItem() || !canUseShield()) {
            return false;
        }
        maid.startUsingItem(InteractionHand.OFF_HAND);
        return maid.isUsingItem() && maid.getUsedItemHand() == InteractionHand.OFF_HAND && maid.isBlocking();
    }

    public void startShieldUse(MaidUseShieldTask task) {
        if (tryRaiseShield()) {
            combatUseTask = task;
        }
    }

    public boolean ownsShieldUse(MaidUseShieldTask task) {
        return combatUseTask == task;
    }

    // 原版的使用时长属于当前动作。同种武器换了一把也不能继承上一把的蓄力。
    public boolean canUseWeapon(Behavior<EntityMaid> task) {
        if (aimingTask != null && aimingTask != task) {
            return false;
        }
        return !maid.isUsingItem() || (combatUseTask == task && maid.getUsedItemHand() == InteractionHand.MAIN_HAND
                && drawnWeapon == maid.getMainHandItem() && drawnWeapon == maid.getUseItem());
    }

    public void startAiming(Behavior<EntityMaid> task) {
        aimingTask = task;
        maid.setSwingingArms(true);
    }

    public boolean startWeaponUse(Behavior<EntityMaid> task) {
        if (maid.isUsingItem()) {
            return false;
        }
        maid.startUsingItem(InteractionHand.MAIN_HAND);
        if (!maid.isUsingItem() || maid.getUsedItemHand() != InteractionHand.MAIN_HAND) {
            return false;
        }
        combatUseTask = task;
        drawnWeapon = maid.getUseItem();
        return true;
    }

    public void stopWeaponUse(Behavior<EntityMaid> task) {
        if (aimingTask == task) {
            aimingTask = null;
            maid.setSwingingArms(false);
        }
        if (combatUseTask == task) {
            maid.stopUsingItem();
        }
    }

    void resetCombatUse() {
        // 手和物品都相同也可能已是下一次使用，不能让旧任务或倒计时取消它。
        combatUseTask = null;
        drawnWeapon = ItemStack.EMPTY;
        passiveUseShieldTick = 0;
    }

    boolean isWithinMeleeAttackRange(LivingEntity target) {
        int favorability = maid.getFavorability();
        int attackPlusDistance = maid.getFavorabilityManager().getAttackDistancePlusByPoint(favorability);
        double attackDistance = maid.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE) + attackPlusDistance;
        return maid.distanceTo(target) < attackDistance;
    }

    boolean doHurtTarget(ServerLevel level, Entity target, BiPredicate<ServerLevel, Entity> superHurtTarget) {
        MaidHurtTarget.Pre event = new MaidHurtTarget.Pre(maid, target);
        MaidHurtTarget.PRE.invoker().onPre(event);
        if (event.isCanceled()) {
            return true;
        }

        // 调用饰品的攻击
        maid.getMaidBauble().fireEvent((b, s) -> {
            b.onMeleeAttack(maid, s, target);
            return false;
        });

        // 命中回调中可能换手，结算的是发起这次攻击的武器。
        ItemStack weapon = maid.getWeaponItem();
        boolean result = superHurtTarget.test(level, target);
        if (result) {
            // 尝试使用横扫之刃
            this.doSweepHurt(target);
            // 26.2 的 Mob 已调用 ItemStack.hurtEnemy；仅补后处理，由物品栈按 WEAPON 组件扣耐久。
            if (target instanceof LivingEntity livingEntity) {
                weapon.postHurtEnemy(livingEntity, maid);
            }
        }

        MaidHurtTarget.Post postEvent = new MaidHurtTarget.Post(maid, target, result);
        MaidHurtTarget.POST.invoker().onPost(postEvent);

        // 部分 task 有额外伤害
        if (maid.getTask() instanceof IAttackTask attackTask && attackTask.hasExtraAttack(maid, target)) {
            boolean extraResult = attackTask.doExtraAttack(maid, target);
            return result && extraResult;
        }
        return result;
    }

    boolean hurtServer(ServerLevel level, DamageSource source, float amount,
                       TriPredicate<ServerLevel, DamageSource, Float> superHurtServer
    ) {
        var event = new MaidAttackEvent(maid, source, amount);
        MaidAttackEvent.CALLBACK.invoker().post(event);
        if (event.isCanceled()) {
            return false;
        }
        if (source.getEntity() instanceof Player player && maid.isAlliedTo(player)) {
            // 主人和同 Team 玩家对自己女仆的伤害数值为 1/5，最大为 2
            amount = Mth.clamp(amount / 5, 0, 2);
            return superHurtServer.test(level, source, amount);
        }
        // 使用盾牌
        if (source.is(DamageTypeTags.IS_PROJECTILE)) {
            AttributeInstance attribute = maid.getAttribute(InitAttribute.MAID_PASSIVE_USE_SHIELD_TICK);
            int duration = attribute == null ? 100 : (int) attribute.getValue();
            if (duration > 0 && tryRaiseShield()) {
                passiveUseShieldTick = duration;
            }
        }
        return superHurtServer.test(level, source, amount);
    }

    ItemStack getProjectile(ItemStack weaponStack) {
        // 烟花只检查副手：优先检查副手有没有烟花
        if (maid.getOffhandItem().getItem() instanceof FireworkRocketItem) {
            return maid.getOffhandItem();
        }
        if (!(maid.getMainHandItem().getItem() instanceof ProjectileWeaponItem weaponItem)) {
            return ItemStack.EMPTY;
        }
        return WorkInventory.peek(maid, maid.getAvailableInv(true), weaponItem.getAllSupportedProjectiles());
    }

    public boolean consumeProjectile(ItemStack ammo, int amount) {
        // 装填和扣除必须验证同一物品及其组件，不能补取另一种弹药。
        return !WorkInventory.exact(maid, maid.getAvailableInv(true), ammo, amount, null).isEmpty();
    }

    void performRangedAttack(LivingEntity target, float distanceFactor) {
        IMaidTask maidTask = maid.getTask();
        if (maidTask instanceof IRangedAttackTask rangedAttackTask) {
            // 调用饰品的攻击
            maid.getMaidBauble().fireEvent((b, s) -> {
                b.onRangedAttack(maid, s, rangedAttackTask);
                return false;
            });
            rangedAttackTask.performRangedAttack(maid, target, distanceFactor);
        }
    }

    boolean canUseShield() {
        ItemStack offhandItem = maid.getOffhandItem();
        return offhandItem.has(DataComponents.BLOCKS_ATTACKS)
                && !cooldowns.isOnCooldown(offhandItem.getItem().getDefaultInstance());
    }

    @Nullable
    ItemStack getItemBlockingWith() {
        if (!maid.getUseItem().isEmpty()) {
            BlocksAttacks blocksAttacks = maid.getUseItem().get(DataComponents.BLOCKS_ATTACKS);
            if (blocksAttacks != null) {
                return maid.getUseItem();
            }
        }
        return null;
    }

    float applyItemBlocking(ServerLevel level, DamageSource source, float damage,
                            TriFunction<ServerLevel, DamageSource, Float, Float> superMethod
    ) {
        boolean shouldPredicateBlockItemBreaking = maid.isBlocking();
        InteractionHand interactionhand = maid.getUsedItemHand();
        float v = superMethod.apply(level, source, damage);
        if (shouldPredicateBlockItemBreaking && maid.getUseItem().isEmpty()) {
            if (interactionhand == InteractionHand.MAIN_HAND) {
                maid.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            } else {
                maid.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            }
            maid.setUseItem(ItemStack.EMPTY);
        }
        return v;
    }

    /**
     * 重新复写父类方法，添加上自己的 Event
     */
    @SuppressWarnings("UnstableApiUsage")
    void actuallyHurt(ServerLevel level, DamageSource damageSrc, float damageAmount) {
        if (maid.isInvulnerableTo(level, damageSrc)) {
            return;
        }

        // 与 Forge 的 LivingHurtEvent 一致：护甲减伤本身就会消耗耐久，取消必须更早生效。
        MaidHurtEvent hurt = new MaidHurtEvent(maid, damageSrc, damageAmount);
        MaidHurtEvent.CALLBACK.invoker().post(hurt);
        if (hurt.isCanceled() || hurt.getAmount() <= 0) {
            return;
        }

        float afterArmor = maid.getDamageAfterArmorAbsorb(damageSrc, hurt.getAmount());
        float afterMagic = maid.getDamageAfterMagicAbsorb(damageSrc, afterArmor);
        float remaining = Math.max(afterMagic - maid.getAbsorptionAmount(), 0.0F);
        float absorbed = afterMagic - remaining;
        maid.setAbsorptionAmount(maid.getAbsorptionAmount() - absorbed);
        if (absorbed > 0 && absorbed < Float.MAX_VALUE / 10 && damageSrc.getEntity() instanceof ServerPlayer player) {
            player.awardStat(Stats.DAMAGE_DEALT_ABSORBED, Math.round(absorbed * 10));
        }

        // 吸收后归零不同于提前取消；饰品仍先于 MaidDamageEvent 收到回调。
        MutableFloat damage = new MutableFloat(remaining);
        boolean baubleCancel = maid.getMaidBauble().fireEvent((b, s) -> b.onInjured(maid, s, damageSrc, damage));
        if (baubleCancel || damage.floatValue() <= 0) {
            return;
        }

        MaidDamageEvent event = new MaidDamageEvent(maid, damageSrc, damage.floatValue());
        MaidDamageEvent.CALLBACK.invoker().post(event);
        float finalDamage = event.getAmount();
        if (!event.isCanceled() && finalDamage != 0) {
            maid.getCombatTracker().recordDamage(damageSrc, finalDamage);
            maid.setHealth(maid.getHealth() - finalDamage);
            maid.setAbsorptionAmount(maid.getAbsorptionAmount() - finalDamage);
            maid.gameEvent(GameEvent.ENTITY_DAMAGE);
        }
        // Fabric 在 LivingEntity.hurtServer 返回前统一发送 AFTER_DAMAGE。
    }

    private void doSweepHurt(Entity target) {
        ItemStack mainhandItem = maid.getItemInHand(InteractionHand.MAIN_HAND);
//        boolean canSweep = mainhandItem.canPerformAction(ItemAbilities.SWORD_SWEEP);
        boolean canSweep = EnchantmentUtil.canEnchant(mainhandItem, Enchantments.SWEEPING_EDGE, maid.level().registryAccess());
        float sweepingDamageRatio = (float) maid.getAttributes().getValue(Attributes.SWEEPING_DAMAGE_RATIO);
        if (canSweep && sweepingDamageRatio > 0) {
            float baseDamage = (float) maid.getAttributeValue(Attributes.ATTACK_DAMAGE);
            float sweepDamage = 1.0f + sweepingDamageRatio * baseDamage;
            AABB sweepRange = maid.getFavorabilityManager().getSweepRange(target, maid.getFavorability());
            List<LivingEntity> hurtEntities = maid.level.getEntitiesOfClass(LivingEntity.class, sweepRange);
            for (LivingEntity entity : hurtEntities) {
                if (entity != maid && entity != target && !maid.isAlliedTo(entity) && maid.canAttack(entity) && maid.wantsToAttack(entity, maid.getOwner())) {
                    float posX = Mth.sin(maid.getYRot() * ((float) Math.PI / 180F));
                    float posY = -Mth.cos(maid.getYRot() * ((float) Math.PI / 180F));
                    DamageSource damageSource = maid.damageSources().mobAttack(maid);
                    entity.knockback(0.4, posX, posY,damageSource,sweepDamage);
                    entity.hurt(damageSource, sweepDamage);
                }
            }
            maid.level.playSound(null, maid.getX(), maid.getY(), maid.getZ(), SoundEvents.PLAYER_ATTACK_SWEEP, maid.getSoundSource(), 1, 1);
            maid.getParticleManager().spawnSweepAttackParticle();
        }
    }

    interface View {
        MaidCombatManager getCombatManager();

        default boolean canUseShield() {
            return this.getCombatManager().canUseShield();
        }
    }
}
