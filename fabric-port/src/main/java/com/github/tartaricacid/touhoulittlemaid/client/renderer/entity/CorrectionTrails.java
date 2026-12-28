package com.github.tartaricacid.touhoulittlemaid.client.renderer.entity;

import com.github.tartaricacid.touhoulittlemaid.entity.projectile.CorrectionCone;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.Gizmo;
import net.minecraft.gizmos.GizmoPrimitives;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.util.ARGB;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.UUID;

/** 只采样客户端实际走过的路径。按弹幕 UUID 分开，不持有实体或世界。 */
public final class CorrectionTrails {
    private static final int MAX_TRAILS = 64;
    private static final int MAX_POINTS = 48;
    private static final int FADE_MS = 1000;
    private static final LinkedHashMap<UUID, Trail> TRAILS = new LinkedHashMap<>();

    private CorrectionTrails() {}

    public static void clear() {
        TRAILS.clear();
    }

    public static void sample(Minecraft client, EntityDanmaku shot) {
        if (!CorrectionGizmo.visible(client)) return;
        UUID id = shot.getUUID();
        Trail trail = TRAILS.get(id);
        if (trail == null) {
            if (shot.correctionCone() == CorrectionCone.OFF) return;
            if (TRAILS.size() >= MAX_TRAILS) {
                // 齐射时优先接纳新弹，避免已经淘汰的旧弹在下一刻反复挤掉其他轨迹。
                if (shot.tickCount > 1) return;
                TRAILS.pollFirstEntry();
            }
            trail = new Trail();
            TRAILS.put(id, trail);
        }
        trail.advance(shot.oldPosition(), shot.position());
    }

    public static void extract(DeltaTracker delta) {
        if (TRAILS.isEmpty()) return;
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || !CorrectionGizmo.visible(client)) {
            clear();
            return;
        }
        long now = Util.getMillis();
        var camera = client.gameRenderer.mainCamera();
        var forward = new Vec3(camera.forwardVector());
        double near = camera.position().dot(forward) + 1.0;
        var iterator = TRAILS.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            Trail trail = entry.getValue();
            var entity = client.level.getEntity(entry.getKey());
            float fade = 1;
            Vec3 head = trail.end;
            if (entity instanceof EntityDanmaku shot && !shot.isRemoved()) {
                float tick = delta.getGameTimeDeltaPartialTick(!client.level.tickRateManager().isEntityFrozen(shot));
                head = trail.points[trail.count - 1].lerp(shot.position(), tick);
            } else {
                if (trail.removedAt == 0) trail.removedAt = now;
                fade = 1 - (now - trail.removedAt) / (float) FADE_MS;
                if (fade <= 0) {
                    iterator.remove();
                    continue;
                }
            }
            Gizmos.addGizmo(new Path(trail.snapshot(), head, fade, forward, near));
        }
    }

    private static final class Trail {
        private final Vec3[] points = new Vec3[MAX_POINTS];
        private int count;
        private Vec3 end;
        private Vec3[] snapshot;
        private long removedAt;

        private void advance(Vec3 previous, Vec3 current) {
            // 远程或减速弹超过上限时，把较早的采样减半，保留起点和最新一段。
            if (count == MAX_POINTS) {
                count /= 2;
                for (int i = 1; i < count; i++) points[i] = points[i * 2];
            }
            points[count++] = previous;
            end = current;
            snapshot = null;
        }

        // 渲染线程只读快照。同一游戏刻的多帧只更新前端插值。
        private Vec3[] snapshot() {
            if (snapshot == null) snapshot = Arrays.copyOf(points, count);
            return snapshot;
        }
    }

    private record Path(Vec3[] points, Vec3 head, float fade, Vec3 forward, double near) implements Gizmo {
        @Override
        public void emit(GizmoPrimitives out, float alpha) {
            int line = ARGB.multiplyAlpha(0xFFFFAA33, alpha * fade);
            int marker = ARGB.multiplyAlpha(0xFFFFE896, alpha * fade);
            for (int i = 0; i < points.length; i++) {
                Vec3 from = points[i];
                Vec3 to = i + 1 == points.length ? head : points[i + 1];
                // 发射点几乎就在眼前。裁去镜头前一格内的线段，避免遮挡整个第一人称视野。
                double a = from.dot(forward) - near;
                double b = to.dot(forward) - near;
                if (a <= 0 && b <= 0) continue;
                if (a < 0) from = from.lerp(to, a / (a - b));
                else if (b < 0) to = to.lerp(from, b / (b - a));
                if (from.distanceToSqr(to) < 1.0e-8) continue;
                out.addLine(from, to, line, 2.5F);
                if (i % 3 == 0) out.addPoint(from, marker, 4.5F);
            }
        }
    }
}
