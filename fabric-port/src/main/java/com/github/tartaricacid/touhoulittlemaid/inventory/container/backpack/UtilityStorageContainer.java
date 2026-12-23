package com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack;

import com.github.tartaricacid.touhoulittlemaid.inventory.container.MaidMainContainer;
import com.github.tartaricacid.touhoulittlemaid.item.BackpackLevel;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

/** 两排普通扩展格。Shift 存入只到普通格，不触发合成、燃烧或流体转换。 */
abstract class UtilityStorageContainer extends MaidMainContainer {
    private final int storageEnd;

    UtilityStorageContainer(MenuType<?> type, int id, Inventory inventory, int entityId) {
        super(type, id, inventory, entityId);
        storageEnd = slots.size();
    }

    @Override
    protected final void addBackpackInv(Inventory inventory) {
        for (int i = BackpackLevel.EMPTY_CAPACITY; i < BackpackLevel.UTILITY_CAPACITY; i++) {
            int pos = i - BackpackLevel.EMPTY_CAPACITY;
            addSlot(BackpackSlot.create(maid, i, 143 + 18 * (pos % 6), 57 + 18 * (pos / 6)));
        }
    }

    @Override
    protected final int quickMoveDestinationEnd() {
        return storageEnd;
    }
}
