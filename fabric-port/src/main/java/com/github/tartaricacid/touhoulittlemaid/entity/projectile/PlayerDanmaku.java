package com.github.tartaricacid.touhoulittlemaid.entity.projectile;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.init.InitDamage;
import com.github.tartaricacid.touhoulittlemaid.util.AirSpace;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Set;

import static com.github.tartaricacid.touhoulittlemaid.entity.projectile.CorrectionCone.MIN_TURN;

/** 仅玩家御币使用。状态随不可存档的弹幕销毁，同次齐射只共享已命中实体集合。 */
public final class PlayerDanmaku {
    private static final EntityTypeTest<Entity, LivingEntity> LIVING = EntityTypeTest.forClass(LivingEntity.class);
    private final Set<Integer> hits;
    private final CorrectionCone cone;
    private final boolean hostileOnly;
    private final boolean attackHostile;
    private final int slowTicks;
    private final int slowLevel;
    private final double turnPerTick;
    private boolean correcting;
    private double remaining;
    private double turnBudget;
    private Vec3 origin = Vec3.ZERO;
    // 只复用当前弹的临时数组，不跨刻保留实体或沿用上次瞄准结果。
    private ArrayList<LivingEntity> candidates;

    public PlayerDanmaku(Set<Integer> hits, int correction, int impeding, double range) {
        this.hits = hits;
        correction = Math.clamp(correction, 0, 4);
        this.cone = CorrectionCone.of(correction);
        impeding = Math.clamp(impeding, 0, 4);
        this.remaining = range;
        this.hostileOnly = ServerConfig.GOHEI_HOSTILE_ONLY.get();
        this.attackHostile = ServerConfig.GOHEI_ATTACK_HOSTILE.get();
        this.slowTicks = impeding * ServerConfig.GOHEI_IMPEDING_TICKS.get();
        this.slowLevel = Math.ceilDiv(impeding * ServerConfig.GOHEI_IMPEDING_LEVEL.get(), 4);
        this.turnPerTick = Math.toRadians(correction * ServerConfig.GOHEI_CORRECTION.get());
        this.turnBudget = Math.toRadians(ServerConfig.GOHEI_TURN_LIMIT.get());
    }

    // 只在发射和修正启停时更新标记，不逐刻同步射程、角度或目标。
    void updateCorrection(EntityDanmaku bullet) {
        boolean enabled = attackHostile && turnPerTick > MIN_TURN && turnBudget > MIN_TURN
                && ServerConfig.GOHEI_ATTACK_HOSTILE.get();
        if (enabled != correcting) {
            correcting = enabled;
            bullet.setCorrection(enabled ? cone : CorrectionCone.OFF, remaining);
        }
    }

    static LivingEntity living(Entity entity) {
        if (entity instanceof EnderDragonPart part) return part.parentMob;
        return entity instanceof LivingEntity target ? target : null;
    }

    private static boolean hostile(LivingEntity target) {
        return target instanceof Enemy || target.getType().getCategory() == MobCategory.MONSTER;
    }

    boolean canHit(Entity owner, Entity entity) {
        var target = living(entity);
        if (!(owner instanceof Player player) || target == null || target == player || !target.isAlive()
                || target.isSpectator() || target.isInvulnerable() || !hits.isEmpty() && hits.contains(target.getId())
                || target.isAlliedTo(player) || player.isAlliedTo(target)) return false;
        if (target instanceof TamableAnimal pet && pet.getOwnerReference() != null
                && pet.getOwnerReference().getUUID().equals(player.getUUID())) return false;
        // 弹幕飞行中收紧规则也立即生效，放宽规则不改变已射出的弹幕。
        if (hostile(target)) return attackHostile && ServerConfig.GOHEI_ATTACK_HOSTILE.get();
        if (hostileOnly || ServerConfig.GOHEI_HOSTILE_ONLY.get()) return false;
        return !(target instanceof Player other) || !other.isCreative() && player.canHarmPlayer(other);
    }

