package com.github.tartaricacid.touhoulittlemaid.api;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;

import java.util.concurrent.ThreadLocalRandom;

/** 本体和联动在服务端确认有效动作时调用。每位女仆的工作与游戏共用判定间隔。 */
public final class MaidActivityRewards {
    private MaidActivityRewards() {}

    /** 实际推进工作，例如收获作物、投料、翻炒或击败目标。 */
    public static void onWork(EntityMaid maid) {
        tryReward(maid, false);
    }

    /** 实际参与游戏，例如落子、发球或回球。选任务、等待对手或播放动画时不要调用。 */
    public static void onPlay(EntityMaid maid) {
        tryReward(maid, true);
    }

    private static void tryReward(EntityMaid maid, boolean playing) {
        if (!(maid.level() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || !maid.isAlive() || !maid.isTame() || maid.getOwnerReference() == null || maid.legacyBlocked()
                || level.getEntity(maid.getId()) != maid) return;
        if (!(playing ? ServerConfig.ACTIVITY_PLAY_ENABLED : ServerConfig.ACTIVITY_WORK_ENABLED).get()) return;

        var favor = maid.getFavorabilityManager();
        int powerChance = ServerConfig.ACTIVITY_POWER_CHANCE.get();
        int favorChance = favor.nextLevelPoint() > 0 ? ServerConfig.ACTIVITY_FAVOR_CHANCE.get() : 0;
        if (powerChance == 0 && favorChance == 0) return;
        // 抽取前就开始冷却，未中奖也占用本次机会。冷却结束只允许下次动作判定。
        if (!favor.beginActivityCooldown(ServerConfig.ACTIVITY_INTERVAL.get() * 20)) return;
        var random = ThreadLocalRandom.current();
        if (random.nextInt(100) < powerChance) {
            // 配置界面用 P，地上的实体以 0.01 P 为单位。拾取和溢出处理仍由原实体负责。
            int min = (int) Math.round(ServerConfig.ACTIVITY_POWER_MIN.get() * 100);
            int max = (int) Math.round(ServerConfig.ACTIVITY_POWER_MAX.get() * 100);
            level.addFreshEntity(new EntityPowerPoint(level, maid.getX(), maid.getY(0.5), maid.getZ(), amount(min, max)));
        }
        if (random.nextInt(100) < favorChance) {
            favor.add(amount(ServerConfig.ACTIVITY_FAVOR_MIN.get(), ServerConfig.ACTIVITY_FAVOR_MAX.get()));
        }
    }

    private static int amount(int min, int max) {
        // 直接编辑 TOML 时上下限可能颠倒。保持区间有效，避免工作 AI 因此中断。
        return ThreadLocalRandom.current().nextInt(Math.min(min, max), Math.max(min, max) + 1);
    }
}
