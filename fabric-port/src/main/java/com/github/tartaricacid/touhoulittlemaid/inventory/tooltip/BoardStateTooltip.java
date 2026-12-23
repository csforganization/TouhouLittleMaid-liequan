package com.github.tartaricacid.touhoulittlemaid.inventory.tooltip;

import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition;
import net.minecraft.world.inventory.tooltip.TooltipComponent;

public record BoardStateTooltip(BoardPosition position) implements TooltipComponent {}
