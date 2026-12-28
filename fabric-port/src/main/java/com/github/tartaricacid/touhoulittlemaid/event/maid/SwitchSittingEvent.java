package com.github.tartaricacid.touhoulittlemaid.event.maid;

import com.github.tartaricacid.touhoulittlemaid.api.event.InteractMaidEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

public final class SwitchSittingEvent {
    public static void onInteractMaid(InteractMaidEvent event) {
        // 当事件被取消时，说明有其他交互，不进行切换操作
        if (event.isCanceled())
            return;

        Player player = event.getPlayer();
        EntityMaid maid = event.getMaid();
        Level world = event.getWorld();

        if (player.isShiftKeyDown() && !player.getMainHandItem().is(InitItems.KAPPA_COMPASS)) {
            event.setCanceled(true);
            if (!(player instanceof ServerPlayer owner)) return;
            maid.setStandby(!maid.isMaidInSittingPose());
            owner.sendOverlayMessage(Component.translatable(maid.isMaidInSittingPose()
                    ? "message.touhou_little_maid.standby"
                    : maid.hasHome() ? "message.touhou_little_maid.resume_home" : "message.touhou_little_maid.resume_follow"));
            maid.playSound(SoundEvents.ITEM_PICKUP, 0.2F,
                    ((world.getRandom().nextFloat() - world.getRandom().nextFloat()) * 0.7F + 1.0F) * 2.0F);
        }
    }
}
