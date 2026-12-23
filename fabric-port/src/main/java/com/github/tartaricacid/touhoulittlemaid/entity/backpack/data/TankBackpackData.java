package com.github.tartaricacid.touhoulittlemaid.entity.backpack.data;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.fabric.api.transfer.v1.context.ContainerItemContext;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidConstants;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidStorage;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.fluid.base.SingleFluidStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ContainerStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageUtil;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/** 流体以 Fabric 原生单位储存；只有菜单和提示换算为 mB。 */
public final class TankBackpackData extends SimpleContainer {
    public static final long CAPACITY = 10 * FluidConstants.BUCKET;
    public static final int CAPACITY_MB = 10_000;
    private final EntityMaid maid;
    private final SimpleContainerData data = new SimpleContainerData(2);
    private final SingleFluidStorage tank = SingleFluidStorage.withFixedCapacity(CAPACITY, this::syncGauge);

    public TankBackpackData(EntityMaid maid) {
        super(2);
        this.maid = maid;
    }

    public SimpleContainerData getDataAccess() {
        return data;
    }

    public static int milliBuckets(long amount) {
        return (int) (amount * 1000 / FluidConstants.BUCKET);
    }

    private void syncGauge() {
        data.set(0, milliBuckets(tank.getAmount()));
        data.set(1, BuiltInRegistries.FLUID.getId(tank.getResource().getFluid()));
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        // 读档直接恢复列表，不会重复触发转桶。失败的容器留在原槽，可直接取回。
        boolean moved = stack.getCount() == 1 && transfer(slot, stack);
        super.setItem(slot, moved ? ItemStack.EMPTY : stack);
    }

    private boolean transfer(int slot, ItemStack stack) {
        var copy = new SimpleContainer(stack.copy());
        var context = ContainerItemContext.ofSingleSlot(ContainerStorage.of(copy, null).getSlot(0));
        var container = context.find(FluidStorage.ITEM);
        if (container == null) {
            return false;
        }
        try (Transaction tx = Transaction.openOuter()) {
            long moved = StorageUtil.move(slot == 0 ? container : tank, slot == 0 ? tank : container,
                    variant -> true, CAPACITY, tx);
            if (moved <= 0 || !ItemsUtil.insertItemStacked(maid.getAvailableInv(false), copy.getItem(0), false, tx).isEmpty()) {
                return false;
            }
            tx.commit();
            return true;
        }
    }

    public void save(ValueOutput output) {
        ContainerHelper.saveAllItems(output, getItems());
        tank.writeValue(output.child("fluid"));
    }

    public void read(ValueInput input) {
        clearContent();
        ContainerHelper.loadAllItems(input, getItems());
        readFluid(input.childOrEmpty("fluid"));
    }

    private void readFluid(ValueInput input) {
        tank.readValue(input);
        if (tank.amount <= 0 || tank.variant.isBlank()) {
            tank.amount = 0;
            tank.variant = FluidVariant.blank();
        }
        tank.amount = Math.min(CAPACITY, tank.amount);
        syncGauge();
    }

    // 物品只携带流体，功能格由卸包掉落或墓碑单独接收。
    public CompoundTag fluidTag() {
        return fluidTag(maid.registryAccess(), tank.variant, tank.amount);
    }

    public static CompoundTag fluidTag(HolderLookup.Provider registries, FluidVariant variant, long amount) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registries);
        var storage = SingleFluidStorage.withFixedCapacity(CAPACITY, () -> {});
        storage.variant = variant;
        storage.amount = amount;
        storage.writeValue(output);
        return output.buildResult();
    }

    public void loadFluidTag(CompoundTag tag) {
        readFluid(TagValueInput.create(ProblemReporter.DISCARDING, maid.registryAccess(), tag));
    }
}
