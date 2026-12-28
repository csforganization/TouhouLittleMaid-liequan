package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.util.Map;
import java.util.WeakHashMap;

/** 玩家御币的配置预览和实际冷却共用同一公式。 */
public final class GoheiCooldown {
    private record Rate(int base, double reduction, int whole, BigDecimal fraction) {}
    private static final Rate[] RATES = new Rate[4];
    private static final Map<ServerPlayer, Credit> CREDITS = new WeakHashMap<>();

    private static final class Credit {
        private Rate rate;
        private BigDecimal extra = BigDecimal.ZERO;
    }

    private GoheiCooldown() {}

    public static BigDecimal interval(int base, double reduction, int level) {
        var bonus = BigDecimal.valueOf(reduction).multiply(BigDecimal.valueOf(Math.clamp(level, 0, 3)));
        return BigDecimal.valueOf(base).subtract(bonus).max(BigDecimal.ONE).stripTrailingZeros();
    }

    /** 仅服务端发射成功后调用。按等级缓存，改配置后首次使用才重新计算。 */
    private static Rate rate(int level) {
        int base = ServerConfig.GOHEI_INTERVAL.get();
        double reduction = ServerConfig.GOHEI_QUICK_CHARGE.get();
        var rate = RATES[level];
        if (rate == null || rate.base != base || rate.reduction != reduction) {
            var interval = interval(base, reduction, level);
            int whole = interval.intValue();
            rate = RATES[level] = new Rate(base, reduction, whole, interval.subtract(BigDecimal.valueOf(whole)));
        }
        return rate;
    }

    /** 累计耗时向上取整，多等的小数刻留给下一轮同速射击。整刻间隔不分配玩家状态。 */
    static int next(ServerPlayer player, int level) {
        var rate = rate(Math.clamp(level, 0, 3));
        if (rate.fraction.signum() == 0) {
            CREDITS.remove(player);
            return rate.whole;
        }
        var credit = CREDITS.computeIfAbsent(player, ignored -> new Credit());
        if (credit.rate != rate) {
            credit.rate = rate;
            credit.extra = BigDecimal.ZERO;
        }
        var left = credit.extra.subtract(rate.fraction);
        if (left.signum() < 0) {
            credit.extra = left.add(BigDecimal.ONE);
            return rate.whole + 1;
        }
        credit.extra = left;
        return rate.whole;
    }
}
