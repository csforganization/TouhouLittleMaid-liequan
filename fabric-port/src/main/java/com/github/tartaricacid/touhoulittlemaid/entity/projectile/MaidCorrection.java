package com.github.tartaricacid.touhoulittlemaid.entity.projectile;

import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.misc.DefaultMonsterType;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskDanmakuAttack;
import com.github.tartaricacid.touhoulittlemaid.event.EntityHurtEvent;
import com.github.tartaricacid.touhoulittlemaid.item.ItemGohei;
import com.github.tartaricacid.touhoulittlemaid.util.AirSpace;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

import static com.github.tartaricacid.touhoulittlemaid.entity.projectile.CorrectionCone.MIN_TURN;

/** 一轮共用女仆已有的感知结果。只记 ID 和本刻的中心坐标，不保留实体、区块或世界。 */
final class MaidCorrection {
    private static final int MAX_TARGETS = 16;
    private static final int MAX_SENSED = 32;
    final CorrectionCone cone;
    private final double turnPerTick, turnLimit;
    private final double radius, radiusSqr;
    private final int primary;
    private final int[] ids = new int[MAX_TARGETS];
    private final double[] centers = new double[3 * MAX_TARGETS];
    private int size, rejected;
    private double minX, maxX, minY, maxY, minZ, maxZ;
    private long sampledAt = Long.MIN_VALUE;
    private boolean stopped;

    /** 每轮只读一次转角设置。任一上限为零时走普通弹幕路径，不分配候选数组或同步 F3 标记。 */
    @Nullable
    static MaidCorrection create(EntityMaid maid, LivingEntity target) {
        if (!MaidGoheiConfig.TRAJECTORY_CORRECTION.get() || !(maid.getTask() instanceof TaskDanmakuAttack)) return null;
        // 附魔等级只能来自发射瞬间的主手御币。不能从配置、另一只手或上一轮射击继承。
        var weapon = maid.getMainHandItem();
        if (!ItemGohei.isGohei(weapon) || !weapon.isEnchanted()) return null;
        int level = Math.min(4, EnchantmentKeys.getEnchantmentLevel(maid.level().registryAccess(),
                EnchantmentKeys.TRAJECTORY_CORRECTION, weapon));
        if (level <= 0) return null;
        double limit = MaidGoheiConfig.TURN_LIMIT.get();
        double step = CorrectionCone.firstTurnDegrees(level, MaidGoheiConfig.CORRECTION_DEGREES.get(), limit);
        return step > 0 ? new MaidCorrection(target, level, Math.toRadians(step), Math.toRadians(limit)) : null;
    }

    private MaidCorrection(LivingEntity target, int level, double rate, double limit) {
        primary = target.getId();
        cone = CorrectionCone.of(level);
        turnPerTick = rate;
        turnLimit = limit;
        radius = cone.reach(Double.POSITIVE_INFINITY);
        radiusSqr = radius * radius;
    }

