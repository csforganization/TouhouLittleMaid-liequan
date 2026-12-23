package com.github.tartaricacid.touhoulittlemaid.debug.event;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.event.InteractMaidEvent;
import com.github.tartaricacid.touhoulittlemaid.debug.target.DebugMaidManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.VisibleForDebug;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.item.Items;

import java.util.UUID;

@VisibleForDebug
public class DebugStickClickEvent {
    public static void onInteract(InteractMaidEvent event) {
        if (event.isCanceled() || !event.getStack().is(Items.DEBUG_STICK)) {
            return;
        }
        // 专服的调试开关不在客户端，不要预先切换待命或修改主人。
        if (event.getWorld().isClientSide()) {
            event.setCanceled(true);
            return;
        }
        if (!TouhouLittleMaid.DEBUG || !(event.getPlayer() instanceof ServerPlayer player)) {
            return;
        }
        event.setCanceled(true);
        EntityMaid maid = event.getMaid();
        if (!DebugMaidManager.canDebug(player, maid)) {
            player.sendSystemMessage(Component.translatable("debug.touhou_little_maid.debug_stick.denied"));
        } else if (player.isShiftKeyDown()) {
            DebugMaidManager.removeDebuggingMaid(player, maid);
            maid.setOwnerReference(EntityReference.of(UUID.randomUUID()));
            maid.level.broadcastEntityEvent(maid, EntityEvent.TAMING_SUCCEEDED);
            player.sendSystemMessage(Component.translatable("debug.touhou_little_maid.debug_stick.random_owner_uuid"));
        } else {
            DebugMaidManager.triggerDebuggingMaid(player, maid);
        }
    }
}