    void impact(EntityDanmaku bullet, EntityHitResult hit) {
        Entity owner = bullet.getOwner();
        Entity entity = hit.getEntity();
        var target = living(entity);
        if (!(bullet.level() instanceof ServerLevel level) || !ServerConfig.GOHEI_ENABLED.get()
                || target == null || !canHit(owner, entity) || origin.distanceTo(hit.getLocation()) > remaining + 1.0e-5) return;
        float amount = bullet.getTotalDamage();
        if (amount > 0 && hits.add(target.getId()) && entity.hurtServer(level, InitDamage.danmakuDamage(owner, bullet), amount)
                && slowTicks > 0 && target.isAlive()) {
            target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, slowTicks, slowLevel - 1), owner);
        }
    }

    boolean beforeTick(EntityDanmaku bullet) {
        if (!(bullet.getOwner() instanceof Player player) || !player.isAlive() || !ServerConfig.GOHEI_ENABLED.get()) return false;
        origin = bullet.position();
        var motion = bullet.getDeltaMovement();
        double speed = motion.length();
        if (speed < 0.01 || remaining < 0.01) return false;
        if (cone != CorrectionCone.OFF) updateCorrection(bullet);
        if (correcting) {
            var direction = new Vec3(motion.x / speed, motion.y / speed, motion.z / speed);
            var aim = findTarget(bullet, player, direction);
            if (aim != null) {
                double cosine = Math.clamp(direction.dot(aim), -1.0, 1.0);
                double angle = Math.min(Math.acos(cosine), Math.min(turnBudget, turnPerTick));
                if (angle > MIN_TURN) {
                    motion = CorrectionCone.turn(direction, aim, cosine, angle, speed);
                    turnBudget -= angle;
                    if (turnBudget <= MIN_TURN) updateCorrection(bullet);
                    bullet.needsSync = true;
                }
            }
        }
        bullet.setDeltaMovement(speed > remaining ? motion.scale(remaining / speed) : motion);
        return true;
    }

    void afterTick(EntityDanmaku bullet) {
        remaining -= origin.distanceTo(bullet.position());
        if (remaining < 0.01) bullet.discard();
    }

    private Vec3 findTarget(EntityDanmaku bullet, Player player, Vec3 direction) {
        double search = cone.reach(remaining);
        if (candidates == null) candidates = new ArrayList<>();
        try {
            bullet.level().getEntities(LIVING, cone.bounds(origin, direction, search), PlayerDanmaku::hostile, candidates);
            if (candidates.isEmpty()) return null;
            return select(bullet, player, direction, search * search, null);
        } finally {
            if (candidates.size() > 128) candidates = null;
            else candidates.clear();
        }
    }

    // 通常只需给夹角最小的合法目标做一次射线检测。若被遮挡，在同一批候选中回退到
    // 原顺序逐个验证，不重新查世界，也不对每一个被挡目标重新排序或重复遍历。
    private Vec3 select(EntityDanmaku bullet, Player player, Vec3 direction, double rangeSqr, LivingEntity blocked) {
        double best = cone.cosine();
        LivingEntity selected = null;
        double dx = 0, dy = 0, dz = 0;
        for (int i = 0; i < candidates.size(); i++) {
            var target = candidates.get(i);
            if (target == blocked) continue;
            var box = target.getBoundingBox();
            // 与 AABB.getCenter 的取点和 Vec3.normalize 的运算顺序相同，只为最终方向创建向量。
            double x = Mth.lerp(0.5, box.minX, box.maxX) - origin.x;
            double y = Mth.lerp(0.5, box.minY, box.maxY) - origin.y;
            double z = Mth.lerp(0.5, box.minZ, box.maxZ) - origin.z;
            double distanceSqr = x * x + y * y + z * z;
            if (distanceSqr > rangeSqr) continue;
            double projection = x * direction.x + y * direction.y + z * direction.z;
            // 粗筛留出舍入余量，扇形边界及同角度优先级仍由原版向量计算决定。
            if (projection <= 0 || projection * projection < (best * best - 1.0e-12) * distanceSqr) continue;
            double distance = Math.sqrt(distanceSqr);
            if (distance < 1.0E-5F) continue;
            x /= distance;
            y /= distance;
            z /= distance;
            double alignment = direction.x * x + direction.y * y + direction.z * z;
            if (alignment <= best || !canHit(player, target) || target.isInvisibleTo(player)
                    || !target.canBeHitByProjectile()) continue;
            if (blocked != null && !visible(bullet, box.getCenter())) continue;
            best = alignment;
            selected = target;
            dx = x;
            dy = y;
            dz = z;
        }
        if (selected == null) return null;
        if (blocked != null || visible(bullet, selected.getBoundingBox().getCenter())) return new Vec3(dx, dy, dz);
        return select(bullet, player, direction, rangeSqr, selected);
    }

    private boolean visible(EntityDanmaku bullet, Vec3 center) {
        if (bullet.level() instanceof ServerLevel level && AirSpace.clearRay(level, origin, center)) return true;
        return bullet.level().clip(new ClipContext(origin, center, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, bullet)).getType() == HitResult.Type.MISS;
    }
}
