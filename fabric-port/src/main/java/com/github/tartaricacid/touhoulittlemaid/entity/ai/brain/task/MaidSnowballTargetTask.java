package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import cn.sh1rocu.touhoulittlemaid.util.PacketDistributor;
import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidAnimationPackage;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SnowballItem;

public class MaidSnowballTargetTask extends Behavior<EntityMaid> {
    private static final float CHANCE_STOPPING = 1 / 32F;
    private final int attackCooldown;
    private boolean canThrow = false;
    private int attackTime = -1;
    private int playPickUpAnimationDelayTime = -1;

    public MaidSnowballTargetTask(int attackCooldown) {
        super(ImmutableMap.of(MemoryModuleType.LOOK_TARGET, MemoryStatus.REGISTERED, MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_PRESENT), 1200);
        this.attackCooldown = attackCooldown;
    }

    public static boolean canPlay(EntityMaid maid) {
        // 跟随先写入行走目标，下一刻才开始寻路。选人和继续投掷时都要让路。
        if (maid.isBegging() || maid.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)
                || !maid.getNavigation().isDone()) return false;
        // 刚追上时会短暂没有路径。主人仍在赶路就先不互扔雪球，避免击退同行的女仆。
        if (!maid.hasHome() && maid.getOwner() instanceof ServerPlayer owner) {
            var input = owner.getLastClientInput();
            if (input.forward() != input.backward() || input.left() != input.right()
                    || owner.getKnownMovement().horizontalDistanceSqr() > 0.05 * 0.05) return false;
        }
        return maid.isHolding(item -> item.isEmpty() || item.getItem() instanceof SnowballItem);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        LivingEntity target = maid.getTarget();
        return target != null && target.level() == level && target.isAlive() && canPlay(maid)
                && maid.isWithinHome(target.blockPosition()) && BehaviorUtils.canSee(maid, target);
    }

    @Override
    protected boolean canStillUse(ServerLevel worldIn, EntityMaid entityIn, long gameTimeIn) {
        return checkExtraStartConditions(worldIn, entityIn) && entityIn.getRandom().nextFloat() > CHANCE_STOPPING;
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid entityIn, long gameTimeIn) {
        if (entityIn.getMainHandItem().isEmpty()) {
            entityIn.setItemInHand(InteractionHand.MAIN_HAND, Items.SNOWBALL.getDefaultInstance());
            PacketDistributor.sendToPlayersTrackingEntity(entityIn, MaidAnimationPackage.pickUpSnowball(entityIn));
            return;
        }
        if (!(entityIn.getMainHandItem().getItem() instanceof SnowballItem) && entityIn.getOffhandItem().isEmpty()) {
            entityIn.setItemInHand(InteractionHand.OFF_HAND, Items.SNOWBALL.getDefaultInstance());
            PacketDistributor.sendToPlayersTrackingEntity(entityIn, MaidAnimationPackage.pickUpSnowball(entityIn));
        }
    }

    @Override
    protected void tick(ServerLevel worldIn, EntityMaid owner, long gameTime) {
        owner.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).ifPresent((target) -> {
            if (canThrow) {
                canThrow = false;
                if (owner.getMainHandItem().getItem() instanceof SnowballItem) {
                    owner.swing(InteractionHand.MAIN_HAND);
                } else {
                    owner.swing(InteractionHand.OFF_HAND);
                }
                BehaviorUtils.lookAtEntity(owner, target);
                performRangedAttack(owner, target);
                this.attackTime = this.attackCooldown + owner.getRandom().nextInt(this.attackCooldown);
                // 给投掷动作留出时间再播放捡雪球动画。
                this.playPickUpAnimationDelayTime = 25;
            } else if (--this.attackTime <= 0) {
                this.canThrow = true;
            }

            if (this.playPickUpAnimationDelayTime > 0 && --this.playPickUpAnimationDelayTime == 0) {
                PacketDistributor.sendToPlayersTrackingEntity(owner, MaidAnimationPackage.pickUpSnowball(owner));
            }
        });
    }

    private void performRangedAttack(EntityMaid shooter, LivingEntity target) {
        // 原版从眼高出手，飞离投掷者前排除自身和同乘者。命中时再由 EntityHurtEvent 解除归属。
        Snowball snowball = new Snowball(shooter.level(), shooter, Items.SNOWBALL.getDefaultInstance());
        double x = target.getX() - shooter.getX();
        double y = target.getBoundingBox().minY + target.getBbHeight() / 3.0F - snowball.position().y;
        double z = target.getZ() - shooter.getZ();
        double pitch = Math.sqrt(x * x + z * z) * 0.15D;
        snowball.shoot(x, y + pitch, z, 1.6F, 1);
        shooter.playSound(SoundEvents.SNOWBALL_THROW, 0.5F, 0.4F / (shooter.getRandom().nextFloat() * 0.4F + 0.8F));
        if (shooter.level().addFreshEntity(snowball)) {
            MaidActivityRewards.onPlay(shooter);
        }
    }

    @Override
    protected void stop(ServerLevel worldIn, EntityMaid entityIn, long gameTimeIn) {
        this.canThrow = false;
        this.playPickUpAnimationDelayTime = -1;
        entityIn.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
    }
}
