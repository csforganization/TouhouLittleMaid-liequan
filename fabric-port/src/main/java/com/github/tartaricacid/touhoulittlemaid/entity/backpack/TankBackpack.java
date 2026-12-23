package com.github.tartaricacid.touhoulittlemaid.entity.backpack;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.TankBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.item.BackpackLevel;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;

public final class TankBackpack extends UtilityBackpack {
    private static final Identifier ID = IdentifierUtil.modLoc("tank");

    TankBackpack() {
        super(InitItems.TANK_BACKPACK, BackpackLevel.TANK_CAPACITY, TankBackpackContainer.TYPE);
    }

    @Override
    public Identifier getId() {
        return ID;
    }

    @Override
    protected TankBackpackData extraInventory(EntityMaid maid) {
        return maid.getBackpackManager().getTankData();
    }

    @Override
    public void onPutOn(ItemStack stack, Player player, EntityMaid maid) {
        var fluid = stack.get(InitDataComponent.TANK_BACKPACK_TAG);
        if (fluid != null) {
            extraInventory(maid).loadFluidTag(fluid);
        }
    }

    @Override
    public ItemStack getTakeOffItemStack(ItemStack stack, @Nullable Player player, EntityMaid maid) {
        ItemStack result = getItem().getDefaultInstance();
        result.set(InitDataComponent.TANK_BACKPACK_TAG, extraInventory(maid).fluidTag());
        return result;
    }
}
