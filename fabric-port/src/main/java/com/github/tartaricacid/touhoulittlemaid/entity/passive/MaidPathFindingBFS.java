package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation.ICachedEvaluator;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation.MaidNodeEvaluator;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation.MaidSearchRegion;
import com.github.tartaricacid.touhoulittlemaid.util.CenterOffsetBlockPosSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.PathType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.function.Predicate;

/**
 * BFS版的寻路算法，用于计算从中心开始扩散的若干个点到中心点的可达性
 */
public class MaidPathFindingBFS {
    private static final int ROOM_LIMIT = 128;
    private final Node[] tmpNode = new Node[20];
    private final CenterOffsetBlockPosSet cachePos;
    private final Queue<Node> queueNode = new ArrayDeque<>();
    private final NodeEvaluator nodeEvaluator;
    private final BlockPos centerPos;
    private final double maxDistanceSqr;
    private final int verticalSearchRange;

    private boolean isFinished = false;
    private boolean started;

    public MaidPathFindingBFS(NodeEvaluator nodeEvaluator, ServerLevel level, EntityMaid maid) {
        this(nodeEvaluator, level, maid, maid.searchRadius(), 7);
    }

    public MaidPathFindingBFS(NodeEvaluator nodeEvaluator, ServerLevel level, EntityMaid maid, float maxDistance, int verticalSearchRange) {
        this(nodeEvaluator, level, maid,
                maid.hasHome() ? maid.getHomePosition() : maid.blockPosition(),
                maxDistance, verticalSearchRange);
    }

    @SuppressWarnings("all")
    public MaidPathFindingBFS(NodeEvaluator nodeEvaluator, ServerLevel level, EntityMaid maid, BlockPos centerPos, float maxDistance, int verticalSearchRange) {
        this.nodeEvaluator = nodeEvaluator;
        this.centerPos = centerPos;
        this.maxDistanceSqr = (double) maxDistance * maxDistance;
        this.verticalSearchRange = verticalSearchRange;

        int offset = (int) Math.ceil(maxDistance);
        PathNavigationRegion region = new MaidSearchRegion(level,
                centerPos.offset(-offset, -verticalSearchRange, -offset),
                centerPos.offset(offset, verticalSearchRange, offset));
        this.cachePos = new CenterOffsetBlockPosSet(
                offset + 1, verticalSearchRange + 1, offset + 1,
                centerPos.getX(), centerPos.getY(), centerPos.getZ()
        );
        if (nodeEvaluator instanceof ICachedEvaluator ice) {
            ice.init(offset, verticalSearchRange, offset, centerPos.getX(), centerPos.getY(), centerPos.getZ());
        }
        nodeEvaluator.prepare(region, maid);
        Node start = nodeEvaluator.getStart();
        if (start != null) {
            this.cachePos.markVis(start.x, start.y, start.z);
            this.queueNode.add(start);
        }
    }

