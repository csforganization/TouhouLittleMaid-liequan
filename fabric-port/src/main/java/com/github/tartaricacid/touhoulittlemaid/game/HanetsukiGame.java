package com.github.tartaricacid.touhoulittlemaid.game;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig.Match;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskBoardGames;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public final class HanetsukiGame {
    // 开局与离场用不同距离，避免接球时刚过边界就被跟随任务传送。
    static final int INVITE_RANGE = 20;
    static final int RALLY_RANGE = 24;
    static final int HEIGHT = 3;
    private static final Identifier RACKET = Identifier.parse("newyearsdelight:hagoita");
    private static final Identifier HANE = Identifier.parse("newyearsdelight:hane");
    private static final Map<ItemEntity, UUID> RESERVED = new IdentityHashMap<>();
    private static Landing pending;

    private record Landing(ServerLevel level, long tick, Vec3 position, UUID loser) {}

    private HanetsukiGame() {}

    public static void init() {
        if (!FabricLoader.getInstance().isModLoaded("newyearsdelight")) return;
        // 掉落物由羽球实体在判负后原地生成，只认同一刻、同一位置的一颗球。
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (pending != null && entity instanceof ItemEntity drop && pending.level == level
                    && pending.tick == level.getGameTime() && drop.distanceToSqr(pending.position) < 0.04
                    && drop.getItem().getCount() == 1 && isHane(drop.getItem())) {
                RESERVED.put(drop, pending.loser);
                pending = null;
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            pending = null;
            if (!RESERVED.isEmpty()) {
                RESERVED.keySet().removeIf(drop -> drop.isRemoved() || drop.tickCount >= 160);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> RESERVED.clear());
    }

    public static boolean holdsRacket(LivingEntity participant) {
        var stack = participant.getMainHandItem();
        return !stack.isEmpty() && RACKET.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    public static boolean isHane(ItemStack stack) {
        return !stack.isEmpty() && HANE.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    public static boolean ready(EntityMaid maid) {
        return playing(maid) && Match.HANETSUKI_MAID.enabled.get()
                && maid.getBrain().isActive(Activity.WORK) && !maid.getSwimManager().isGoingToBreath();
    }

    public static boolean playing(LivingEntity actor) {
        if (!actor.isAlive() || actor.isSpectator() || !holdsRacket(actor)) return false;
        if (actor instanceof EntityMaid maid) {
            return maid.getTask() instanceof TaskBoardGames && maid.getScheduleDetail() == Activity.WORK
                    && maid.canBrainMoving() && !maid.isNoAi();
        }
        return actor instanceof ServerPlayer;
    }

    public static boolean onCourt(EntityMaid maid) {
        return maid.getGameManager().isOnCourt() && ready(maid);
    }

    /** 跟随先于羽球行为执行，开局第一刻也要给已持拍的对手留出站位时间。 */
    public static boolean pauseReturn(EntityMaid maid) {
        if (!ready(maid)) return false;
        if (maid.getGameManager().isOnCourt()) return true;
        return !maid.getGameManager().isWaitingForServe()
                && maid.getOwner() instanceof ServerPlayer owner && canStart(maid, owner);
    }

    static boolean partner(EntityMaid maid, LivingEntity other) {
        if (other == maid || !other.isAlive() || other.isSpectator() || other.level() != maid.level()) return false;
        if (other instanceof ServerPlayer player) return maid.isOwnedBy(player);
        return other instanceof EntityMaid teammate && maid.getOwnerReference() != null && teammate.getOwnerReference() != null
                && maid.getOwnerReference().getUUID().equals(teammate.getOwnerReference().getUUID());
    }

    static boolean canStart(EntityMaid maid, LivingEntity other) {
        return maid.distanceToSqr(other) <= INVITE_RANGE * INVITE_RANGE && Math.abs(maid.getY() - other.getY()) <= HEIGHT
                && inMatch(maid, other) && canSeePartner(maid, other);
    }

    static boolean canSeePartner(EntityMaid maid, LivingEntity other) {
        if (maid.hasLineOfSight(other)) return true;
        if (Math.abs(maid.getY() - other.getY()) < 0.5) return false;
        // 台阶边沿可能刚好遮住眼睛连线，但双方仍能看到对方的头顶。实体墙仍会挡住这条射线。
        var from = new Vec3(maid.getX(), maid.getBoundingBox().maxY - 0.02, maid.getZ());
        var to = new Vec3(other.getX(), other.getBoundingBox().maxY - 0.02, other.getZ());
        return maid.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, maid)).getType() == HitResult.Type.MISS;
    }

    static boolean inMatch(EntityMaid maid, LivingEntity other) {
        return partner(maid, other) && playing(other) && maid.distanceToSqr(other) <= RALLY_RANGE * RALLY_RANGE
                // 上台阶时脚会短暂高于台面，不要在腾空的一刻判离场。
                && Math.abs(maid.getY() - other.getY()) <= HEIGHT + 1.5;
    }

    public static void landed(ServerLevel level, LivingEntity loser, Vec3 point, UUID last, Set<UUID> players, int rally) {
        if (last == null || !(level.getEntity(last) instanceof LivingEntity winner) || winner == loser
                || !playing(loser)) return;
        boolean scoring = playing(winner) && winner.distanceToSqr(point) <= 16 * 16;
        // 主人发球后切换手持物也能完成这一分。只保留输家捡球权，不扩大经验判定。
        if (!scoring && !(loser instanceof EntityMaid maid && ready(maid) && partner(maid, winner)
                && players.contains(last) && maid.distanceToSqr(winner) <= RALLY_RANGE * RALLY_RANGE)) return;
        Match rules = winner instanceof ServerPlayer && loser instanceof ServerPlayer
                ? Match.HANETSUKI_PLAYER : Match.HANETSUKI_MAID;
        if (!rules.enabled.get()) return;
        pending = new Landing(level, level.getGameTime(), point, loser.getUUID());
        // 无人接发、单人练习、旁观者被误判为输家都不产生经验。
        if (scoring && rally > 0 && players.contains(last) && players.contains(loser.getUUID())) {
            MatchReward.give(rules, winner);
        }
    }

    public static boolean reservedForOther(ItemEntity drop, LivingEntity actor) {
        if (drop.level().isClientSide() || RESERVED.isEmpty()) return false;
        var id = RESERVED.get(drop);
        return id != null && !id.equals(actor.getUUID());
    }

    public static boolean reserved(ItemEntity drop) {
        return !drop.level().isClientSide() && RESERVED.containsKey(drop);
    }

    static boolean eligible(EntityMaid maid, ItemEntity drop) {
        if (!drop.isAlive() || drop.level() != maid.level() || !isHane(drop.getItem())
                || !maid.level().isLoaded(drop.blockPosition())
                || !maid.level().getWorldBorder().isWithinBounds(drop.blockPosition())) return false;
        UUID loser = RESERVED.get(drop);
        if (loser != null) return loser.equals(maid.getUUID()) && maid.distanceToSqr(drop) <= 144;
        // 只补捡场内散球和主人投给女仆的羽球。不要追其他玩家扔的物品。
        var thrower = drop.getOwner();
        return maid.distanceToSqr(drop) <= 64 && (thrower == null
                ? maid.getGameManager().isOnCourt() : thrower instanceof ServerPlayer player && maid.isOwnedBy(player));
    }

    static ItemEntity recovery(EntityMaid maid, Set<Integer> skipped, boolean scanLoose) {
        ItemEntity nearest = null;
        for (var entry : RESERVED.entrySet()) {
            var drop = entry.getKey();
            if (entry.getValue().equals(maid.getUUID()) && !skipped.contains(drop.getId()) && eligible(maid, drop)
                    && (nearest == null || maid.distanceToSqr(drop) < maid.distanceToSqr(nearest))) nearest = drop;
        }
        if (nearest != null || !scanLoose) return nearest;
        return maid.level().getEntitiesOfClass(ItemEntity.class, maid.getBoundingBox().inflate(8),
                        drop -> !drop.hasPickUpDelay() && !skipped.contains(drop.getId()) && eligible(maid, drop))
                .stream().min(Comparator.comparingDouble(maid::distanceToSqr)).orElse(null);
    }
}
