package com.github.tartaricacid.touhoulittlemaid.event;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

public class CancelSaddleMaidEvent {
    public static InteractionResult onItemRightClick(Player player, Level world, InteractionHand hand) {
        ItemStack itemStack = player.getItemInHand(hand);
        if (player.getFirstPassenger() instanceof EntityMaid maid && itemStack.is(Items.SADDLE)) {
            if (!world.isClientSide()) {
                maid.stopRiding();
            }
            // Fabric 客户端只有返回 SUCCESS 才会向服务器发送使用物品包。
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }
}