    /**
     * 从可用站位反查小房间的出口。只把静态完整碰撞箱当墙，门、台阶、流体都从宽判断。
     * 一旦遇到未加载区块、未知寻路器或超过局部预算，就交给正常导航。
     */
    public static boolean mayApproach(ServerLevel level, EntityMaid maid, Set<BlockPos> stands) {
        if (stands.isEmpty()) return false;
        var start = maid.blockPosition();
        if (stands.size() >= ROOM_LIMIT || stands.contains(start)
                || maid.getNavigation().getNodeEvaluator().getClass() != MaidNodeEvaluator.class) return true;
        // 开阔地只需几次普通读取，不创建搜索表。
        var cursor = new BlockPos.MutableBlockPos();
        var first = stands.iterator().next();
        for (var side : Direction.Plane.HORIZONTAL) {
            cursor.set(first);
            for (int i = 1; i <= 4; i++) {
                cursor.move(side);
                if (!level.isLoaded(cursor)) return true;
                if (!level.getBlockState(cursor).isAir()) break;
                if (i == 4) return true;
            }
        }
        var seen = new LongOpenHashSet(64);
        long[] cells = new long[ROOM_LIMIT];
        int end = 0;
        for (var stand : stands) {
            cells[end++] = stand.asLong();
            seen.add(stand.asLong());
        }
        int rise = 1 + (int) Math.ceil(Math.max(1, maid.maxUpStep()));
        for (int i = 0; i < end; i++) {
            long cell = cells[i];
            int y = BlockPos.getY(cell);
            int ceiling = start.getY() + rise;
            // 允许从较高的相邻列跳下。在露天围墙上方，地面导航不能凭空从低处横移过来。
            // WORLD_SURFACE 包含梯子、树叶和水，比只考虑实心支撑更保守。
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    long next = BlockPos.offset(cell, dx, 0, dz);
                    cursor.set(next);
                    if (y >= start.getY() + rise) {
                        int x = cursor.getX(), z = cursor.getZ();
                        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                        if (chunk == null || !chunk.hasPrimedHeightmap(Heightmap.Types.WORLD_SURFACE)) return true;
                        int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15) + rise;
                        ceiling = Math.max(ceiling, top);
                        if (y > top && y > start.getY() + rise) continue;
                    }
                    if (!seen.add(next)) continue;
                    if (cursor.equals(start) || !level.isLoaded(cursor)) return true;
                    if (!solid(level, cursor)) {
                        cells[end++] = next;
                        if (end == ROOM_LIMIT) return true;
                    }
                }
            }
            for (int dy = -1; dy <= 1; dy += 2) {
                if (dy > 0 && y >= ceiling) break;
                long next = BlockPos.offset(cell, 0, dy, 0);
                if (!seen.add(next)) continue;
                cursor.set(next);
                if (cursor.equals(start)) return true;
                if (!solid(level, cursor)) {
                    cells[end++] = next;
                    if (end == ROOM_LIMIT) return true;
                }
            }
        }
        return false;
    }

    private static boolean solid(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return !state.getBlock().hasDynamicShape() && state.isCollisionShapeFullBlock(level, pos);
    }

    public boolean canPathReach(BlockPos pos) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        while (!cachePos.isVis(x, y, z) && !cachePos.isVis(x, y + 1, z)) {
            if (searchStep() == null) return false;
        }
        return true;
    }

    /** 多个可用落脚点同时参与同一次 BFS，避免先为不可站立的作物格扫完整张图。 */
    @Nullable
    public BlockPos approach(BlockPos target, int radius, Predicate<BlockPos> canStand) {
        // 只为第一个较远的地面目标尝试一次。局部核验失败时，队列和已访问集合仍是完整 BFS 的初始状态。
        if (!started && !isFinished && nodeEvaluator.getClass() == MaidNodeEvaluator.class) {
            started = true;
            var stand = directApproach(target, radius, canStand);
            if (stand != null) return stand;
        }
        // 同一轮搜索前一个候选点可能已让 BFS 经过这里。
        for (var pos : BlockPos.withinManhattan(target, radius, radius, radius)) {
            int dx = pos.getX() - centerPos.getX(), dz = pos.getZ() - centerPos.getZ();
            if (dx * dx + dz * dz > maxDistanceSqr || Math.abs(pos.getY() - centerPos.getY()) > verticalSearchRange) continue;
            if (cachePos.isVis(pos) && canStand.test(pos)) return pos.immutable();
        }
        for (Node node; (node = searchStep()) != null;) {
            if (Math.abs(node.x - target.getX()) > radius || Math.abs(node.z - target.getZ()) > radius
                    || Math.abs(node.y - target.getY()) > radius) continue;
            var pos = node.asBlockPos();
            if (canStand.test(pos)) return pos;
        }
        return null;
    }

    /** 平地只沿寻路器认可的零惩罚邻格前进，最多 64 步。障碍、台阶和水域仍可走原有的绕路搜索。 */
    @Nullable
    private BlockPos directApproach(BlockPos target, int radius, Predicate<BlockPos> canStand) {
        Node node = queueNode.peek();
        if (node == null || Math.abs(node.y - target.getY()) > radius
                || Math.abs(node.y - centerPos.getY()) > verticalSearchRange) return null;
        int dx = target.getX() - node.x, dz = target.getZ() - node.z;
        int length = Math.max(Math.abs(dx), Math.abs(dz));
        if (length <= radius || length > 64) return null;
        for (int step = 0; step < length; step++) {
            int x = node.x + Integer.signum(dx), z = node.z + Integer.signum(dz);
            int cx = x - centerPos.getX(), cz = z - centerPos.getZ();
            if (cx * cx + cz * cz > maxDistanceSqr) return null;
            int count = nodeEvaluator.getNeighbors(tmpNode, node);
            Node next = null;
            for (int i = 0; i < count; i++) {
                var adjacent = tmpNode[i];
                if (adjacent.x == x && adjacent.y == node.y && adjacent.z == z
                        && adjacent.type == PathType.WALKABLE && adjacent.costMalus == 0) {
                    next = adjacent;
                    break;
                }
            }
            if (next == null) return null;
            node = next;
            dx = target.getX() - node.x;
            dz = target.getZ() - node.z;
            if (Math.abs(dx) <= radius && Math.abs(dz) <= radius) {
                var pos = node.asBlockPos();
                if (canStand.test(pos)) return pos;
            }
        }
        return null;
    }

    @Nullable
    private Node searchStep() {
        if (isFinished) return null;
        started = true;
        Node node = queueNode.poll();
        if (node == null) {
            isFinished = true;
            return null;
        }
        int neighbors = nodeEvaluator.getNeighbors(tmpNode, node);
        for (int i = 0; i < neighbors; i++) {
            Node next = tmpNode[i];
            if (cachePos.isVis(next.x, next.y, next.z)) continue;
            int dy = next.y - centerPos.getY();
            if (dy < -verticalSearchRange || dy > verticalSearchRange) continue;
            int dx = next.x - centerPos.getX(), dz = next.z - centerPos.getZ();
            if (dx * dx + dz * dz > maxDistanceSqr) continue;
            cachePos.markVis(next.x, next.y, next.z);
            if (nodeEvaluator instanceof ICachedEvaluator ice) ice.markVis(next.asBlockPos());
            queueNode.add(next);
        }
        return node;
    }

    public Optional<BlockPos> find(Predicate<BlockPos> predicate) {
        for (Node next; (next = searchStep()) != null;) {
            BlockPos pos = next.asBlockPos();
            if (predicate.test(pos)) return Optional.of(pos);
        }
        return Optional.empty();
    }

    public void finish() {
        this.isFinished = true;
        this.nodeEvaluator.done();
    }
}
