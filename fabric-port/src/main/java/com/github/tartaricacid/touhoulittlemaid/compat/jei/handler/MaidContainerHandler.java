package com.github.tartaricacid.touhoulittlemaid.compat.jei.handler;

import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.CraftingTableBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.FurnaceBackpackContainer;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.gui.handlers.IGuiClickableArea;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.types.IRecipeType;
import net.minecraft.client.renderer.Rect2i;
import org.jspecify.annotations.Nullable;

import java.util.List;

public class MaidContainerHandler implements IGuiContainerHandler<AbstractMaidContainerGui<?>> {
    private static final Arrow CRAFTING = new Arrow(213, 121, 13, 12, RecipeTypes.CRAFTING);
    private static final Arrow FURNACE = new Arrow(183, 118, 28, 24, RecipeTypes.SMELTING, RecipeTypes.SMELTING_FUEL);
    private @Nullable IRecipeManager recipes;

    public void setRecipeManager(@Nullable IRecipeManager recipes) {
        this.recipes = recipes;
    }

    @Override
    public List<IGuiClickableArea> getGuiClickableAreas(AbstractMaidContainerGui<?> screen, double x, double y) {
        Arrow arrow = switch (screen.getMenu()) {
            case CraftingTableBackpackContainer ignored -> CRAFTING;
            case FurnaceBackpackContainer ignored -> FURNACE;
            default -> null;
        };
        if (arrow == null || recipes == null || !arrow.area().getArea().contains((int) x, (int) y)) {
            return List.of();
        }
        // 与 JEI 点击时的分类查询保持一致。没有烧炼配方时仍可能有燃料页。
        return recipes.createRecipeCategoryLookup().limitTypes(arrow.types()).get().findAny().isPresent()
                ? List.of(arrow.area()) : List.of();
    }

    @Override
    public List<Rect2i> getGuiExtraAreas(AbstractMaidContainerGui<?> containerScreen) {
        return containerScreen.getExclusionArea();
    }

    private record Arrow(IGuiClickableArea area, List<IRecipeType<?>> types) {
        private Arrow(int x, int y, int width, int height, IRecipeType<?>... types) {
            this(IGuiClickableArea.createBasic(x, y, width, height, types), List.of(types));
        }
    }
}
