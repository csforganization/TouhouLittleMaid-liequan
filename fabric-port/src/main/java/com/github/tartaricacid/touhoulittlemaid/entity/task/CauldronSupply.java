package com.github.tartaricacid.touhoulittlemaid.entity.task;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidWorkSections;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.function.Predicate;

/** 烹饪和装桶共用的炼药锅判定。只查实际方块，不保存水量或模拟容器。 */
public final class CauldronSupply {
    private static final Identifier TAP = Identifier.parse("kaleidoscope_tavern:tap");
    private static final boolean HAS_TAPS = FabricLoader.getInstance().isModLoaded(TAP.getNamespace());

    private CauldronSupply() {}

    // 酒馆禁用无限熔岩时，对着空锅开阀仍会发出声音。只缓存公开方法，实际开关每次按需读取。
    private static final class LavaTap {
        private static final Method RULE = lookup();

        @Nullable
        private static Method lookup() {
            try {
                var config = Class.forName("com.github.ysbbbbbb.kaleidoscopetavern.config.ConfigGetter");
                return config.getMethod("getInfiniteLavaFromTap");
            } catch (ReflectiveOperationException | LinkageError | SecurityException e) {
                TouhouLittleMaid.LOGGER.warn("Tavern lava tap setting unavailable ({})", e.getClass().getSimpleName());
                return null;
            }
        }

        static boolean enabled() {
            if (RULE == null) return false;
            try {
                return Boolean.TRUE.equals(RULE.invoke(null));
            } catch (ReflectiveOperationException | LinkageError e) {
                return false;
            }
        }
    }

    private static boolean tap(BlockState state) {
        return state.hasProperty(BlockStateProperties.OPEN) && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                && TAP.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    public static boolean open(Level level, BlockPos outlet) {
        var state = level.getBlockState(outlet);
        return tap(state) && state.getValue(BlockStateProperties.OPEN);
    }

    /** 流体由龙头背面的锅决定。是否允许放出仍交给酒馆自己的方块交互和计划刻。 */
    public static Item supply(Level level, BlockPos outlet) {
        if (!HAS_TAPS || !level.isLoaded(outlet)) return Items.AIR;
        var state = level.getBlockState(outlet);
        if (!tap(state)) return Items.AIR;
        var back = outlet.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite());
        if (!level.isLoaded(back) || !level.getWorldBorder().isWithinBounds(back)) return Items.AIR;
        var source = level.getBlockState(back);
        if (source.is(Blocks.WATER_CAULDRON)) return Items.WATER_BUCKET;
        return source.is(Blocks.LAVA_CAULDRON) && LavaTap.enabled() ? Items.LAVA_BUCKET : Items.AIR;
    }

    public static Item filledBucket(BlockState state) {
        if (state.is(Blocks.WATER_CAULDRON) && state.getValue(BlockStateProperties.LEVEL_CAULDRON) == 3) {
            return Items.WATER_BUCKET;
        }
        return state.is(Blocks.LAVA_CAULDRON) ? Items.LAVA_BUCKET : Items.AIR;
    }

    /** 不从任何侧装龙头的锅舀走原液。无法确认相邻区块中的安装状态时也跳过。 */
    public static boolean canDraw(ServerLevel level, BlockPos pos) {
        if (!HAS_TAPS) return true;
        for (var side : Direction.Plane.HORIZONTAL) {
            var neighbor = pos.relative(side);
            if (!level.isLoaded(neighbor)) return false;
            var adj = level.getBlockState(neighbor);
            if (tap(adj) && adj.getValue(BlockStateProperties.HORIZONTAL_FACING) == side) return false;
        }
        return true;
    }

    private static final class Nearest {
        private final Vec3 from;
        private final Predicate<BlockPos> accepts;
        private BlockPos result;
        private double distance = Double.MAX_VALUE;

        Nearest(Vec3 from, Predicate<BlockPos> accepts) {
            this.from = from;
            this.accepts = accepts;
        }

        boolean closerChunk(int x, int z) {
            if (result == null) return true;
            // 龙头和满锅的候选点都按格子中心比较，Y 轴先取最乐观的 0。
            double dx = Math.max(0, Math.abs((x << 4) + 8 - from.x) - 7.5);
            double dz = Math.max(0, Math.abs((z << 4) + 8 - from.z) - 7.5);
            return dx * dx + dz * dz < distance;
        }

        void consider(BlockPos pos) {
            double d = pos.distToCenterSqr(from);
            if (d < distance && accepts.test(pos)) {
                result = pos.immutable();
                distance = d;
            }
        }
    }

