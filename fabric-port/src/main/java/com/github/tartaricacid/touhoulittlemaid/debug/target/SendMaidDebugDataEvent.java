package com.github.tartaricacid.touhoulittlemaid.debug.target;

import cn.sh1rocu.touhoulittlemaid.api.event.PlayerTickEvent;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidDebugPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.VisibleForDebug;

@VisibleForDebug
public class SendMaidDebugDataEvent {
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!TouhouLittleMaid.DEBUG || !(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 4 != 0) {
            return;
        }
        for (EntityMaid maid : DebugMaidManager.getDebuggingMaid(player)) {
            MaidDebugPacket snapshot = MaidDebugPacket.snapshot(maid.getUUID(), maid.getNavigation().getPath(),
                    DebugMaidManager.getDebugTargets(maid));
            NetworkHandler.sendToClientPlayer(snapshot, player);
        }
    }
}
