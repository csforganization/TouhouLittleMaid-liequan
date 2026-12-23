package com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack;

import com.github.tartaricacid.touhoulittlemaid.inventory.container.MaidMainContainer;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.PlayerEnderChestContainer;
import net.minecraft.world.inventory.Slot;

public final class EnderChestBackpackContainer extends MaidMainContainer {
    public static final ExtendedMenuType<EnderChestBackpackContainer, Integer> TYPE =
            new ExtendedMenuType<>(EnderChestBackpackContainer::new, ByteBufCodecs.INT);

    public EnderChestBackpackContainer(int id, Inventory inventory, int entityId) {
        super(TYPE, id, inventory, entityId);
    }

    @Override
    protected void addBackpackInv(Inventory inventory) {
        // 直接使用打开者的原版末影箱。女仆的存档、掉落和拾取均不接触这 27 格。
        PlayerEnderChestContainer chest = inventory.player.getEnderChestInventory();
        int index = 0;
        for (int row = 0; row < 5; row++) {
            int start = row == 0 || row == 4 ? 0 : 1;
            for (int col = start; col < 6; col++) {
                addSlot(new Slot(chest, index++, 143 + 18 * col, 61 + 18 * row));
            }
        }
    }
}
