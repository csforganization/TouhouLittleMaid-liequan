package com.github.tartaricacid.touhoulittlemaid.compat.jei;

import com.github.tartaricacid.touhoulittlemaid.inventory.container.MaidMainContainer;
import mezz.jei.api.recipe.transfer.IRecipeTransferInfo;
import mezz.jei.api.recipe.types.IRecipeType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;

import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

/** JEI 负责转移；这里只指定当前菜单的材料来源和配方格，不依赖旧版网络槽号。 */
record BackpackTransferInfo<C extends MaidMainContainer, R>(Class<C> containerClass, MenuType<C> menuType,
        IRecipeType<R> recipeType, BiFunction<C, R, List<Slot>> inputs) implements IRecipeTransferInfo<C, R> {
    @Override
    public Class<C> getContainerClass() {
        return containerClass;
    }

    @Override
    public Optional<MenuType<C>> getMenuType() {
        return Optional.of(menuType);
    }

    @Override
    public IRecipeType<R> getRecipeType() {
        return recipeType;
    }

    @Override
    public boolean canHandle(C menu, R recipe) {
        var player = Minecraft.getInstance().player;
        return player != null && player.containerMenu == menu && menu.stillValid(player);
    }

    @Override
    public List<Slot> getRecipeSlots(C menu, R recipe) {
        return inputs.apply(menu, recipe);
    }

    @Override
    public List<Slot> getInventorySlots(C menu, R recipe) {
        // 玩家背包和女仆储物格不连续，中间隔着护甲与双手；退料也不能进入这些装备槽。
        return menu.slots.stream().filter(slot -> slot.container instanceof Inventory
                || slot instanceof MaidMainContainer.BackpackSlot).toList();
    }
}
