package com.github.tartaricacid.touhoulittlemaid.entity.projectile;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 弹道修正选敌时用目标中心到弹心的距离和夹角，共用这两条边界绘制 F3。 */
public enum CorrectionCone {
    OFF(0, 0, 0), I(1, 6, 8), II(2, 8, 12), III(3, 10, 16), IV(4, 12, 20);

    static final double MIN_TURN = 1.0e-5;
    private static final CorrectionCone[] LEVELS = values();
    private final int level;
    private final double radius;
    private final double halfAngle;
    private final double cosine;
    private final double sine;

    CorrectionCone(int level, double radius, double degrees) {
        this.level = level;
        this.radius = radius;
        this.halfAngle = Math.toRadians(degrees);
        this.cosine = Math.cos(halfAngle);
        this.sine = Math.sin(halfAngle);
    }

    public static CorrectionCone of(int level) {
        return LEVELS[Math.clamp(level, 0, LEVELS.length - 1)];
    }

    /** 同步面板预览和发射时判定。转速再高，单刻也不能超过整颗弹的剩余预算。 */
    public static double firstTurnDegrees(int level, double rate, double limit) {
        double degrees = Math.min(Math.min(level * rate, limit), Math.toDegrees(of(level).halfAngle));
        return Math.toRadians(degrees) > MIN_TURN ? degrees : 0;
    }

    public double reach(double remaining) {
        return Math.clamp(remaining, 0, radius);
    }

    public double halfAngle() {
        return halfAngle;
    }

    public double cosine() {
        return cosine;
    }

    public double sine() {
        return sine;
    }

    // 球扇形在三轴上的投影。轴落在锥内时最远点在球顶，否则极值在圆沿或弹心。
    AABB bounds(Vec3 origin, Vec3 axis, double reach) {
        double x = spread(axis.x), y = spread(axis.y), z = spread(axis.z);
        return new AABB(origin.x - reach * extent(-axis.x, x), origin.y - reach * extent(-axis.y, y),
                origin.z - reach * extent(-axis.z, z), origin.x + reach * extent(axis.x, x),
                origin.y + reach * extent(axis.y, y), origin.z + reach * extent(axis.z, z));
    }

    private double spread(double component) {
        return sine * Math.sqrt(Math.max(0, 1 - component * component));
    }

    private double extent(double component, double spread) {
        return component >= cosine ? 1 : Math.max(0, component * cosine + spread);
    }

    // 在飞行方向和目标方向张成的平面内转向。保留速度，阻力与碰撞仍由原版处理。
    static Vec3 turn(Vec3 direction, Vec3 aim, double cosine, double angle, double speed) {
        var tangent = aim.subtract(direction.scale(cosine)).normalize();
        return direction.scale(Math.cos(angle)).add(tangent.scale(Math.sin(angle))).scale(speed);
    }

    // 低 3 位是等级。高位是玩家余程（1/32 格），只有等级时代表按寿命消失的女仆弹幕。
    int encode(double remaining) {
        if (this == OFF) return 0;
        if (remaining == Double.POSITIVE_INFINITY) return level;
        return (Math.max(1, (int) Math.round(remaining * 32)) << 3) | level;
    }

    static CorrectionCone decode(int value) {
        return of(value & 7);
    }

    static double distance(int value) {
        return value != 0 && value < 8 ? Double.POSITIVE_INFINITY : (value >>> 3) / 32.0;
    }
}
