package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.google.common.collect.ImmutableMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.Map;

public abstract class MaidMoveToBlockTask extends MaidCheckRateTask {
    private static final int MAX_DELAY_TIME = 120;
    private final float movementSpeed;
    private final int verticalSearchRange;
    protected int verticalSearchStart;
    /**
     * 最近工作点标志位（用于记录当前工作的方块位置，缓存下来便于下次在该点附近工作）
     */
    private BlockPos currentWorkPos;
    private BlockPos lastRow;
    private SearchCursor cursor;

    // 只保存下一圈的坐标。每次继续都从当前世界、工作范围和库存重新取值，不把寻路器和区块带到下一刻。
    private record SearchCursor(ResourceKey<Level> dimension, BlockPos center, int range, int y, int ring,
                                boolean waitingForGround) {}

    public MaidMoveToBlockTask(float movementSpeed) {
        this(movementSpeed, 1);
    }

    public MaidMoveToBlockTask(float movementSpeed, int verticalSearchRange) {
        this(
                ImmutableMap.of(
                        MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT,
                        InitBrains.TARGET_POS, MemoryStatus.VALUE_ABSENT
                ),
                movementSpeed, verticalSearchRange
        );
    }

    public MaidMoveToBlockTask(Map<MemoryModuleType<?>, MemoryStatus> requiredMemoryStateIn, float movementSpeed, int verticalSearchRange) {
        super(requiredMemoryStateIn);
        this.movementSpeed = movementSpeed;
        this.verticalSearchRange = verticalSearchRange;
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    protected final void searchForDestination(ServerLevel worldIn, EntityMaid maid) {
        searchForDestination(worldIn, maid, MaidBlockTarget.Kind.GENERIC);
    }

    public boolean searching() {
        return cursor != null;
    }

    /** 普通分片下一刻继续。等落地也保留进度并让闲逛让路，但仍遵守原有的重试间隔。 */
    final boolean continueWithoutDelay() {
        return cursor != null && !cursor.waitingForGround;
    }

    final void cancelSearch() {
        cursor = null;
    }

    boolean splitSearch() {
        return false;
    }

    final void searchForDestination(ServerLevel worldIn, EntityMaid maid, MaidBlockTarget.Kind kind) {
        boolean homeMode = maid.hasHome();
        var owner = homeMode ? null : maid.getOwner();
        if (!homeMode) cursor = null;
        if (!homeMode && owner == null) {
            currentWorkPos = lastRow = null;
            return;
        }
        int range = getHorizontalSearchRange(maid);
        if (kind == MaidBlockTarget.Kind.FARM) {
            if (cursor != null && (cursor.dimension != worldIn.dimension() || cursor.range != range
                    || !cursor.center.equals(maid.getBrainSearchPos()))) cursor = null;
            // 缓存的是土壤坐标。局部查找从上方的作物层开始，避免每走一格就把搜索中心向下移一格。
            var previous = currentWorkPos;
            var local = previous == null ? lastRow : previous;
            lastRow = null;
            if (cursor == null && local != null && maid.isWithinHome(local) && local.closerToCenterThan(maid.position(), 6)) {
                if (search(worldIn, maid, kind, local.above(), Math.min(4, range), owner)) return;
                if (previous == null) return;
            }
            // 最近一行查完后从 Home 重新覆盖田地另一端。只对刚刚命中过的田地补一次低成本复查。
            if (!search(worldIn, maid, kind, maid.getBrainSearchPos(), range, owner) && previous != null) {
                currentWorkPos = null;
                lastRow = previous;
                setNextCheckTickCount(24 + Math.floorMod(maid.getId(), 7));
            }
            return;
        }
        BlockPos center = getWorkSearchPos(maid, kind);
        if (!search(worldIn, maid, kind, center, range, owner)) currentWorkPos = null;
    }

    private boolean search(ServerLevel worldIn, EntityMaid maid, MaidBlockTarget.Kind kind, BlockPos center, int range,
                           @Nullable net.minecraft.world.entity.LivingEntity owner) {
        boolean homeMode = owner == null;
        BlockPos home = maid.getHomePosition();
        int radius = maid.getHomeRadius();
        double radiusSqr = (double) radius * radius;
        var candidates = candidateSections(worldIn, center, range, verticalSearchRange);
        boolean torch = kind == MaidBlockTarget.Kind.TORCH;
        boolean split = homeMode && range >= 16 && (torch || kind == MaidBlockTarget.Kind.FARM && splitSearch());
        var resume = split && cursor != null && cursor.dimension == worldIn.dimension()
                && cursor.range == range && cursor.center.equals(center) ? cursor : null;
        cursor = null;
        if (candidates != null && candidates.isEmpty()) return false;
        var pos = new BlockPos.MutableBlockPos();
        boolean loaded = worldIn.hasChunksAt(center.getX() - range, center.getZ() - range,
                center.getX() + range, center.getZ() + range);
        MaidPathFindingBFS paths = null;
        try {
            int remaining = 2048;
            for (int y = resume == null ? verticalSearchStart : resume.y; y <= verticalSearchRange; y = y > 0 ? -y : 1 - y) {
                if (candidates != null && !candidates.hasSectionAtY(center.getY() + y - 1)
                        && (torch || !candidates.hasSectionAtY(center.getY() + y))) {
                    resume = null;
                    continue;
                }
                for (int i = resume == null ? 0 : resume.ring; i < range; ++i) {
                    // 照明和普通农场按完整同心圈分批，不重复建本轮已经展开的可达性地图。
                    if (split && paths == null && (remaining -= Math.max(1, 8 * i)) < 0) {
                        cursor = new SearchCursor(worldIn.dimension(), center.immutable(), range, y, i, false);
                        return true;
                    }
                    for (int x = 0; x <= i; x = x > 0 ? -x : 1 - x) {
                        for (int z = x < i && x > -i ? i : 0; z <= i; z = z > 0 ? -z : 1 - z) {
                            pos.setWithOffset(center, x, y - 1, z);
                            if (homeMode ? home.distSqr(pos) >= radiusSqr : !pos.closerToCenterThan(owner.position(), 8)) continue;
                            if (candidates != null && !(torch ? candidates.maySupportTorch(pos) : candidates.mayFarm(pos))) continue;
                            if ((!loaded && !worldIn.isLoaded(pos)) || !shouldMoveTo(worldIn, maid, pos)) continue;
                            BlockPos stand = pos;
                            boolean here = withinReach(maid, pos);
                            if (!here) {
                                // 普通农务和照明在起跳或落地前暂缓建图，不干涉其他模组的自定义导航。
                                if ((torch || kind == MaidBlockTarget.Kind.FARM) && !maid.onGround()
                                        && !maid.isInWater() && !maid.isPassenger()) {
                                    // 恢复时从当前圈开始，复核最新的亮度、作物、背包和地形。
                                    cursor = new SearchCursor(worldIn.dimension(), center.immutable(), range, y, i, true);
                                    setNextCheckTickCount(maid.getRandom().nextIntBetweenInclusive(3, 6));
                                    return true;
                                }
                                if (paths == null) paths = getOrCreateArrivalMap(worldIn, maid);
                                stand = destination(maid, paths, pos);
                                if (stand == null) continue;
                            }
                            var target = new MaidBlockTarget(pos, kind, stand);
                            maid.getBrain().setMemory(MemoryModuleType.LOOK_TARGET, target);
                            // 站在原地就够得到时，不让导航再朝着树干、土壤或食物方块起步。
                            if (!here) maid.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(target.route(), movementSpeed, 0));
                            maid.getBrain().setMemory(InitBrains.TARGET_POS, target);
                            currentWorkPos = target.currentBlockPosition();
                            setNextCheckTickCount(switch (kind) {
                                case FARM, TORCH -> maid.getRandom().nextIntBetweenInclusive(4, 7);
                                case EDIBLE -> maid.getRandom().nextIntBetweenInclusive(0, 100);
                                default -> 5;
                            });
                            return true;
                        }
                    }
                }
                resume = null;
            }
            return false;
        } finally {
            if (paths != null) clearCurrentArrivalMap(paths);
        }
    }

