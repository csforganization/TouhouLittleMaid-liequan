package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingWork;
import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;

import javax.annotation.Nullable;

public class MaidFollowOwnerTask extends MaidBehavior {
    private final float speedModifier;
    private final int stopDistance;
    private long nextTeleportAttempt;
    private long nextWalkAttempt;

    public MaidFollowOwnerTask(float speedModifier, int stopDistance) {
        super(ImmutableMap.of(MemoryModuleType.WALK_TARGET, MemoryStatus.REGISTERED));
        this.speedModifier = speedModifier;
        this.stopDistance = stopDistance;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        if (!maidStateConditions(maid)) return false;
        LivingEntity owner = maid.getOwner();
        if (ownerStateConditions(owner, maid)) {
            // 如果女仆在前往呼吸点，玩家不在水中
            if (maid.getSwimManager().isGoingToBreath()) {
                return !owner.isUnderWater();
            }
            // 羽球发接球的站距大于普通跟随阈值。主人离场后再恢复跟随。
            if (HanetsukiGame.pauseReturn(maid)) return false;
            int radius = maid.getHomeRadius();
            if (maid.closerThan(owner, radius - 2)) return false;
            return !maid.closerThan(owner, radius + 2) || !MaidLiquidTask.approachingShore(maid) && !CookingWork.working(maid);
        }
        return false;
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        LivingEntity owner = maid.getOwner();

        if (!ownerStateConditions(owner, maid) || !maidStateConditions(maid)) return;
        boolean rescue = maid.getSwimManager().isGoingToBreath();
        int radius = maid.getHomeRadius();
        if (rescue || gameTimeIn >= nextTeleportAttempt && !maid.closerThan(owner, radius + 2)) {
            if (maid.teleportToOwner(owner)) {
                nextTeleportAttempt = nextWalkAttempt = 0;
                maid.getNavigationManager().resetNavigation();
                if (rescue) {
                    maid.getSwimManager().setGoingToBreath(false);
                    maid.getBrain().eraseMemory(InitBrains.TARGET_POS);
                    this.doStop(worldIn, maid, gameTimeIn);
                }
                return;
            }
            // 高台、飞行或落点被占用时保留正在走的路，错开普通传送重试。换气不等待。
            nextTeleportAttempt = gameTimeIn + 5 + (maid.getId() & 3);
        }
        if (rescue || maid.closerThan(owner, radius - 2) || gameTimeIn < nextWalkAttempt) return;
        if (maid.blockPosition().distManhattan(owner.blockPosition()) > stopDistance && !ownerIsWalkTarget(maid, owner)) {
            // 无法到达或目标被清除时，不在每一刻重新发起寻路。已有路线会动态追踪主人。
            BehaviorUtils.setWalkAndLookTargetMemories(maid, owner, speedModifier, stopDistance);
            nextWalkAttempt = gameTimeIn + 5;
        }
    }

    private boolean maidStateConditions(EntityMaid maid) {
        return !maid.isHomeModeEnable() && maid.canBrainMoving();
    }

    private boolean ownerStateConditions(@Nullable LivingEntity owner, EntityMaid maid) {
        return owner != null && !owner.isSpectator() && !owner.isDeadOrDying() &&
               // 修复一个过去很多年没解决的 bug —— 女仆神秘传送问题
               // 这个 bug 的原因是，传送时没有检查女仆和主人是否在同一个维度
               maid.level == owner.level;
    }

    private boolean ownerIsWalkTarget(EntityMaid maid, LivingEntity owner) {
        return maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).map(target -> {
            if (target.getTarget() instanceof EntityTracker tracker) {
                return tracker.getEntity().equals(owner);
            }
            return false;
        }).orElse(false);
    }
}
