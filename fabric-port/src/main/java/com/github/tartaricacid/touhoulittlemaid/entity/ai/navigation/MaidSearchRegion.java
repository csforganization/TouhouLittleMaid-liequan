package com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation;

import net.fabricmc.fabric.api.registry.LandPathTypeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import org.jetbrains.annotations.Nullable;

/** 只在一轮工作或换气 BFS 中使用。搜索结束后随寻路上下文释放。 */
public final class MaidSearchRegion extends PathNavigationRegion {
    private int walkableChecks;
    private @Nullable NeighborTypes neighbors;
    private @Nullable BlockState missingBlock;
    private @Nullable FluidState missingFluid;

    public MaidSearchRegion(ServerLevel level, BlockPos min, BlockPos max) {
        super(level, min, max);
    }

    // 边缘检查会越界。原版每次读取缺失区块都要构造一个 EmptyLevelChunk。
    // 仅复用首次读到的空值，已加载区块和建筑高度以外的读操作仍交给原实现。
    private boolean missing(BlockPos pos) {
        int x = SectionPos.blockToSectionCoord(pos.getX()) - centerX;
        int z = SectionPos.blockToSectionCoord(pos.getZ()) - centerZ;
        return x < 0 || x >= chunks.length || z < 0 || z >= chunks[x].length || chunks[x][z] == null;
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        if (!missing(pos) || isOutsideBuildHeight(pos)) return super.getBlockState(pos);
        if (missingBlock != null) return missingBlock;
        BlockState state = super.getBlockState(pos);
        if (state.is(Blocks.VOID_AIR) || state.is(Blocks.AIR)) missingBlock = state;
        return state;
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        if (!missing(pos) || isOutsideBuildHeight(pos)) return super.getFluidState(pos);
        if (missingFluid != null) return missingFluid;
        FluidState state = super.getFluidState(pos);
        if (state.is(Fluids.EMPTY)) missingFluid = state;
        return state;
    }

    // 一次 BFS 中相邻的落脚点会反复查询同一批方块。短路径不建表，跨搜索不复用。
    PathfindingContext neighbors(PathfindingContext context, Mob mob) {
        if (neighbors == null) {
            if (++walkableChecks <= 16) return context;
            neighbors = new NeighborTypes(context, mob);
        }
        return neighbors;
    }

    private static final class NeighborTypes extends PathfindingContext {
        private static final int SIZE = 256;
        private final long[] keys = new long[SIZE];
        private final PathType[] types = new PathType[SIZE];
        private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        private final PathfindingContext source;

        NeighborTypes(PathfindingContext source, Mob mob) {
            super(source.level(), mob);
            this.source = source;
        }

        @Override
        public PathType getPathTypeFromState(int x, int y, int z) {
            int index = (73 * x + 31 * z + y) & (SIZE - 1);
            long key = BlockPos.asLong(x, y, z);
            if (keys[index] == key && types[index] != null) return types[index];
            // 只记入这次同步搜索的静态结果。动态提供者可能在方块状态不变时也返回不同结果。
            PathType type = source.getPathTypeFromState(x, y, z);
            BlockState state = source.getBlockState(cursor.set(x, y, z));
            if (!(LandPathTypeRegistry.getPathTypeProvider(state.getBlock()) instanceof LandPathTypeRegistry.DynamicPathTypeProvider)) {
                keys[index] = key;
                types[index] = type;
            }
            return type;
        }
    }
}
