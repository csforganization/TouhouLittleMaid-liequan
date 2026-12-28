package com.github.tartaricacid.touhoulittlemaid.config.subconfig;

import net.neoforged.neoforge.common.ModConfigSpec;

import java.math.BigDecimal;

/** 仅女仆弹幕工作使用。旧版的两项伤害和公共索敌距离保留原键。 */
public final class MaidGoheiConfig {
    public static final int MAX_BULLETS = 32;
    public static final int DEFAULT_COOLDOWN = 2;
    public static final int MAX_LIFE = 200;
    public static ModConfigSpec.BooleanValue GROUP_FIRE;
    public static ModConfigSpec.BooleanValue TRAJECTORY_CORRECTION;
    public static ModConfigSpec.DoubleValue CORRECTION_DEGREES;
    public static ModConfigSpec.DoubleValue TURN_LIMIT;
    public static ModConfigSpec.IntValue BULLETS;
    public static ModConfigSpec.IntValue SMALL_AT;
    public static ModConfigSpec.IntValue SMALL_BULLETS;
    public static ModConfigSpec.IntValue LARGE_AT;
    public static ModConfigSpec.IntValue LARGE_BULLETS;
    public static ModConfigSpec.IntValue INTERVAL;
    public static ModConfigSpec.IntValue RANGE;
    public static ModConfigSpec.IntValue LIFETIME;
    public static ModConfigSpec.DoubleValue SPEED;
    public static ModConfigSpec.DoubleValue SINGLE_ANGLE;
    public static ModConfigSpec.DoubleValue SMALL_ANGLE;
    public static ModConfigSpec.DoubleValue LARGE_ANGLE;
    public static ModConfigSpec.DoubleValue INACCURACY;
    public static ModConfigSpec.IntValue MULTISHOT;
    public static ModConfigSpec.DoubleValue MULTISHOT_DAMAGE;
    public static ModConfigSpec.DoubleValue QUICK_CHARGE;
    public static ModConfigSpec.DoubleValue SPEEDY;
    public static ModConfigSpec.IntValue IMPEDING_BASE;
    public static ModConfigSpec.IntValue IMPEDING_TICKS;
    public static ModConfigSpec.IntValue IMPEDING_LEVEL;
    public static ModConfigSpec.BooleanValue ENDERS_ENDER;

    private MaidGoheiConfig() {}

    public static void init(ModConfigSpec.Builder builder) {
        GROUP_FIRE = builder.comment("Switch between three patterns based on visible, attackable mobs of the target's type.")
                .define("MaidGoheiGroupFire", true);
        TRAJECTORY_CORRECTION = builder.comment("Allow Trajectory Correction on enchanted maid gohei. Independent of player enchantments.")
                .define("MaidGoheiTrajectoryCorrection", false);
        CORRECTION_DEGREES = builder.comment("Degrees per tick per enchantment level for new maid volleys. Zero disables steering.")
                .defineInRange("MaidGoheiCorrectionDegreesPerLevel", 0.625, 0.0, 15.0);
        TURN_LIMIT = builder.comment("Total turn in degrees for each new maid projectile. Zero disables steering.")
                .defineInRange("MaidGoheiCorrectionTotalDegrees", 30.0, 0.0, 180.0);
        BULLETS = builder.defineInRange("MaidGoheiBaseBullets", 1, 1, MAX_BULLETS);
        SMALL_AT = builder.comment("Counts include the current target. The large group must start above the small group.")
                .defineInRange("MaidGoheiSmallGroupAt", 2, 2, 63);
        SMALL_BULLETS = builder.defineInRange("MaidGoheiSmallGroupBullets", 8, 1, MAX_BULLETS);
        LARGE_AT = builder.defineInRange("MaidGoheiLargeGroupAt", 6, 3, 64);
        LARGE_BULLETS = builder.defineInRange("MaidGoheiLargeGroupBullets", 32, 1, MAX_BULLETS);
        INTERVAL = builder.comment("Ticks between volleys with the default shooting cooldown attribute of 2. Includes draw time.")
                .defineInRange("MaidGoheiIntervalTicks", 22, DEFAULT_COOLDOWN + 1, 400);
        RANGE = builder.comment("Acquisition distance in blocks. Zero follows DanmakuRange in the common config.")
                .defineInRange("MaidGoheiRange", 0, 0, 192);
        LIFETIME = builder.comment("Maximum flight time in ticks for new maid projectiles.")
                .defineInRange("MaidGoheiLifetimeTicks", MAX_LIFE, 1, MAX_LIFE);
        SPEED = builder.defineInRange("MaidGoheiSpeedMultiplier", 1.0, 0.1, 2.0);
        SINGLE_ANGLE = builder.comment("Full fan widths in degrees. A one-bullet pattern always aims at the target.")
                .defineInRange("MaidGoheiSingleAngle", 15.0, 0.0, 180.0);
        SMALL_ANGLE = builder.defineInRange("MaidGoheiSmallGroupAngle", 60.0, 0.0, 180.0);
        LARGE_ANGLE = builder.defineInRange("MaidGoheiLargeGroupAngle", 120.0, 0.0, 180.0);
        INACCURACY = builder.defineInRange("MaidGoheiInaccuracyMultiplier", 1.0, 0.0, 5.0);
        MULTISHOT = builder.comment("Multishot applies to the base pattern only. The total cannot exceed 32 projectiles.")
                .defineInRange("MaidGoheiMultishotExtraBullets", 2, 0, MAX_BULLETS - 1);
        MULTISHOT_DAMAGE = builder.defineInRange("MaidGoheiMultishotDamageMultiplier", 1.0, 0.0, 5.0);
        QUICK_CHARGE = builder.comment("Draw ticks saved per Quick Charge level. Fractional ticks carry over between consecutive shots.")
                .defineInRange("MaidGoheiQuickChargeTicksPerLevel", 5.0, 0.0, 400.0);
        SPEEDY = builder.defineInRange("MaidGoheiSpeedyBonusPerLevel", 1.0, 0.0, 2.0);
        IMPEDING_BASE = builder.comment("Slowness duration = base + ticks per enchantment level. Set both to 0 to disable.")
                .defineInRange("MaidGoheiImpedingBaseTicks", 400, 0, 2400);
        IMPEDING_TICKS = builder.defineInRange("MaidGoheiImpedingTicksPerLevel", 200, 0, 1200);
        IMPEDING_LEVEL = builder.defineInRange("MaidGoheiImpedingMaxLevel", 5, 1, 10);
        ENDERS_ENDER = builder.define("MaidGoheiEndersEnder", true);
    }

    public static int baseCount(int base, int extra) {
        return Math.min(MAX_BULLETS, base + extra);
    }

    public static int slowTicks(int rank, int base, int perLevel) {
        return base + rank * perLevel;
    }

    public static int slowLevel(int rank, int limit) {
        return Math.min(rank + 1, limit);
    }

    /** 面板按默认射击冷却预览每轮间隔。至少瞄准 1 刻，实际冷却仍由女仆属性决定。 */
    public static BigDecimal interval(int base, double reduction, int level) {
        var saved = BigDecimal.valueOf(reduction).multiply(BigDecimal.valueOf(level));
        return BigDecimal.valueOf(base).subtract(saved).max(BigDecimal.valueOf(DEFAULT_COOLDOWN + 1)).stripTrailingZeros();
    }
}
