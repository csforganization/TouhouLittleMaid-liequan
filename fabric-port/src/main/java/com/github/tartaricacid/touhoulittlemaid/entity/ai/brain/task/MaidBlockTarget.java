package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCocoa;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.behavior.PositionTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.function.Consumer;

/** 一次搜索的目标。工作和偷吃会同时运行，坐标或上次的偷吃动作不能说明目标属于谁。 */
final class MaidBlockTarget extends BlockPosTracker {
    enum Kind { GENERIC, FARM, TORCH, EDIBLE, LIQUID, COOKING }

    private final Kind kind;
    private final PositionTracker route;

    MaidBlockTarget(BlockPos pos, Kind kind) {
        this(pos, kind, pos);
    }

    MaidBlockTarget(BlockPos pos, Kind kind, BlockPos stand) {
        super(pos.immutable());
        this.kind = kind;
        this.route = stand.equals(pos) ? this : new BlockPosTracker(stand.immutable());
    }

    PositionTracker route() {
        return route;
    }

    boolean isLiquid() {
        return kind == Kind.LIQUID;
    }

    static boolean inReach(EntityMaid maid, BlockPos pos, double distance) {
        return pos.closerToCenterThan(maid.position(), distance) && MaidInteraction.visible(maid, maid.getEyePosition(), pos);
    }

    /** 插火把、摆点心和采蜜可以从旁边操作，不需要走到方块内部或站上柜子。 */
    @Nullable
    static BlockPos approach(EntityMaid maid, MaidPathFindingBFS paths, BlockPos pos, double distance) {
        double reach = distance - 0.15;
        return paths.approach(pos, (int) Math.ceil(distance), feet -> {
            if (pos.distToCenterSqr(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5) >= reach * reach
                    || !maid.isWithinHome(feet) || !maid.level().isLoaded(feet)
                    || !maid.level().getWorldBorder().isWithinBounds(feet)
                    || !maid.level().getFluidState(feet).isEmpty() || !maid.level().getFluidState(feet.above()).isEmpty()) return false;
            var eye = new Vec3(feet.getX() + 0.5, feet.getY() + (double) maid.getEyeHeight(), feet.getZ() + 0.5);
            return MaidInteraction.visible(maid, eye, pos);
        });
    }

    static boolean farmInReach(EntityMaid maid, BlockPos base, double distance) {
        // 记忆中保存的是种植基底。站在瓜上、雪层上时应量到作物本身，不能多算脚下那一格。
        var crop = base.above();
        return maid.getTask() instanceof TaskNormalFarm || maid.getTask() instanceof TaskCocoa
                ? MaidFarmMoveTask.inReach(maid, crop, distance)
                : inReach(maid, crop, distance);
    }

    static boolean arrived(EntityMaid maid, Kind kind, double distance) {
        var brain = maid.getBrain();
        var target = brain.getMemory(InitBrains.TARGET_POS).orElse(null);
        if (!(target instanceof MaidBlockTarget block) || block.kind != kind) {
            return false;
        }
        var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        var pos = block.currentBlockPosition();
        boolean close = switch (kind) {
            case TORCH -> inReach(maid, pos.above(), distance);
            case EDIBLE -> inReach(maid, pos, distance);
            case FARM -> farmInReach(maid, pos, distance);
            default -> maid.distanceToSqr(block.currentPosition()) <= distance * distance;
        };
        // 到达后导航可以已结束；改道则不再执行旧任务，即便新目标坐标相同。
        if (walk == null ? !close : walk.getTarget() != block.route) {
            brain.eraseMemory(InitBrains.TARGET_POS);
            clearLook(maid, block);
            return false;
        }
        return close;
    }

    private static void clearLook(EntityMaid maid, PositionTracker target) {
        var brain = maid.getBrain();
        if (brain.getMemory(MemoryModuleType.LOOK_TARGET).orElse(null) == target) {
            brain.eraseMemory(MemoryModuleType.LOOK_TARGET);
        }
    }

    /** 走到够得着的位置就停下准备，不能让旧路线继续把女仆带上瓜顶。其他任务的新路线原样保留。 */
    static void stopApproach(EntityMaid maid, PositionTracker target) {
        var brain = maid.getBrain();
        var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        if (walk != null && walk.getTarget() == (target instanceof MaidBlockTarget block ? block.route : target)) {
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            maid.getNavigation().stop();
        }
    }

    static void clear(EntityMaid maid, PositionTracker target) {
        var brain = maid.getBrain();
        clearLook(maid, target);
        if (brain.getMemory(InitBrains.TARGET_POS).orElse(null) == target) brain.eraseMemory(InitBrains.TARGET_POS);
        stopApproach(maid, target);
    }

    static void use(EntityMaid maid, Consumer<BlockPos> action) {
        var target = maid.getBrain().getMemory(InitBrains.TARGET_POS).orElse(null);
        if (target != null) {
            action.accept(target.currentBlockPosition());
            clear(maid, target);
        }
    }
}
