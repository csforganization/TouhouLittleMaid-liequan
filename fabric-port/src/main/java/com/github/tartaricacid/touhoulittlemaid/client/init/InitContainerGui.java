package com.github.tartaricacid.touhoulittlemaid.client.init;

import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.backpack.*;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.config.MaidConfigContainerGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.task.AttackTaskConfigGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.task.DefaultMaidTaskConfigGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.item.PicnicBasketContainerScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.item.WirelessIOContainerGui;
import com.github.tartaricacid.touhoulittlemaid.init.InitContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.MaidMainContainer;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.world.inventory.MenuType;

public final class InitContainerGui {
    public static void clientSetup() {
        MenuScreens.register(InitContainer.MAID_EMPTY_BACKPACK_CONTAINER, EmptyBackpackContainerScreen::new);
        MenuScreens.register(InitContainer.MAID_SMALL_BACKPACK_CONTAINER, SmallBackpackContainerScreen::new);
        MenuScreens.register(InitContainer.MAID_MIDDLE_BACKPACK_CONTAINER, MiddleBackpackContainerScreen::new);
        MenuScreens.register(InitContainer.MAID_BIG_BACKPACK_CONTAINER, BigBackpackContainerScreen::new);
        registerUtility(InitContainer.MAID_CRAFTING_TABLE_BACKPACK_CONTAINER, "maid_crafting_table");
        registerUtility(InitContainer.MAID_ENDER_CHEST_CONTAINER, "maid_ender_chest");
        registerUtility(InitContainer.MAID_FURNACE_CONTAINER, "maid_furnace");
        registerUtility(InitContainer.MAID_TANK_CONTAINER, "maid_tank");

        MenuScreens.register(InitContainer.MAID_BAUBLE_CONTAINER, BaubleContainerScreen::new);
        MenuScreens.register(InitContainer.MAID_CONFIG_CONTAINER, MaidConfigContainerGui::new);
        MenuScreens.register(InitContainer.WIRELESS_IO_CONTAINER, WirelessIOContainerGui::new);
        MenuScreens.register(InitContainer.PICNIC_BASKET_CONTAINER, PicnicBasketContainerScreen::new);

        MenuScreens.register(InitContainer.DEFAULT_MAIK_TASK_CONFIG, DefaultMaidTaskConfigGui::new);
        MenuScreens.register(InitContainer.ATTACK_TASK_CONFIG, AttackTaskConfigGui::new);
    }

    private static <T extends MaidMainContainer> void registerUtility(MenuType<T> type, String texture) {
        MenuScreens.<T, UtilityBackpackContainerScreen<T>>register(type,
                (menu, inventory, title) -> new UtilityBackpackContainerScreen<>(menu, inventory, title, texture));
    }
}