    // 可选的保守预筛。只有基底或上方一格必含某类方块的任务才能使用。
    @Nullable
    MaidWorkSections candidateSections(ServerLevel level, BlockPos center, int range, int height) {
        return null;
    }

    /**
     * 获取水平搜索范围
     */
    protected int getHorizontalSearchRange(EntityMaid maid) {
        return (int) maid.getHomeRadius();
    }

    protected void clearCurrentArrivalMap(MaidPathFindingBFS pathFinding) {
        pathFinding.finish();
    }

    /**
     * 获取可达性地图的寻路对象
     */
    protected MaidPathFindingBFS getOrCreateArrivalMap(ServerLevel worldIn, EntityMaid maid) {
        return new MaidPathFindingBFS(maid.getNavigation().getNodeEvaluator(), worldIn, maid);
    }

    // 获取工作的搜寻中心点
    private BlockPos getWorkSearchPos(EntityMaid maid, MaidBlockTarget.Kind kind) {
        if (!maid.hasHome()) return maid.blockPosition();
        if (currentWorkPos == null || !maid.isWithinHome(currentWorkPos)) return maid.getHomePosition();
        // 照明缓存的是火把下面的支撑点，下轮仍从火把这一层开始。
        return kind == MaidBlockTarget.Kind.TORCH ? currentWorkPos.above() : currentWorkPos;
    }

    /**
     * 判定条件
     *
     * @param worldIn  当前实体所处的 world
     * @param entityIn 当前需要移动的实体
     * @param pos      当前检索的 chestPos
     * @return 是否符合判定条件
     */
    protected abstract boolean shouldMoveTo(ServerLevel worldIn, EntityMaid entityIn, BlockPos pos);

    protected boolean withinReach(EntityMaid maid, BlockPos pos) {
        return false;
    }

    @Nullable
    protected BlockPos destination(EntityMaid maid, MaidPathFindingBFS paths, BlockPos pos) {
        return checkPathReach(maid, paths, pos) ? pos : null;
    }

    protected boolean checkPathReach(EntityMaid maid, MaidPathFindingBFS pathFinding, BlockPos pos) {
        return pathFinding.canPathReach(pos);
    }
}
