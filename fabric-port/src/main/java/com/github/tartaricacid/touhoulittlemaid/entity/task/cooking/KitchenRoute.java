package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;

/** 保持同一条路线直到够到厨具。只收回本工作设置的移动目标。 */
final class KitchenRoute {
    private WalkTarget walk;
    private BlockPos destination;
    private int slot;
    private int attempts;
    private long deadline;

    boolean active() {
        return walk != null;
    }

    int slot() {
        return slot;
    }

    static BlockPos center(EntityMaid maid) {
        if (maid.hasHome()) return maid.getHomePosition();
        var owner = maid.getOwner();
        return owner == null || owner.level() != maid.level() ? maid.blockPosition() : owner.blockPosition();
    }

    static boolean inRange(EntityMaid maid, BlockPos pos) {
        return maid.isWithinHome(pos) && pos.closerThan(center(maid), Math.clamp(maid.getHomeRadius(), 4, 32) + 1);
    }

    static boolean near(ServerLevel level, EntityMaid maid, BlockPos pos) {
        return pos.closerToCenterThan(maid.position(), 3.5) && visiblePart(maid, maid.getEyePosition(), pos) != null;
    }

    /** 只认射线最先碰到的那一格。石磨外圈也能投料，但必须属于这台厨具。 */
    static @Nullable BlockPos visiblePart(EntityMaid maid, Vec3 eye, BlockPos station) {
        var hit = MaidInteraction.clip(maid, eye, station, Vec3.atCenterOf(station));
        if (hit == null) return null;
        var part = hit.getBlockPos();
        if (hit.getType() == HitResult.Type.MISS || station.equals(part)) return station;
        // 酒桶宽三格，投料口在顶面正中。仅允许同一桶的上沿挡住桶口，不能越过外墙或另一只桶。
        if (Kitchen.Kind.TAVERN_BARREL.block.equals(net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(maid.level().getBlockState(station).getBlock()))) {
            var origin = Kitchen.Kind.station(maid.level(), station);
            if (station.equals(origin.above(2)) && origin.equals(Kitchen.Kind.station(maid.level(), part))
                    && TavernKitchen.rim(maid, eye, station) != null) return station;
        }
        if (part.getY() != station.getY() || Math.abs(part.getX() - station.getX()) > 1
                || Math.abs(part.getZ() - station.getZ()) > 1 || !maid.isWithinHome(part)) return null;
        return Kitchen.Kind.station(maid.level(), part).equals(station) ? part : null;
    }

    private static boolean safe(ServerLevel level, EntityMaid maid, BlockPos feet) {
        if (!level.isLoaded(feet) || !level.getWorldBorder().isWithinBounds(feet) || !inRange(maid, feet)) return false;
        var below = feet.below();
        return level.getFluidState(feet).isEmpty() && level.getFluidState(below).isEmpty()
                && level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)
                && !level.getBlockState(below).is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
                && level.noCollision(maid, maid.getBoundingBox().move(Vec3.atBottomCenterOf(feet).subtract(maid.position())));
    }

    static BlockPos stand(ServerLevel level, EntityMaid maid, BlockPos station) {
        return near(level, maid, station) ? maid.blockPosition() : standBeside(level, maid, station);
    }

    private static BlockPos standBeside(ServerLevel level, EntityMaid maid, BlockPos station) {
        var candidates = new LinkedHashSet<BlockPos>();
        for (var feet : BlockPos.withinManhattan(station, 2, 2, 2)) {
            if (feet.getX() == station.getX() && feet.getZ() == station.getZ()
                    || feet.equals(maid.blockPosition()) || !safe(level, maid, feet)) continue;
            Vec3 point = Vec3.atBottomCenterOf(feet);
            if (station.closerToCenterThan(point, 3.3) && visiblePart(maid, point.add(0, maid.getEyeHeight(), 0), station) != null) {
                candidates.add(feet.immutable());
            }
        }
        // 低架会遮住近处的视线。没有就近站位时才尝试后退一格，仍共用一次寻路。
        if (candidates.isEmpty()) {
            for (var side : Direction.Plane.HORIZONTAL) {
                var feet = station.relative(side, 3);
                if (feet.equals(maid.blockPosition()) || !safe(level, maid, feet)) continue;
                var eye = Vec3.atBottomCenterOf(feet).add(0, maid.getEyeHeight(), 0);
                if (visiblePart(maid, eye, station) != null) candidates.add(feet);
            }
        }
        if (!MaidPathFindingBFS.mayApproach(level, maid, candidates)) return null;
        var path = maid.getNavigation().createPath(candidates, 0);
        return path != null && path.canReach() && candidates.contains(path.getTarget()) ? path.getTarget() : null;
    }

    boolean approach(ServerLevel level, EntityMaid maid, int slot, BlockPos station) {
        if (walk != null && (slot != this.slot || !station.equals(destination))) stop(maid);
        if (walk == null) {
            this.slot = slot;
            destination = station;
            attempts = 0;
            deadline = level.getGameTime() + 240;
        } else if (level.getGameTime() > deadline) {
            return false;
        } else if (maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == walk
                && safe(level, maid, walk.getTarget().currentBlockPosition())) {
            return true;
        }
        if (++attempts > 3) return false;
        // 调用者已确认当前位置不可用。即便看得见龙头，也可能正踩在待放酒瓶的位置。
        var feet = standBeside(level, maid, station);
        if (feet == null) return false;
        walk = new WalkTarget(feet, 0.65f, 0);
        maid.getBrain().setMemory(MemoryModuleType.WALK_TARGET, walk);
        return true;
    }

    void stop(EntityMaid maid) {
        if (walk == null) return;
        if (maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == walk) {
            maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            maid.getNavigation().stop();
        }
        walk = null;
        destination = null;
    }
}
