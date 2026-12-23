package com.github.tartaricacid.touhoulittlemaid.event.maid;

import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.backpack.IMaidBackpack;
import com.github.tartaricacid.touhoulittlemaid.api.event.InteractMaidEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

public class HandleBackpackEvent {
    public static void onInteractMaid(InteractMaidEvent event) {
        ItemStack stack = event.getStack();
        Player player = event.getPlayer();
        EntityMaid maid = event.getMaid();
        if (event.isCanceled() || !maid.isOwnedBy(player) || maid.backpackHasDelay()) {
            return;
        }
        IMaidBackpack current = maid.getMaidBackpackType();
        boolean removing = stack.is(ConventionalItemTags.SHEAR_TOOLS);
        IMaidBackpack next = removing ? BackpackManager.getEmptyBackpack() : BackpackManager.findBackpack(stack).orElse(null);
        if (next == null || next == current || (!removing && next == BackpackManager.getEmptyBackpack())) {
            return;
        }
        // 事件两端都会触发。客户端只消费交互，不预测附件、背包返还和掉落。
        event.setCanceled(true);
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        maid.setBackpackDelay();
        if (removing) {
            player.getCooldowns().addCooldown(stack, 20);
        } else {
            BackpackManager.addBackpackCooldown(player);
        }
        player.getInventory().placeItemBackInInventory(current.getTakeOffItemStack(stack, player, maid));
        current.onTakeOff(stack, player, maid);
        maid.setMaidBackpackType(next);
        if (removing) {
            stack.hurtAndBreak(1, player, player.getEquipmentSlotForItem(stack));
        } else {
            next.onPutOn(stack, player, maid);
            stack.shrink(1);
            InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.MAID_BACKPACK);
        }
        maid.playSound(SoundEvents.HORSE_SADDLE.value(), 0.5F, 1.0F);
    }
}
