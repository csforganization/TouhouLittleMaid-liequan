package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidBrowser;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.network.message.SpawnParticlePackage;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import java.util.function.Consumer;

/** 归影铃只在召回提交时由服务端原手换为照片，打开、翻页和取消均不消耗。 */
public final class ItemRecallBell extends Item {
    public ItemRecallBell(Identifier id) {
        super(new Properties().setId(ResourceKey.create(Registries.ITEM, id)).stacksTo(1).rarity(Rarity.EPIC));
    }

    public record Use(InteractionHand hand, ItemStack stack) {
        public boolean heldBy(ServerPlayer player) {
            return player.isAlive() && !player.isSpectator() && player.containerMenu == player.inventoryMenu
                    && player.getItemInHand(hand) == stack && stack.is(InitItems.RECALL_BELL) && stack.getCount() == 1;
        }
    }

    /** 本人用成功回执播放。旁观者复用粒子消息，只发一次，不附带照片、档案或坐标。 */
    public static void notifyNearby(ServerPlayer player) {
        if (player.level().players().size() < 2) return;
        SpawnParticlePackage effect = null;
        for (var viewer : PlayerLookup.tracking(player)) {
            if (viewer == player || viewer.distanceToSqr(player) > 24 * 24 || player.isInvisibleTo(viewer)
                    || !ServerPlayNetworking.canSend(viewer, SpawnParticlePackage.TYPE)) continue;
            if (effect == null) effect = new SpawnParticlePackage(player.getId(), SpawnParticlePackage.Type.RECALL_BELL);
            ServerPlayNetworking.send(viewer, effect);
        }
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer serverPlayer) {
            MaidBrowser.openBell(serverPlayer, new Use(hand, player.getItemInHand(hand)));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flag) {
        String key = "tooltips.touhou_little_maid.recall_bell.";
        tooltip.accept(Component.translatable(key + "choose").withStyle(ChatFormatting.AQUA));
        tooltip.accept(Component.translatable(key + "reach").withStyle(ChatFormatting.GRAY));
        tooltip.accept(Component.translatable(key + "cost").withStyle(ChatFormatting.GOLD));
    }
}
