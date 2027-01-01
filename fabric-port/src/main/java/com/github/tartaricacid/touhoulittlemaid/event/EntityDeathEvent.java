package com.github.tartaricacid.touhoulittlemaid.event;

import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MiscConfig;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.gamerules.GameRules;

import static com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment.POWER_NUM;

public class EntityDeathEvent {
    public static void onEntityDeath() {
        ServerLivingEntityEvents.AFTER_DEATH.register((target, damageSource) -> {
            Entity causingEntity = damageSource.getEntity();
            if (causingEntity instanceof EntityMaid maid) {
                maid.getKillRecordManager().onTargetDeath(maid, target);
                if (maid.getTask() instanceof IAttackTask && target != maid && !maid.isAlliedTo(target)) {
                    MaidActivityRewards.onWork(maid);
                }
            }
        });
    }

    public static void onPlayerCloned() {
        ServerPlayerEvents.COPY_FROM.register((oldPlayer, newPlayer, alive) -> {
            // COPY_FROM 时新玩家尚未取回原实体编号。只调整原附件，Fabric 会在
            // AFTER_RESPAWN 通过 copyOnDeath 一次性转移并同步 P 点和女仆数。
            if (!alive && !newPlayer.level().getGameRules().get(GameRules.KEEP_INVENTORY)) {
                PowerAttachment power = oldPlayer.getAttached(POWER_NUM);
                if (power != null) {
                    power.min(MiscConfig.PLAYER_DEATH_LOSS_POWER_POINT.get().floatValue());
                }
            }
        });
    }
}
