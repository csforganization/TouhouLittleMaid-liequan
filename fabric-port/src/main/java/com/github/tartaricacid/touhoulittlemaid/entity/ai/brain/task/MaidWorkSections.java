package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import javax.annotation.Nullable;
import java.util.IdentityHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * 只在一次同步查找中使用。调色板只能用来排除整个区段，不能视为命中。
 * 按原任务顺序查询实际方块，不加载、持有或跨刻缓存区块。
 */
public final class MaidWorkSections {
    private final int minX, minY, minZ, width, depth;
    private final Predicate<BlockState> candidate;
    @Nullable
    private final Predicate<BlockState> crop;
    private IdentityHashMap<BlockState, Boolean> cropMatches;
    private LevelChunkSection[] sections;
    private IdentityHashMap<BlockState, Boolean> matches;

    public MaidWorkSections(ServerLevel level, BlockPos center, int radius, int below, int above, Predicate<BlockState> candidate) {
        this(level, center, radius, below, above, candidate, null);
    }

    MaidWorkSections(ServerLevel level, BlockPos center, int radius, int below, int above,
                     Predicate<BlockState> candidate, @Nullable Predicate<BlockState> crop) {
        this.candidate = candidate;
        this.crop = crop;
        minX = (center.getX() - radius) >> 4;
        minZ = (center.getZ() - radius) >> 4;
        minY = (center.getY() - below) >> 4;
        width = ((center.getX() + radius) >> 4) - minX + 1;
        depth = ((center.getZ() + radius) >> 4) - minZ + 1;
        int height = ((center.getY() + above) >> 4) - minY + 1;
        for (int z = 0; z < depth; z++) {
            for (int x = 0; x < width; x++) {
                var chunk = level.getChunkSource().getChunkNow(minX + x, minZ + z);
                if (chunk == null) continue;
                for (int y = 0; y < height; y++) {
                    int index = level.getSectionIndexFromSectionY(minY + y);
                    if (index < 0 || index >= chunk.getSections().length) continue;
                    var section = chunk.getSection(index);
                    int slot = (y * depth + z) * width + x;
                    if (!section.maybeHas(candidate)) {
                        if (crop == null || section.hasOnlyAir()) continue;
                        // 土壤在区段最上层时，也要看到紧邻区段里的幼苗或障碍。
                        if ((y == 0 || sections == null || sections[slot - width * depth] == null)
                                && !section.maybeHas(crop)) continue;
                    }
                    if (sections == null) sections = new LevelChunkSection[width * depth * height];
                    sections[slot] = section;
                }
            }
        }
    }

    // 工作台和独立炼药锅没有方块实体。按区段调色板过滤，只读调用方拿到的已加载区块。
    public static void blocks(ServerLevel level, LevelChunk chunk, BlockPos center, int radius, int height,
                              Predicate<BlockState> test, Consumer<BlockPos> found) {
        int x = chunk.getPos().getMinBlockX(), z = chunk.getPos().getMinBlockZ();
        int low = center.getY() - height, high = center.getY() + height;
        for (int y = low >> 4; y <= high >> 4; y++) {
            int index = level.getSectionIndexFromSectionY(y);
            if (index < 0 || index >= chunk.getSections().length) continue;
            var section = chunk.getSection(index);
            if (!section.maybeHas(test)) continue;
            int minX = Math.max(0, center.getX() - radius - x);
            int maxX = Math.min(15, center.getX() + radius - x);
            int minZ = Math.max(0, center.getZ() - radius - z);
            int maxZ = Math.min(15, center.getZ() + radius - z);
            for (int by = Math.max(low, y << 4); by <= Math.min(high, (y << 4) + 15); by++) {
                for (int bz = minZ; bz <= maxZ; bz++) {
                    for (int bx = minX; bx <= maxX; bx++) {
                        if (!test.test(section.getBlockState(bx, by & 15, bz))) continue;
                        var pos = new BlockPos(x + bx, by, z + bz);
                        if (pos.closerThan(center, radius + 1)) found.accept(pos);
                    }
                }
            }
        }
    }

    public boolean isEmpty() {
        return sections == null;
    }

    private LevelChunkSection sectionAt(int x, int y, int z) {
        return sections[(((y >> 4) - minY) * depth + (z >> 4) - minZ) * width + (x >> 4) - minX];
    }

    boolean hasSectionAtY(int y) {
        if (sections == null) return false;
        int start = ((y >> 4) - minY) * width * depth;
        for (int i = start, end = start + width * depth; i < end; i++) {
            if (sections[i] != null) return true;
        }
        return false;
    }

    // 仅用于以非空气为候选的照明搜索。实心地面内部不必再查光照或构造落点。
    boolean maySupportTorch(BlockPos pos) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        var section = sectionAt(x, y, z);
        if (section == null || section.getBlockState(x & 15, y & 15, z & 15).isAir()) return false;
        if ((y & 15) == 15) {
            section = sectionAt(x, y + 1, z);
            if (section == null) return true;
        }
        var above = section.getBlockState(x & 15, (y + 1) & 15, z & 15);
        return above.canBeReplaced() && !above.liquid();
    }

    // 限本次已筛出的候选区段。未命中的区段仍需走完整的岸边判定。
    boolean knownFluid(int x, int y, int z) {
        var section = sectionAt(x, y, z);
        return section != null && !section.getFluidState(x & 15, y & 15, z & 15).isEmpty();
    }

    boolean mayFarm(BlockPos base) {
        if (crop == null) return matches(base, 0) || matches(base, 1);
        int x = base.getX(), y = base.getY() + 1, z = base.getZ();
        var section = sectionAt(x, y, z);
        if (section != null) {
            var above = section.getBlockState(x & 15, y & 15, z & 15);
            if (!above.isAir()) {
                if (cropMatches == null) cropMatches = new IdentityHashMap<>(8);
                if (test(above, crop, cropMatches)) return true;
                // 上方既不是待采作物、水田或空藤架，又放不下种子，无需再查土壤和寻路。
                if (!above.canBeReplaced() || above.liquid()) return false;
            }
        }
        return matches(base, 0);
    }

    public boolean matches(BlockPos pos, int dy) {
        return matchingState(pos, dy) != null;
    }

    @Nullable
    BlockState matchingState(BlockPos pos, int dy) {
        if (sections == null) return null;
        var section = sectionAt(pos.getX(), pos.getY() + dy, pos.getZ());
        if (section == null) return null;
        var state = section.getBlockState(pos.getX() & 15, (pos.getY() + dy) & 15, pos.getZ() & 15);
        // 本次搜索中每种状态只复核一次。液源和炼药锅可直接区分，无需再向世界查询同一方块。
        if (state.isAir()) return null;
        if (matches == null) matches = new IdentityHashMap<>(8);
        return test(state, candidate, matches) ? state : null;
    }

    private static boolean test(BlockState state, Predicate<BlockState> candidate, IdentityHashMap<BlockState, Boolean> matches) {
        var result = matches.get(state);
        if (result == null) {
            result = candidate.test(state);
            matches.put(state, result);
        }
        return result;
    }
}
