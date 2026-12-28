package com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidItemManager;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.fabricmc.fabric.api.transfer.v1.context.ContainerItemContext;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidStorage;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class TankBackpackContainer extends UtilityStorageContainer {
    public static final ExtendedMenuType<TankBackpackContainer, Integer> TYPE =
            new ExtendedMenuType<>(TankBackpackContainer::new, ByteBufCodecs.INT);
    private final ContainerData data;

    public TankBackpackContainer(int id, Inventory inventory, int entityId) {
        super(TYPE, id, inventory, entityId);
        TankBackpackData server = inventory.player instanceof ServerPlayer ? maid.getBackpackManager().getTankData() : null;
        var tank = server == null ? new SimpleContainer(2) : server;
        data = server == null ? new SimpleContainerData(2) : server.getDataAccess();
        addSlot(new FluidSlot(tank, 0, 101, "tank_input"));
        addSlot(new FluidSlot(tank, 1, 140, "tank_output"));
        addDataSlots(data);
    }

    public int getFluidCount() {
        return data.get(0);
    }

    public FluidVariant getFluid() {
        var fluid = BuiltInRegistries.FLUID.byId(data.get(1));
        return fluid == null || getFluidCount() <= 0 ? FluidVariant.blank() : FluidVariant.of(fluid);
    }

    private static final class FluidSlot extends Slot {
        private final Identifier sprite;

        FluidSlot(SimpleContainer tank, int index, int y, String name) {
            super(tank, index, 161, y);
            sprite = IdentifierUtil.modLoc("container/slot/" + name);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            if (!MaidItemManager.canInsertItem(stack)) {
                return false;
            }
            try {
                var storage = ContainerItemContext.withConstant(stack).find(FluidStorage.ITEM);
                if (storage == null) return false;
                return getContainerSlot() == 0 ? !stack.is(Items.BUCKET) && storage.supportsExtraction() : storage.supportsInsertion();
            } catch (RuntimeException | LinkageError unavailable) {
                // 容器能力由物品所属模组提供。查询失败时保持鼠标上的物品，不能让菜单失效。
                return false;
            }
        }

        @Override
        public int getMaxStackSize() {
            return 1;
        }

        @Override
        public Identifier getNoItemIcon() {
            return sprite;
        }
    }
}
