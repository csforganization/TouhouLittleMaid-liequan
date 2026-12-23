package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.inventory.tooltip.BoardStateTooltip;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.Optional;
import java.util.function.Consumer;

public final class ItemBoardState extends Item {
    private final BoardPosition.Type game;

    public ItemBoardState(Identifier id, BoardPosition.Type game) {
        super(new Properties().setId(ResourceKey.create(Registries.ITEM, id)));
        this.game = game;
    }

    public BoardPosition.Type game() {
        return game;
    }

    public Optional<BoardPosition> position(ItemStack stack) {
        BoardState state = stack.get(InitDataComponent.BOARD_STATE);
        return state == null || !stack.is(this) ? Optional.empty() : game.decode(state.data());
    }

    @Override
    @Environment(EnvType.CLIENT)
    public Optional<TooltipComponent> getTooltipImage(ItemStack stack) {
        if (!Minecraft.getInstance().hasShiftDown()) return Optional.empty();
        return position(stack).map(BoardStateTooltip::new);
    }

    @Override
    @Environment(EnvType.CLIENT)
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> lines, TooltipFlag flags) {
        BoardState state = stack.get(InitDataComponent.BOARD_STATE);
        if (state == null) {
            lines.accept(Component.translatable("tooltips.touhou_little_maid.board_state.empty").withStyle(ChatFormatting.GRAY));
            return;
        }
        if (position(stack).isEmpty()) {
            lines.accept(Component.translatable("tooltips.touhou_little_maid.board_state.invalid").withStyle(ChatFormatting.RED));
            return;
        }
        BoardState.Display info = state.display();
        if (!info.description().isBlank()) {
            lines.accept(Component.translatable(info.description()).withStyle(ChatFormatting.GRAY));
        }
        if (!info.author().isBlank()) {
            lines.accept(Component.translatable("tooltips.touhou_little_maid.board_state.author", info.author()).withStyle(ChatFormatting.GRAY));
        }
        if (!Minecraft.getInstance().hasShiftDown()) {
            lines.accept(Component.translatable("board_state.touhou_little_maid.show_picture")
                    .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        }
    }
}
