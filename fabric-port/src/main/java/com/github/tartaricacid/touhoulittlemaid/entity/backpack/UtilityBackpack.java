package com.github.tartaricacid.touhoulittlemaid.entity.backpack;

import com.github.tartaricacid.touhoulittlemaid.api.backpack.IMaidBackpack;
import com.github.tartaricacid.touhoulittlemaid.api.backpack.MaidBackpackRenderData;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.backpack.UtilityBackpackRenderData;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.MaidMainContainer;
import com.github.tartaricacid.touhoulittlemaid.item.BackpackLevel;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** 菜单提供额外功能，只有普通储物格计入女仆的可拾取容量。 */
class UtilityBackpack extends IMaidBackpack {
    private final Item item;
    private final int capacity;
    private final ExtendedMenuType<? extends MaidMainContainer, Integer> type;

    UtilityBackpack(Item item, int capacity, ExtendedMenuType<? extends MaidMainContainer, Integer> type) {
        this.item = item;
        this.capacity = capacity;
        this.type = type;
    }

    @Override
    public Identifier getId() {
        return BuiltInRegistries.ITEM.getKey(item);
    }

    @Override
    public Item getItem() {
        return item;
    }

    @Override
    public int getAvailableMaxContainerIndex() {
        return capacity;
    }

    @Override
    public void onTakeOff(ItemStack stack, Player player, EntityMaid maid) {
        if (maid.level() instanceof ServerLevel level) {
            var inventory = extraInventory(maid);
            if (inventory != null) {
                inventory.removeAllItems().forEach(item -> maid.spawnAtLocation(level, item));
            }
        }
        if (capacity > BackpackLevel.EMPTY_CAPACITY) {
            dropRelativeItems(stack, maid);
        }
    }

    protected SimpleContainer extraInventory(EntityMaid maid) {
        return null;
    }

    @Override
    public void onSpawnTombstone(EntityMaid maid, EntityTombstone tombstone) {
        var inventory = extraInventory(maid);
        if (inventory != null) {
            inventory.removeAllItems().forEach(tombstone::insertItem);
        }
    }

    @Override
    public MaidBackpackRenderData getRenderData() {
        return new UtilityBackpackRenderData(BuiltInRegistries.ITEM.getKey(item));
    }

    @Override
    public MenuProvider getGuiProvider(int entityId) {
        return new ExtendedMenuProvider<Integer>() {
            @Override
            public Integer getScreenOpeningData(ServerPlayer player) {
                return entityId;
            }

            @Override
            public Component getDisplayName() {
                return item.getName(item.getDefaultInstance());
            }

            @Override
            public MaidMainContainer createMenu(int index, Inventory inventory, Player player) {
                return type.create(index, inventory, entityId);
            }

            @Override
            public boolean shouldCloseCurrentScreen() {
                return false;
            }
        };
    }
}
