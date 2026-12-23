package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;

import java.util.function.Consumer;

/** 祭坛实体预览。只信任服务端当前配方；物品上的名称和模型仅供显示。 */
public final class ItemEntityPlaceholder extends Item {
    public ItemEntityPlaceholder(Identifier id) {
        super(new Properties().setId(ResourceKey.create(Registries.ITEM, id)).stacksTo(1));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        var keys = context.getItemInHand().get(DataComponents.RECIPES);
        if (context.getClickedFace() != Direction.UP || player == null || !player.canUseGameMasterBlocks()
                || keys == null || keys.size() != 1) {
            return InteractionResult.FAIL;
        }
        if (context.getLevel() instanceof ServerLevel level) {
            BlockPos pos = context.getClickedPos().above();
            var holder = level.recipeAccess().byKey(keys.getFirst()).orElse(null);
            if (!level.isInWorldBounds(pos) || !level.mayInteract(player, pos) || holder == null
                    || !(holder.value() instanceof AltarRecipe recipe) || recipe.isItemCraft()
                    || !recipe.trySpawnOutputEntity(level, pos, null)) {
                return InteractionResult.FAIL;
            }
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flag) {
        tooltip.accept(Component.translatable("tooltips.touhou_little_maid.entity_placeholder.preview").withStyle(ChatFormatting.GRAY));
        tooltip.accept(Component.translatable("tooltips.touhou_little_maid.entity_placeholder.use").withStyle(ChatFormatting.GRAY));
    }
}
