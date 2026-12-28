package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.fabric.api.registry.LandPathTypeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

/**
 * 只用于连续找不到路的单个掉落物。逐段比对上次失败时的静态地形，不能确定就重新寻路。
 * 不保存世界、区块、实体或节点。最多 256 段，每段至多一个区段（4096 格）。
 */
final class PickupTerrain {
    private static final int MAX_RUNS = 256;
    private final BlockPos home;
    private final BlockPos target;
    private final Vec3 start;
    private final int radius;
    private final float width, height, step, walkCost;
    private final int fall;
    private final long expires;
    private BlockState[] states = new BlockState[64];
    private short[] lengths = new short[64];
    private int size;

    private PickupTerrain(EntityMaid maid, BlockPos target, long expires) {
        this.home = maid.getHomePosition().immutable();
        this.target = target.immutable();
        this.start = maid.position();
        this.radius = maid.getHomeRadius();
        this.width = maid.getBbWidth();
        this.height = maid.getBbHeight();
        this.step = maid.maxUpStep();
        this.fall = maid.getMaxFallDistance();
        this.walkCost = maid.getPathfindingMalus(PathType.WALKABLE);
        this.expires = expires;
    }

    @Nullable
    static PickupTerrain capture(ServerLevel level, EntityMaid maid, BlockPos target, long expires) {
        int range = maid.getHomeRadius();
        if (range < 8 || range > 16 || !eligible(maid)) return null;
        var terrain = new PickupTerrain(maid, target, expires);
        return terrain.scan(level, true) ? terrain : null;
    }

    boolean unchanged(ServerLevel level, EntityMaid maid, BlockPos pos, long now) {
        return now < expires && target.equals(pos) && start.equals(maid.position())
                && radius == maid.getHomeRadius() && home.equals(maid.getHomePosition())
                && step == maid.maxUpStep() && fall == maid.getMaxFallDistance()
                && width == maid.getBbWidth() && height == maid.getBbHeight()
                && walkCost == maid.getPathfindingMalus(PathType.WALKABLE)
                && eligible(maid) && scan(level, false);
    }

    private static boolean eligible(EntityMaid maid) {
        return maid.onGround() && maid.hasHome() && maid.isWithinHome() && !maid.isPassenger()
                && maid.searchRadius() == maid.getHomeRadius() && maid.getBbWidth() <= 1
                && maid.getBbHeight() <= 2 && maid.maxUpStep() <= 1;
    }

    // 调色板里有流体、非完整方块、攀爬物或联动寻路规则时，仍由原寻路器逐次判断。
    private static boolean unsupported(BlockState state) {
        var block = state.getBlock();
        return block.hasDynamicShape() || state.hasBlockEntity() || !state.getFluidState().isEmpty()
                || !state.is(Blocks.AIR) && !state.isSolidRender()
                || state.is(BlockTags.CLIMBABLE) || state.is(TagBlock.MAID_AVOID_BLOCK)
                || !BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals("minecraft")
                || LandPathTypeRegistry.getPathTypeProvider(block) != null;
    }

    private boolean match(boolean record, int index, @Nullable BlockState state, int length) {
        if (!record) return index < size && state == states[index] && lengths[index] == length;
        if (index == MAX_RUNS) return false;
        if (index == states.length) {
            states = Arrays.copyOf(states, index * 2);
            lengths = Arrays.copyOf(lengths, index * 2);
        }
        states[index] = state;
        lengths[index] = (short) length;
        size++;
        return true;
    }

    private boolean scan(ServerLevel level, boolean record) {
        // Home 球面外多看三格，覆盖一步、身高以及相邻危险方块。只读已加载区块。
        int edge = radius + 3;
        int minX = home.getX() - edge, maxX = home.getX() + edge;
        int minZ = home.getZ() - edge, maxZ = home.getZ() + edge;
        int low = home.getY() - edge, high = home.getY() + edge;
        int run = 0;
        for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
            for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
                var chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) return false;
                int sx = Math.max(minX - (cx << 4), 0), ex = Math.min(maxX - (cx << 4), 15);
                int sz = Math.max(minZ - (cz << 4), 0), ez = Math.min(maxZ - (cz << 4), 15);
                for (int cy = low >> 4; cy <= high >> 4; cy++) {
                    int index = level.getSectionIndexFromSectionY(cy);
                    if (index < 0 || index >= chunk.getSections().length) return false;
                    var section = chunk.getSection(index);
                    if (section.maybeHas(PickupTerrain::unsupported)) return false;
                    if (section.hasOnlyAir()) {
                        if (!match(record, run++, null, 0)) return false;
                        continue;
                    }
                    int sy = Math.max(low - (cy << 4), 0), ey = Math.min(high - (cy << 4), 15);
                    int count = 0;
                    BlockState previous = null;
                    for (int y = sy; y <= ey; y++) {
                        for (int z = sz; z <= ez; z++) {
                            for (int x = sx; x <= ex; x++) {
                                var state = section.getBlockState(x, y, z);
                                if (state != previous) {
                                    if (count != 0 && !match(record, run++, previous, count)) return false;
                                    previous = state;
                                    count = 0;
                                }
                                count++;
                            }
                        }
                    }
                    if (!match(record, run++, previous, count)) return false;
                }
            }
        }
        return record || run == size;
    }
}
