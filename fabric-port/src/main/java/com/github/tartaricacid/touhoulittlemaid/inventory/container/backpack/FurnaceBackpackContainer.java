package com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.FurnaceBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidItemManager;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.FurnaceResultSlot;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.FurnaceBackpackData.*;

public final class FurnaceBackpackContainer extends UtilityStorageContainer {
    public static final ExtendedMenuType<FurnaceBackpackContainer, Integer> TYPE =
            new ExtendedMenuType<>(FurnaceBackpackContainer::new, ByteBufCodecs.INT);
    private final ContainerData data;
    private final Slot inputSlot;
    private final Slot fuelSlot;

    public FurnaceBackpackContainer(int id, Inventory inventory, int entityId) {
        super(TYPE, id, inventory, entityId);
        FurnaceBackpackData server = inventory.player instanceof ServerPlayer ? maid.getBackpackManager().getFurnaceData() : null;
        var furnace = server == null ? new SimpleContainer(3) : server;
        data = server == null ? new SimpleContainerData(2) : gauges(server.getDataAccess());
        inputSlot = addSlot(new Slot(furnace, 0, 161, 101) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return MaidItemManager.canInsertItem(stack);
            }
        });
        fuelSlot = addSlot(new Slot(furnace, 1, 161, 142) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return stack.is(Items.BUCKET) || inventory.player.level().fuelValues().isFuel(stack);
            }

            @Override
            public int getMaxStackSize(ItemStack stack) {
                return stack.is(Items.BUCKET) ? 1 : super.getMaxStackSize(stack);
            }
        });
        addSlot(new FurnaceResultSlot(inventory.player, furnace, 2, 221, 121));
        addDataSlots(data);
    }

    public Slot getInputSlot() {
        return inputSlot;
    }

    public Slot getFuelSlot() {
        return fuelSlot;
    }

    // 菜单属性包只传有符号 short。服务端保留完整 tick 数，客户端仅接收进度条宽度和火焰高度。
    private static ContainerData gauges(ContainerData timers) {
        return new SimpleContainerData(2) {
            @Override
            public int get(int index) {
                if (index == 0) {
                    return Math.clamp(timers.get(PROGRESS) * 24L / Math.max(1, timers.get(TOTAL)), 0, 24);
                }
                int lit = timers.get(LIT);
                return lit <= 0 ? 0 : 1 + Math.clamp(lit * 13L / Math.max(1, timers.get(DURATION)), 0, 12);
            }
        };
    }

    public int getBurnProgress() {
        return data.get(0);
    }

    public int getLitProgress() {
        return Math.max(0, data.get(1) - 1);
    }

    public boolean isLit() {
        return data.get(1) > 0;
    }
}