    /** 只从已加载的方块实体中找接水锅，不逐格遍历工作区。返回龙头下方的坐标。 */
    @Nullable
    public static BlockPos receiver(ServerLevel level, BlockPos center, int radius, int height, Vec3 from,
                                    Predicate<BlockPos> accepts) {
        if (!HAS_TAPS) return null;
        return nearest(level, center, radius, height, from, null, accepts);
    }

    /** 只读已加载的制革匠工作点，不占用票据。索引未就绪或被联动更改时回退到方块实查。 */
    @Nullable
    public static BlockPos nearestFull(ServerLevel level, BlockPos center, int radius, int height, Vec3 from,
                                       Predicate<BlockState> full, Predicate<BlockPos> accepts) {
        return nearest(level, center, radius, height, from, full, accepts);
    }

    @Nullable
    private static BlockPos nearest(ServerLevel level, BlockPos center, int radius, int height, Vec3 from,
                                    @Nullable Predicate<BlockState> full, Predicate<BlockPos> accepts) {
        var nearest = new Nearest(from, accepts);
        int minX = (center.getX() - radius) >> 4, maxX = (center.getX() + radius) >> 4;
        int minZ = (center.getZ() - radius) >> 4, maxZ = (center.getZ() + radius) >> 4;
        int firstX = Math.clamp(Mth.floor(from.x) >> 4, minX, maxX);
        int firstZ = Math.clamp(Mth.floor(from.z) >> 4, minZ, maxZ);
        // 先看女仆所在的区块。找到候选后，跳过不可能再近的区块，不保留跨刻索引。
        for (int col = minX; col <= maxX; col++) {
            int cx = col == minX ? firstX : col == firstX ? minX : col;
            for (int row = minZ; row <= maxZ; row++) {
                int cz = row == minZ ? firstZ : row == firstZ ? minZ : row;
                if (!nearest.closerChunk(cx, cz)) continue;
                var chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                if (full == null) {
                    taps(chunk, center.getY() + 1, height, nearest);
                } else if (!indexed(level, chunk, center, radius, height, full, nearest)) {
                    MaidWorkSections.blocks(level, chunk, center, radius, height, full, nearest::consider);
                }
            }
        }
        return nearest.result;
    }

    private static void taps(LevelChunk chunk, int y, int height, Nearest nearest) {
        var blocks = chunk.getBlockEntities();
        if (blocks.isEmpty()) return;
        // 木桶、箱子密集的仓库先看龙头所在高度的调色板。锅在龙头下一格，可能跨区段。
        if (blocks.size() > 64) {
            boolean possible = false;
            int min = Math.max(0, chunk.getSectionIndex(y - height));
            int max = Math.min(chunk.getSections().length - 1, chunk.getSectionIndex(y + height));
            for (int i = min; i <= max; i++) {
                var section = chunk.getSection(i);
                if (!section.hasOnlyAir() && section.maybeHas(CauldronSupply::tap)) {
                    possible = true;
                    break;
                }
            }
            if (!possible) return;
        }
        for (var entity : blocks.values()) {
            var pos = entity.getBlockPos();
            if (Math.abs(pos.getY() - y) <= height && !entity.isRemoved() && tap(entity.getBlockState())) {
                nearest.consider(pos.below());
            }
        }
    }

    private static boolean indexed(ServerLevel level, LevelChunk chunk, BlockPos center, int radius, int height,
                                   Predicate<BlockState> full, Nearest nearest) {
        var at = chunk.getPos();
        int low = center.getY() - height, high = center.getY() + height;
        for (int y = low >> 4; y <= high >> 4; y++) {
            int index = level.getSectionIndexFromSectionY(y);
            if (index < 0 || index >= chunk.getSections().length) continue;
            var section = chunk.getSection(index);
            if (section.hasOnlyAir() || !section.maybeHas(full)) continue;
            var points = level.getPoiManager().get(SectionPos.asLong(at.x(), y, at.z()));
            if (points == null || points.isEmpty() || !points.get().isValid()) return false;
            var type = PoiTypes.forState(Blocks.WATER_CAULDRON.defaultBlockState()
                    .setValue(BlockStateProperties.LEVEL_CAULDRON, 3)).orElse(null);
            if (type == null || !type.is(PoiTypes.LEATHERWORKER)
                    || !type.equals(PoiTypes.forState(Blocks.LAVA_CAULDRON.defaultBlockState()).orElse(null))) return false;
            var records = points.get().byType.get(type);
            if (records == null || records.isEmpty()) continue;
            for (var record : records) {
                var pos = record.getPos();
                if (pos.getY() < low || pos.getY() > high || !at.contains(pos)
                        || !pos.closerThan(center, radius + 1) || !full.test(chunk.getBlockState(pos))) continue;
                nearest.consider(pos);
            }
        }
        return true;
    }
}
