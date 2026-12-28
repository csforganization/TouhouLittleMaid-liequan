package com.github.tartaricacid.touhoulittlemaid.util;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.debug.DebugSubscriptions;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 只在本刻已加载的区块中确认原版空气。不缓存方块状态，不据此判定实体命中。 */
public final class AirSpace {
    private AirSpace() {}

    public static boolean clearRay(ServerLevel level, Vec3 from, Vec3 to) {
        int x = Mth.floor(from.x) >> 4;
        int z = Mth.floor(from.z) >> 4;
        if (x != Mth.floor(to.x) >> 4 || z != Mth.floor(to.z) >> 4) return false;
        var chunk = level.getChunkSource().getChunkNow(x, z);
        // 端点恰落在格线时，原版遍历可能先访问相邻区块。此时也回到完整碰撞流程。
        return chunk != null && BlockGetter.traverseBlocks(from, to, chunk, (part, pos) ->
                (pos.getX() >> 4) == part.getPos().x() && (pos.getZ() >> 4) == part.getPos().z()
                        && part.getBlockState(pos).is(Blocks.AIR) ? null : Boolean.FALSE, ignored -> Boolean.TRUE);
    }

    public static boolean swept(ServerLevel level, Entity.Movement move, AABB end) {
        if (level.getServer().debugSubscribers().hasAnySubscriberFor(DebugSubscriptions.ENTITY_BLOCK_INTERSECTIONS)) {
            return false;
        }
        // 原版分段检测的路径被两端包围盒的外接长方体覆盖。不收缩盒子，边界宁可回原版。
        double x = move.from().x - move.to().x;
        double y = move.from().y - move.to().y;
        double z = move.from().z - move.to().z;
        return empty(level, Mth.floor(end.minX + Math.min(x, 0)), Mth.floor(end.minY + Math.min(y, 0)),
                Mth.floor(end.minZ + Math.min(z, 0)), Mth.floor(end.maxX + Math.max(x, 0)),
                Mth.floor(end.maxY + Math.max(y, 0)), Mth.floor(end.maxZ + Math.max(z, 0)));
    }

    public static boolean empty(ServerLevel level, int x0, int y0, int z0, int x1, int y1, int z1) {
        // 小盒子经常只跨过一格区块边界。按涉及的区段分开检查，任一未加载都交给原版。
        if (level.isDebug() || x1 - x0 > 15 || y1 - y0 > 15 || z1 - z0 > 15
                || x1 < x0 || y1 < y0 || z1 < z0
                || (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1) > 32) return false;
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
            for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                var chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) return false;
                for (int cy = y0 >> 4; cy <= y1 >> 4; cy++) {
                    int index = level.getSectionIndexFromSectionY(cy);
                    if (index < 0 || index >= chunk.getSections().length) return false;
                    var section = chunk.getSection(index);
                    if (section.hasOnlyAir() && !section.maybeHas(state -> !state.is(Blocks.AIR))) continue;
                    int maxY = Math.min(y1, (cy << 4) + 15);
                    int maxZ = Math.min(z1, (cz << 4) + 15);
                    int maxX = Math.min(x1, (cx << 4) + 15);
                    for (int y = Math.max(y0, cy << 4); y <= maxY; y++) {
                        for (int z = Math.max(z0, cz << 4); z <= maxZ; z++) {
                            for (int x = Math.max(x0, cx << 4); x <= maxX; x++) {
                                if (!section.getBlockState(x & 15, y & 15, z & 15).is(Blocks.AIR)) return false;
                            }
                        }
                    }
                }
            }
        }
        return true;
    }
}
