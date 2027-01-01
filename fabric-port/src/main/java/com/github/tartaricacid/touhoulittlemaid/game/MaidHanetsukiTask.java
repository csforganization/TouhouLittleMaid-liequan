package com.github.tartaricacid.touhoulittlemaid.game;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiCourt.Action;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class MaidHanetsukiTask extends Behavior<EntityMaid> {
    // 只在实际持拍时解析可选模组的公开接口。判断方法签名，不依赖特定的模组版本号。
    private record Api(Class<? extends Entity> ball, Method serve, Method last, Method since, Method join,
                       Method rally, Method smash, Method judge, Method hit) {
        static Api resolve() throws ReflectiveOperationException {
            var ball = Class.forName("com.newyearsdelight.hanetsuki.HaneEntity").asSubclass(Entity.class);
            var judge = ball.getMethod("judge", LivingEntity.class);
            return new Api(ball, ball.getMethod("serve", ServerLevel.class, LivingEntity.class),
                    ball.getMethod("lastHitter"), ball.getMethod("sinceHit"), ball.getMethod("join", UUID.class),
                    ball.getMethod("rally"), ball.getMethod("isSmash"), judge,
                    ball.getMethod("hit", LivingEntity.class, Vec3.class, judge.getReturnType()));
        }
    }

    private static Api api;
    private static boolean unavailable;
    private long nextServe;
    private long lastSeen;
    private WalkTarget route;
    private BlockPos routeGoal;
    private ItemEntity retrieving;
    private long nextLooseCheck;
    private long lastProgress;
    private double closest;
    private final Map<Integer, Long> retryAfter = new HashMap<>();
    private EntityTracker look;
    private LivingEntity opponent;
    private int missedBall = -1;
    private int missedRally = -1;

    public MaidHanetsukiTask() {
        super(Map.of());
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        return !unavailable && HanetsukiGame.ready(maid);
    }

    @Override
    protected boolean canStillUse(ServerLevel level, EntityMaid maid, long time) {
        return checkExtraStartConditions(level, maid);
    }

    @Override
    protected boolean timedOut(long time) {
        return false;
    }

    @Override
    protected void stop(ServerLevel level, EntityMaid maid, long time) {
        leaveCourt(maid);
        maid.getGameManager().setWaitingForServe(false);
    }

    private void disengage(EntityMaid maid) {
        // 离场后返家或跟随会再次拉近双方。等主人重新亮拍或发球，避免立即重开。
        maid.getGameManager().setWaitingForServe(opponent instanceof ServerPlayer && HanetsukiGame.holdsRacket(opponent));
        leaveCourt(maid);
    }

    private void leaveCourt(EntityMaid maid) {
        maid.getGameManager().setOnCourt(false);
        nextServe = 0;
        retrieving = null;
        retryAfter.clear();
        nextLooseCheck = 0;
        opponent = null;
        lastSeen = 0;
        stopMoving(maid);
        if (look != null && maid.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null) == look) {
            maid.getBrain().eraseMemory(MemoryModuleType.LOOK_TARGET);
        }
        look = null;
    }

    private void watch(EntityMaid maid, Entity target, boolean inMatch) {
        if (!maid.getGameManager().isOnCourt()) {
            // 换拍前的跟随、拾物或找棋盘路线不应延续到场内。
            maid.getGameManager().setOnCourt(true);
            maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            maid.getNavigation().stop();
        }
        if (inMatch) maid.getGameManager().markHanetsukiMatch();
        if (look == null || look.getEntity() != target) look = new EntityTracker(target, true);
        maid.getBrain().setMemory(MemoryModuleType.LOOK_TARGET, look);
        maid.getLookControl().setLookAt(target, 65, 60);
    }

    @Override
    protected void tick(ServerLevel level, EntityMaid maid, long time) {
        try {
            if (api == null) api = Api.resolve();
            Entity incoming = null;
            Entity outgoing = null;
            LivingEntity hitter = null;
            // 先接仍在飞的球。上一球的捡球保留时间不应挡住对手的新发球。
            for (var ball : level.getEntitiesOfClass(api.ball, maid.getBoundingBox().inflate(HanetsukiGame.INVITE_RANGE))) {
                UUID last = (UUID) api.last.invoke(ball);
                if (!ball.isAlive()) continue;
                if (maid.getUUID().equals(last)) {
                    outgoing = ball;
                } else if (last != null && level.getEntity(last) instanceof LivingEntity other
                        && HanetsukiGame.partner(maid, other)
                        && (other instanceof ServerPlayer || HanetsukiGame.playing(other))
                        && (opponent == other || maid.closerThan(other, HanetsukiGame.RALLY_RANGE))
                        && maid.hasLineOfSight(ball)
                        && (incoming == null || maid.distanceToSqr(ball) < maid.distanceToSqr(incoming))) {
                    incoming = ball;
                    hitter = other;
                }
            }
            if (incoming != null) {
                maid.getGameManager().setWaitingForServe(false);
                retrieving = null;
                nextServe = time + 30;
                opponent = hitter;
                lastSeen = time;
                watch(maid, incoming, true);
                respond(maid, opponent, incoming);
                return;
            }
            if (outgoing != null) {
                retrieving = null;
                nextServe = time + 30;
                watch(maid, outgoing, opponent != null && HanetsukiGame.partner(maid, opponent)
                        && maid.closerThan(opponent, HanetsukiGame.RALLY_RANGE));
                stopMoving(maid);
                return;
            }
            if (recover(maid, time)) return;
            if (opponent != null) {
                if (!HanetsukiGame.inMatch(maid, opponent)) {
                    disengage(maid);
                } else if (HanetsukiGame.canSeePartner(maid, opponent)) {
                    lastSeen = time;
                    watch(maid, opponent, true);
                } else if (time - lastSeen <= 20) {
                    // 对手经过柱子或球网时原地等一秒。看不见就不发球，也不追到障碍后。
                    maid.getGameManager().markHanetsukiMatch();
                    stopMoving(maid);
                    return;
                } else {
                    disengage(maid);
                }
            } else if (maid.getGameManager().isOnCourt()) {
                leaveCourt(maid);
            }
            if (maid.getGameManager().isWaitingForServe()) {
                if (maid.getOwner() instanceof ServerPlayer owner && HanetsukiGame.playing(owner)) return;
                maid.getGameManager().setWaitingForServe(false);
            }
            if (time < nextServe) return;
            nextServe = time + 10;
            if (opponent == null) {
                opponent = level.getEntitiesOfClass(LivingEntity.class, maid.getBoundingBox().inflate(HanetsukiGame.INVITE_RANGE),
                                other -> HanetsukiGame.canStart(maid, other)).stream()
                        .min(Comparator.comparingDouble(maid::distanceToSqr)).orElse(null);
                if (opponent == null) return;
                lastSeen = time;
                watch(maid, opponent, true);
            }
            prepare(level, maid, opponent, time);
        } catch (ReflectiveOperationException | LinkageError | ClassCastException | IllegalArgumentException problem) {
            unavailable = true;
            leaveCourt(maid);
            TouhouLittleMaid.LOGGER.warn("Hanetsuki AI unavailable ({})", problem.getClass().getSimpleName());
        }
    }

    private boolean recover(EntityMaid maid, long time) {
        if (retrieving == null || !HanetsukiGame.eligible(maid, retrieving)) {
            if (retrieving != null) stopMoving(maid);
            retryAfter.values().removeIf(until -> time >= until);
            retrieving = HanetsukiGame.recovery(maid, retryAfter.keySet(), time >= nextLooseCheck);
            if (time >= nextLooseCheck) nextLooseCheck = time + 10;
            if (retrieving == null) return false;
            closest = Double.MAX_VALUE;
            lastProgress = time;
        }
        var drop = retrieving;
        double distance = maid.distanceToSqr(drop);
        if (distance < closest - 0.1) {
            closest = distance;
            lastProgress = time;
        }
        // 不可达、背包已满或拾取被禁止时，让出这一球，不能挡住下一次发球。
        if (time - lastProgress > 40 || !drop.hasPickUpDelay() && !maid.getItemManager().pickupItem(drop, true)) {
            return skipDrop(maid, time);
        }
        // 对手离开时仍可完成捡球；独自捡主人扔来的球也不算对局。
        watch(maid, drop, opponent != null && HanetsukiGame.inMatch(maid, opponent));
        if (distance <= 2.25 && maid.hasLineOfSight(drop)) {
            stopMoving(maid);
            if (!drop.hasPickUpDelay()) {
                if (!maid.getItemManager().pickupItem(drop, false)) return skipDrop(maid, time);
                retrieving = null;
                nextServe = time + 25;
            }
        } else {
            // 在水边提前减速，防止站到岸边捡起球后又因惯性冲下去。
            var pos = drop.blockPosition();
            boolean edge = !maid.level().getFluidState(pos).isEmpty() || !maid.level().getFluidState(pos.below()).isEmpty();
            if (!approach(maid, drop.position(), edge ? 0.32f : 0.75f, Action.PICKUP)) return skipDrop(maid, time);
        }
        return true;
    }

    private boolean skipDrop(EntityMaid maid, long time) {
        retryAfter.put(retrieving.getId(), time + 20);
        retrieving = null;
        stopMoving(maid);
        return false;
    }

    private void prepare(ServerLevel level, EntityMaid maid, LivingEntity other, long time)
            throws ReflectiveOperationException {
        Vec3 aim = other.position().subtract(maid.position()).multiply(1, 0, 1);
        double distance = aim.length();
        var inv = maid.getAvailableInv(false);
        var hane = WorkInventory.peek(maid, inv, HanetsukiGame::isHane);
        // 两名女仆只让发球方调站距，避免双方同时退让又追向对方。
        if (hane.isEmpty() && other instanceof EntityMaid) {
            stopMoving(maid);
            return;
        }
        if (distance < 4.5 || distance > 9) {
            Vec3 direction = distance < 0.001 ? new Vec3(0, 0, 1) : aim.normalize();
            approach(maid, other.position().subtract(direction.scale(7)), distance > 10 ? 0.9f : 0.6f, Action.SERVE);
            return;
        }
        if (route != null && maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == route
                && Math.abs(distance - 7) > 0.8) return;
        stopMoving(maid);
        if (hane.isEmpty()) return;
        float yaw = (float) Math.toDegrees(Math.atan2(-aim.x, aim.z));
        maid.setYRot(yaw);
        maid.setYHeadRot(yaw);
        maid.setXRot(0);
        try (var tx = Transaction.openOuter()) {
            if (WorkInventory.exact(maid, inv, hane, 1, tx).isEmpty()) return;
            if (!(api.serve.invoke(null, level, maid) instanceof Entity ball) || level.getEntity(ball.getUUID()) != ball) return;
            tx.commit();
        }
        maid.swing(InteractionHand.MAIN_HAND);
        nextServe = time + 50;
        MaidActivityRewards.onPlay(maid);
    }

    private void respond(EntityMaid maid, LivingEntity opponent, Entity ball) throws ReflectiveOperationException {
        int rally = (int) api.rally.invoke(ball);
        if (missedBall == ball.getId() && missedRally == rally) return;
        api.join.invoke(ball, maid.getUUID());
        var relative = ball.position().subtract(maid.position());
        double ceiling = 2.65 + HanetsukiCourt.uphill(maid.getY(), opponent.getY());
        if (relative.horizontalDistanceSqr() > 2.15 * 2.15 || relative.y < 0.35 || relative.y > ceiling
                || ball.distanceToSqr(maid.getEyePosition()) > 3.8 * 3.8
                || ball.getDeltaMovement().y >= 0.1 || (int) api.since.invoke(ball) <= 6) {
            var contact = HanetsukiCourt.contact(maid, ball, opponent.getY());
            double offset = maid.position().subtract(contact).horizontalDistanceSqr();
            if (offset > 1.25 * 1.25 && offset <= HanetsukiGame.INVITE_RANGE * HanetsukiGame.INVITE_RANGE) {
                approach(maid, contact, 1.05f, Action.HIT);
            } else {
                stopMoving(maid);
            }
            return;
        }
        stopMoving(maid);
        var random = maid.getRandom();
        // 对玩家只考验能否赶到挥拍位置。女仆互打时保留失误，避免对局永不结束。
        double chance = Math.max(0.65, 1.0 - 0.012 * rally - ((boolean) api.smash.invoke(ball) ? 0.10 : 0));
        maid.swing(InteractionHand.MAIN_HAND);
        if (opponent instanceof EntityMaid && random.nextFloat() >= chance) {
            missedBall = ball.getId();
            missedRally = rally;
            return;
        }
        var aim = opponent.position().subtract(ball.position());
        double dx = random.nextGaussian() * 0.45, dz = random.nextGaussian() * 0.45;
        // 从低处回到坡顶时，不能让无界的偏移把迎面来球送过对手的头顶和身后。
        if (opponent instanceof ServerPlayer && opponent.getY() - maid.getY() > 0.25) {
            double limit = Math.min(0.55, aim.horizontalDistance() * 0.08);
            dx = Math.clamp(dx, -limit, limit);
            dz = Math.clamp(dz, -limit, limit);
        }
        aim = aim.add(dx, 0, dz);
        api.hit.invoke(ball, maid, aim, api.judge.invoke(ball, maid));
        if (maid.getUUID().equals(api.last.invoke(ball))) MaidActivityRewards.onPlay(maid);
    }

    private void stopMoving(EntityMaid maid) {
        if (route != null && maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == route) {
            maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            maid.getNavigation().stop();
        }
        route = null;
    }

    private boolean approach(EntityMaid maid, Vec3 point, float speed, Action action) {
        if (!point.closerThan(maid.position(), HanetsukiGame.RALLY_RANGE)) {
            stopMoving(maid);
            return false;
        }
        var goal = BlockPos.containing(point);
        if (route != null && route.getSpeedModifier() == speed && goal.getX() == routeGoal.getX()
                && goal.getZ() == routeGoal.getZ() && Math.abs(goal.getY() - routeGoal.getY()) <= 1
                && maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == route) return true;
        // 跳跃和下台阶途中导航暂时不能重新算路，保留当前路线，落地后再修正。
        if (!maid.onGround() && !maid.isInLiquid()) return true;
        stopMoving(maid);
        var dest = HanetsukiCourt.destination(maid, point, action);
        if (dest == null) return false;
        routeGoal = goal;
        route = new WalkTarget(dest, speed, 0);
        maid.getBrain().setMemory(MemoryModuleType.WALK_TARGET, route);
        return true;
    }
}