    private void sample(ServerLevel level, EntityMaid maid) {
        sampledAt = level.getGameTime();
        size = rejected = 0;
        minX = minY = minZ = Double.POSITIVE_INFINITY;
        maxX = maxY = maxZ = Double.NEGATIVE_INFINITY;
        if (!MaidGoheiConfig.TRAJECTORY_CORRECTION.get() || !(maid.getTask() instanceof TaskDanmakuAttack)) {
            stopped = true;
            return;
        }
        double range = ServerConfig.maidGoheiRange();
        double rangeSqr = range * range;
        // 正在反击的目标不一定出现在最近一次感知列表里。其余按原感知顺序，避免遍历整个刷怪场。
        if (level.getEntity(primary) instanceof LivingEntity target) add(maid, target, rangeSqr);
        var nearby = maid.getBrain().getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES).orElse(null);
        if (nearby == null) return;
        int limit = Math.min(MAX_SENSED, nearby.size());
        for (int i = 0; i < limit && size < MAX_TARGETS; i++) {
            var other = nearby.get(i);
            if (other.getId() != primary) add(maid, other, rangeSqr);
        }
    }

    private void add(EntityMaid maid, LivingEntity target, double rangeSqr) {
        if (target == maid || target instanceof Player || target.level() != maid.level() || !target.isAlive()
                || target.isInvisible() || target.isInvulnerable() || target.isSpectator()
                || maid.distanceToSqr(target) > rangeSqr || !target.canBeHitByProjectile()) return;
        var box = target.getBoundingBox();
        int at = 3 * size;
        ids[size++] = target.getId();
        double x = centers[at] = Mth.lerp(0.5, box.minX, box.maxX);
        double y = centers[at + 1] = Mth.lerp(0.5, box.minY, box.maxY);
        double z = centers[at + 2] = Mth.lerp(0.5, box.minZ, box.maxZ);
        minX = Math.min(minX, x - radius);
        maxX = Math.max(maxX, x + radius);
        minY = Math.min(minY, y - radius);
        maxY = Math.max(maxY, y + radius);
        minZ = Math.min(minZ, z - radius);
        maxZ = Math.max(maxZ, z + radius);
    }

    /** 在命中时也复核，避免转弯后误伤临时受保护的目标。换工作后仍沿用弹幕任务的阵营规则。 */
    static boolean allowed(EntityMaid maid, LivingEntity target) {
        if (target == maid || target instanceof Player || !target.isAlive() || target.isSpectator()
                || target.isInvulnerable() || target.isAlliedTo(maid)) return false;
        if (maid.getTask() instanceof TaskDanmakuAttack) return maid.canAttack(target);
        return DefaultMonsterType.canAttack(maid, target, IAttackTask.attackType(maid, target));
    }

    /** 先用点积和距离平方找夹角最小的候选。没有目标落在扇区时不分配向量、不做射线。 */
    private int closest(Vec3 from, Vec3 motion, double speedSqr, int skip) {
        int selected = -1;
        double best = cone.cosine() * cone.cosine() * speedSqr;
        for (int i = 0; i < size; i++) {
            if ((skip & (1 << i)) != 0) continue;
            int at = i * 3;
            double x = centers[at] - from.x;
            double y = centers[at + 1] - from.y;
            double z = centers[at + 2] - from.z;
            double d2 = x * x + y * y + z * z;
            if (d2 > radiusSqr || d2 < 1.0e-10) continue;
            double dot = x * motion.x + y * motion.y + z * motion.z;
            if (dot <= 0 || dot * dot <= best * d2) continue;
            best = dot * dot / d2;
            selected = i;
        }
        return selected;
    }

    private static boolean visible(ServerLevel level, EntityDanmaku bullet, Vec3 from, Vec3 to) {
        if (AirSpace.clearRay(level, from, to)) return true;
        // 原版射线在格线上会向两端微扩。连对角经过的区块都必须已经载入。
        if (!level.hasChunksAt(Mth.floor(Math.min(from.x, to.x) - 0.00001), Mth.floor(Math.min(from.z, to.z) - 0.00001),
                Mth.floor(Math.max(from.x, to.x) + 0.00001), Mth.floor(Math.max(from.z, to.z) + 0.00001))) return false;
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bullet))
                .getType() == HitResult.Type.MISS;
    }

    final class Shot {
        private double budget = turnLimit;

        boolean beforeTick(EntityDanmaku bullet) {
            if (stopped || !(bullet.level() instanceof ServerLevel level) || !(bullet.getOwner() instanceof EntityMaid maid)
                    || !maid.isAlive() || maid.level() != level) return false;
            if (sampledAt != level.getGameTime()) sample(level, maid);
            if (size == 0) return !stopped;
            var from = bullet.position();
            // 扇形两侧的弹常会飞出整个目标群。先用同轮共用的边界排除，不逐个遍历目标。
            if (from.x < minX || from.x > maxX || from.z < minZ || from.z > maxZ || from.y < minY || from.y > maxY) return true;
            var motion = bullet.getDeltaMovement();
            double speedSqr = motion.lengthSqr();
            if (speedSqr < 0.0001) return false;
            int skip = rejected;
            while (true) {
                int i = closest(from, motion, speedSqr, skip);
                if (i < 0) return true;
                skip |= 1 << i;
                // 前一发可能刚击杀目标。复核本弹自己的视线和阵营，不能沿用同轮其他弹的判定。
                if (!(level.getEntity(ids[i]) instanceof LivingEntity target) || target.isInvisible()
                        || !target.canBeHitByProjectile() || !allowed(maid, target) || EntityHurtEvent.ignoresImpact(maid, target)) {
                    // 同一刻只共享明确不可攻击的结果。墙体遮挡只影响当前这颗弹。
                    rejected |= 1 << i;
                    continue;
                }
                Vec3 center = target.getBoundingBox().getCenter();
                Vec3 aim = center.subtract(from);
                if (aim.lengthSqr() > radiusSqr) continue;
                double speed = Math.sqrt(speedSqr);
                Vec3 direction = motion.scale(1 / speed);
                aim = aim.normalize();
                double cosine = Math.min(direction.dot(aim), 1.0);
                if (cosine <= cone.cosine() || !visible(level, bullet, from, center)) continue;
                double angle = Math.min(Math.acos(cosine), Math.min(budget, turnPerTick));
                if (angle > MIN_TURN) {
                    bullet.setDeltaMovement(CorrectionCone.turn(direction, aim, cosine, angle, speed));
                    bullet.needsSync = true;
                    budget -= angle;
                }
                return budget > MIN_TURN;
            }
        }
    }
}
