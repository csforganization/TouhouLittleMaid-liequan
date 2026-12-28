package com.github.tartaricacid.touhoulittlemaid.game;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig.Match;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

public final class MatchReward {
    private MatchReward() {}

    public static void give(Match rules, LivingEntity winner) {
        int reward = rules.experience.get();
        if (reward <= 0 || !rules.enabled.get() || !winner.isAlive() || winner.isSpectator()) return;
        if (winner instanceof ServerPlayer player) {
            player.giveExperiencePoints(reward);
        } else if (winner instanceof EntityMaid maid) {
            maid.setExperience((int) Math.min(Integer.MAX_VALUE, (long) maid.getExperience() + reward));
        }
    }
}
