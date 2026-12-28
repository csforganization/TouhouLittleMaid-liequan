package com.github.tartaricacid.touhoulittlemaid.compat.jei;

import com.github.tartaricacid.touhoulittlemaid.client.event.ClientRecipeEvent;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.item.WirelessIOContainerGui;
import com.github.tartaricacid.touhoulittlemaid.compat.jei.category.AltarRecipeCategory;
import com.github.tartaricacid.touhoulittlemaid.compat.jei.handler.MaidContainerHandler;
import com.github.tartaricacid.touhoulittlemaid.compat.jei.handler.WirelessIOGhostHandler;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.CraftingTableBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.FurnaceBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.registration.IRecipeTransferRegistration;
import mezz.jei.api.registration.ISubtypeRegistration;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;

import java.util.List;

@JeiPlugin
public class MaidJeiPlugin implements IModPlugin {
    private static final Identifier UID = IdentifierUtil.modLoc("jei");
    private final MaidContainerHandler containerHandler = new MaidContainerHandler();

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        registration.addRecipeCategories(new AltarRecipeCategory(registration.getJeiHelpers().getGuiHelper()));
    }

    @Override
    public void registerItemSubtypes(ISubtypeRegistration registration) {
        registration.registerFromDataComponentTypes(InitItems.ENTITY_PLACEHOLDER, DataComponents.RECIPES);
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        registration.addIngredientInfo(
                InitItems.GARAGE_KIT.getDefaultInstance(),
                VanillaTypes.ITEM_STACK,
                Component.translatable("jei.touhou_little_maid.garage_kit.info")
        );

        for (var gohei : java.util.List.of(InitItems.HAKUREI_GOHEI, InitItems.SANAE_GOHEI)) {
            registration.addIngredientInfo(gohei.getDefaultInstance(), VanillaTypes.ITEM_STACK,
                    Component.translatable("jei.touhou_little_maid.gohei.info"),
                    Component.translatable("enchantment.touhou_little_maid.trajectory_correction.desc"));
        }
        registration.addRecipes(AltarRecipeCategory.TYPE, ClientRecipeEvent.ALTAR_RECIPES);
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        registration.addCraftingStation(AltarRecipeCategory.TYPE, InitItems.HAKUREI_GOHEI);
        registration.addCraftingStation(AltarRecipeCategory.TYPE, InitItems.SANAE_GOHEI);
    }

    @Override
    public void registerRecipeTransferHandlers(IRecipeTransferRegistration registration) {
        registration.addRecipeTransferHandler(new BackpackTransferInfo<>(CraftingTableBackpackContainer.class,
                CraftingTableBackpackContainer.TYPE, RecipeTypes.CRAFTING,
                (menu, recipe) -> menu.slots.stream().filter(slot -> slot.container instanceof CraftingContainer).toList()));
        registration.addRecipeTransferHandler(new BackpackTransferInfo<>(FurnaceBackpackContainer.class,
                FurnaceBackpackContainer.TYPE, RecipeTypes.SMELTING, MaidJeiPlugin::smeltingSlots));
        registration.addRecipeTransferHandler(new BackpackTransferInfo<>(FurnaceBackpackContainer.class,
                FurnaceBackpackContainer.TYPE, RecipeTypes.SMELTING_FUEL, (menu, recipe) -> List.of(menu.getFuelSlot())));
    }

    private static List<Slot> smeltingSlots(FurnaceBackpackContainer menu, RecipeHolder<SmeltingRecipe> recipe) {
        // 普通烧炼不动已有燃料。只有配方明确要求第二个输入（如湿海绵收水的空桶）才转移到燃料槽。
        for (var display : recipe.value().display()) {
            if (display instanceof FurnaceRecipeDisplay furnace) {
                SlotDisplay fuel = furnace.fuel();
                if (fuel instanceof SlotDisplay.WithRemainder remainder) {
                    fuel = remainder.input();
                }
                if (fuel != SlotDisplay.AnyFuel.INSTANCE && fuel != SlotDisplay.Empty.INSTANCE) {
                    return List.of(menu.getInputSlot(), menu.getFuelSlot());
                }
                break;
            }
        }
        return List.of(menu.getInputSlot());
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        registration.addGenericGuiContainerHandler(AbstractMaidContainerGui.class, containerHandler);
        registration.addGhostIngredientHandler(WirelessIOContainerGui.class, new WirelessIOGhostHandler());
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        containerHandler.setRecipeManager(runtime.getRecipeManager());
    }

    @Override
    public void onRuntimeUnavailable() {
        containerHandler.setRecipeManager(null);
    }

    @Override
    public Identifier getPluginUid() {
        return UID;
    }
}
