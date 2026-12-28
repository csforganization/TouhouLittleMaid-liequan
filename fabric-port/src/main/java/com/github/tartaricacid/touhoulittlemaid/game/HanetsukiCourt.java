package com.github.tartaricacid.touhoulittlemaid.game;

import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;

final class HanetsukiCourt {
    enum Action { HIT, PICKUP, SERVE }

    private HanetsukiCourt() {}

    static double uphill(double from, double to) {
        return Math.clamp(to - from, 0.0, 1.25);
    }

    static Vec3 contact(EntityMaid maid, Entity ball, double opponentY) {
        // 高处的对手发球时提前迎球，避免一直退到回球已够不到坡顶的位置。
        double eye = maid.getEyeHeight();
        Vec3 point = predict(ball, maid.getY() + eye + uphill(maid.getY(), opponentY));
        var stand = ground(maid, BlockPos.containing(point.x, maid.getY(), point.z));
        if (stand != null && Math.abs(stand.y - maid.getY()) > 0.25) {
            point = predict(ball, stand.y + eye + uphill(stand.y, opponentY));
        }
        return point;
    }

    private static Vec3 predict(Entity ball, double height) {
        Vec3 velocity = ball.getDeltaMovement();
        double x = ball.getX(), y = ball.getY(), z = ball.getZ();
        double vx = velocity.x, vy = velocity.y, vz = velocity.z;
        for (int i = 0; i < 60; i++) {
            vx *= 0.97;
            vy = Math.max(-0.42, vy * 0.97 - 0.032);
            vz *= 0.97;
            x += vx;
            y += vy;
            z += vz;
            if (vy < 0 && y <= height) break;
        }
        return new Vec3(x, y, z);
    }

    // 寻路节点在支撑方块上方，脚底却可能落在半砖、台阶或土径内部。
    private record Stand(BlockPos node, double y) {
        Vec3 center() {
            return new Vec3(node.getX() + 0.5, y, node.getZ() + 0.5);
        }
    }

    private static Stand ground(EntityMaid maid, BlockPos column) {
        var level = maid.level();
        if (!level.isLoaded(column) || !level.getWorldBorder().isWithinBounds(column)) return null;
        for (int i = 0; i <= 2 * (HanetsukiGame.HEIGHT + 1); i++) {
            int dy = i % 2 == 0 ? -i / 2 : (i + 1) / 2;
            BlockPos feet = column.above(dy);
            BlockPos base = feet.below();
            var state = level.getBlockState(base);
            if (state.isAir() || !state.getFluidState().isEmpty() || state.is(TagBlock.MAID_AVOID_BLOCK)
                    || !level.getFluidState(feet).isEmpty() || !level.getFluidState(feet.above()).isEmpty()) continue;
            double top = state.getCollisionShape(level, base).max(Direction.Axis.Y, 0.5, 0.5);
            if (top <= 0 || top > 1) continue;
            Stand stand = new Stand(feet, base.getY() + top);
            if (Math.abs(stand.y - maid.getY()) <= HanetsukiGame.HEIGHT + 1.5
                    && level.noBlockCollision(maid, maid.getBoundingBox().move(stand.center().subtract(maid.position())))) {
                return stand;
            }
        }
        return null;
    }

    static BlockPos destination(EntityMaid maid, Vec3 point, Action action) {
        var origin = BlockPos.containing(point.x, action == Action.HIT ? point.y - maid.getEyeHeight() : point.y, point.z);
        var navigation = maid.getNavigation();
        Stand direct = ground(maid, origin);
        if (direct != null && usable(maid, direct, point, action)) {
            var path = navigation.createPath(direct.node, 0);
            if (path != null && path.canReach()) return direct.node;
        }
        // 落在边沿或不能站立的格子时，从能触及球的邻格里选一条可达路线。
        var alternatives = new HashSet<BlockPos>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                var stand = ground(maid, origin.offset(dx, 0, dz));
                if (stand != null && usable(maid, stand, point, action)) alternatives.add(stand.node);
            }
        }
        if (alternatives.isEmpty()) return null;
        var path = navigation.createPath(alternatives, 0);
        return path != null && path.canReach() ? path.getTarget() : null;
    }

    private static boolean usable(EntityMaid maid, Stand stand, Vec3 point, Action action) {
        if (action == Action.SERVE) return true;
        Vec3 center = stand.center();
        if (action == Action.HIT) return center.subtract(point).horizontalDistanceSqr() <= 2.15 * 2.15;
        if (center.distanceToSqr(point) > 2.25) return false;
        Vec3 eye = center.add(0, maid.getEyeHeight(), 0);
        return maid.level().clip(new ClipContext(eye, point.add(0, 0.1, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, maid)).getType() == HitResult.Type.MISS;
    }
}
