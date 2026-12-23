package com.github.tartaricacid.touhoulittlemaid.entity.backpack;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.FurnaceBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.FurnaceBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.item.BackpackLevel;

public final class FurnaceBackpack extends UtilityBackpack {
    FurnaceBackpack() {
        super(InitItems.FURNACE_BACKPACK, BackpackLevel.FURNACE_CAPACITY, FurnaceBackpackContainer.TYPE);
    }

    @Override
    protected FurnaceBackpackData extraInventory(EntityMaid maid) {
        return maid.getBackpackManager().getFurnaceData();
    }
}
