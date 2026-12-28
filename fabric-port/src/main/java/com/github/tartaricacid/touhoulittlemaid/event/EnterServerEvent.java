package com.github.tartaricacid.touhoulittlemaid.event;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class EnterServerEvent {
    private static float previousLimit;

    /** 仅在服务端线程处理。配置保存和外部重载走同一事件，只有下调才遍历在线玩家。 */
    public static void onPowerLimitChanged(MinecraftServer server) {
        float limit = ServerConfig.playerPowerLimit();
        if (limit < previousLimit) {
            server.getPlayerList().getPlayers().forEach(PowerAttachment::enforceMaximum);
        }
        previousLimit = limit;
    }

    public static void onAttachCapabilityEvent(ServerPlayer serverPlayer) {
        // 新存档只在首次加入时补齐默认值。换维度和重生由附件 API 同步。
        serverPlayer.getAttachedOrCreate(InitDataAttachment.POWER_NUM);
        PowerAttachment.enforceMaximum(serverPlayer);
        serverPlayer.getAttachedOrCreate(InitDataAttachment.MAID_NUM);
        InitTrigger.GIVE_SMART_SLAB_CONFIG.trigger(serverPlayer);
        InitTrigger.GIVE_PATCHOULI_BOOK_CONFIG.trigger(serverPlayer);
    }
}
