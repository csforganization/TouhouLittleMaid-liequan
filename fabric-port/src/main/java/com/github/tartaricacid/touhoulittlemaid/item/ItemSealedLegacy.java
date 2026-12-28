package com.github.tartaricacid.touhoulittlemaid.item;

import cn.sh1rocu.touhoulittlemaid.api.extension.IItemEntity;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyStack;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import java.util.function.Consumer;

/** 仅用于原本会在读取时被截断的存档实物，不合成、不拆包、不凭空补物品。 */
public final class ItemSealedLegacy extends Item implements IItemEntity {
    private static final String HINT = "tooltips.touhou_little_maid.sealed_legacy_item";

    public ItemSealedLegacy(Identifier id) {
        super(new Properties().setId(ResourceKey.create(Registries.ITEM, id)).stacksTo(1).fireResistant());
    }

    @Override
    public boolean tlm$onEntityItemUpdate(ItemStack stack, ItemEntity entity) {
        AbstractStoreMaidItem.protectDrop(entity);
        return IItemEntity.super.tlm$onEntityItemUpdate(stack, entity);
    }

    @Override
    public boolean canFitInsideContainerItems() {
        return false;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        var held = player.getItemInHand(hand);
        var original = LegacyStack.retry(held, server);
        if (original.isEmpty() || player.getItemInHand(hand) != held) {
            player.sendSystemMessage(Component.translatable(HINT).withStyle(ChatFormatting.YELLOW));
            return InteractionResult.FAIL;
        }
        player.setItemInHand(hand, original);
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> lines, TooltipFlag flag) {
        lines.accept(Component.translatable(HINT).withStyle(ChatFormatting.YELLOW));
    }
}
