package com.github.tartaricacid.touhoulittlemaid.client.renderer.entity;

import com.github.tartaricacid.touhoulittlemaid.entity.projectile.CorrectionCone;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.gizmos.Gizmo;
import net.minecraft.gizmos.GizmoPrimitives;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

/** 弹道修正的几何选敌范围。远端是球冠，实际可见性、阵营与命中仍由服务端判定。 */
public record CorrectionGizmo(Vec3 origin, Vec3 axis, CorrectionCone cone, double reach) implements Gizmo {
    private static final int SEGMENTS = 24;
    private static final double[] SIN = new double[SEGMENTS];
    private static final double[] COS = new double[SEGMENTS];

    static {
        for (int i = 0; i < SEGMENTS; i++) {
            SIN[i] = Math.sin(i * Math.TAU / SEGMENTS);
            COS[i] = Math.cos(i * Math.TAU / SEGMENTS);
        }
    }

    static boolean visible(Minecraft client) {
        return client.debugEntries.isOverlayVisible() && !client.gui.hud.isHidden();
    }

    @Nullable
    static CorrectionGizmo extract(EntityDanmaku shot, EntityRenderState state) {
        if (!visible(Minecraft.getInstance())) return null;
        var cone = shot.correctionCone();
        if (cone == CorrectionCone.OFF || shot.getDeltaMovement().lengthSqr() < 1.0e-4) return null;
        var origin = new Vec3(state.x, state.y, state.z);
        double reach = cone.reach(shot.clientRemaining() + origin.distanceTo(shot.position()));
        if (reach < 0.01) return null;
        return new CorrectionGizmo(origin, shot.getDeltaMovement().normalize(), cone, reach);
    }

    @Override
    public void emit(GizmoPrimitives out, float alpha) {
        Vec3 right = axis.cross(Math.abs(axis.y) > 0.99 ? Vec3.X_AXIS : Vec3.Y_AXIS).normalize();
        Vec3 up = right.cross(axis);
        Vec3 center = origin.add(axis.scale(reach * cone.cosine()));
        double radius = reach * cone.sine();
        int rim = ARGB.multiplyAlpha(0xFF50FFE0, alpha);
        int side = ARGB.multiplyAlpha(0xDD51D9FF, alpha);
        int cap = ARGB.multiplyAlpha(0x9E9CFFF5, alpha);
        var tip = origin.add(axis.scale(reach));
        var previous = center.add(right.scale(radius));
        for (int i = 1; i <= SEGMENTS; i++) {
            int k = i % SEGMENTS;
            double a = radius * COS[k], b = radius * SIN[k];
            Vec3 edge = center.add(right.x * a + up.x * b, right.y * a + up.y * b, right.z * a + up.z * b);
            out.addLine(previous, edge, rim, 2.0F);
            if (k % (SEGMENTS / 4) == 0) {
                out.addLine(origin, edge, side, 1.7F);
                // 在球面上取弧中点，表示距离上限，避免把锥底画成平面。
                var mid = origin.add(edge.add(tip).scale(0.5).subtract(origin).normalize().scale(reach));
                out.addLine(edge, mid, cap, 1.2F);
                out.addLine(mid, tip, cap, 1.2F);
            }
            previous = edge;
        }
    }
}
