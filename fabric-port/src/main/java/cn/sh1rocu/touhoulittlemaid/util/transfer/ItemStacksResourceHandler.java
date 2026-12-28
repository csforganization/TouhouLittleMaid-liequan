/*
 * Copyright (c) NeoForged and contributors
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package cn.sh1rocu.touhoulittlemaid.util.transfer;

import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacySlots;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.impl.transfer.item.ItemVariantImpl;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public class ItemStacksResourceHandler extends StacksResourceHandler<ItemStack, ItemVariant> {
    public ItemStacksResourceHandler(int size) {
        super(size, ItemStack.EMPTY, SafeItemStacks.OPTIONAL);
    }

    public ItemStacksResourceHandler(NonNullList<ItemStack> stacks) {
        super(stacks, ItemStack.EMPTY, SafeItemStacks.OPTIONAL);
    }

    @Override
    public void serialize(ValueOutput output) {
        var list = output.list(VALUE_IO_KEY, SafeItemStacks.OPTIONAL);
        for (int i = 0; i < stacks.size(); i++) list.add(stacks.get(i));
    }

    // 直接核对现有槽位，不构造 ItemVariant，不复制物品，也不重复编解码组件。
    public final boolean matchesSavedSlots(Tag saved) {
        if (!(saved instanceof CompoundTag table) || !(table.get(VALUE_IO_KEY) instanceof ListTag rows)
                || rows.size() != stacks.size()) return false;
        for (int slot = 0; slot < stacks.size(); slot++) {
            if (!matchesSavedItem(stacks.get(slot), rows.get(slot))) return false;
        }
        return true;
    }

    public static boolean matchesSavedItem(ItemStack item, Tag saved) {
        if (item.isEmpty()) return saved == null || saved instanceof CompoundTag row && row.isEmpty();
        if (!(saved instanceof CompoundTag row) || !BuiltInRegistries.ITEM.getKey(item.getItem()).toString()
                .equals(row.getStringOr("id", ""))) return false;
        int count = item.getCount();
        return row.contains("count") ? LegacyRecord.integer(row.get("count"), count, count) : count == 1;
    }

    @Override
    public void deserialize(ValueInput input) {
        // 存档只指定内容，窗口、装备包装器和槽位日志都以构造时的容量为准。
        stacks.clear();
        int index = 0;
        var contents = LegacySlots.forPositional(input, VALUE_IO_KEY, stacks.size());
        for (ItemStack stack : contents.listOrEmpty(VALUE_IO_KEY, SafeItemStacks.OPTIONAL)) {
            if (index == stacks.size()) break;
            stacks.set(index++, stack);
        }
    }

    @Override
    public ItemVariant getResourceFrom(ItemStack stack) {
        return ItemVariant.of(stack);
    }

    @Override
    public int getAmountFrom(ItemStack stack) {
        return stack.getCount();
    }

    @Override
    protected ItemStack getStackFrom(ItemVariant resource, int amount) {
        // 取空时直接释放原堆的组件引用，避免空槽继续持有整盒内容。
        return amount == 0 ? ItemStack.EMPTY : resource.toStack(amount);
    }

    @SuppressWarnings("UnstableApiUsage")
    @Override
    protected int getCapacity(int index, ItemVariant resource) {
        return resource.isBlank() ? Item.ABSOLUTE_MAX_STACK_SIZE : Math.min(ItemVariantImpl.getMaxStackSize(resource), Item.ABSOLUTE_MAX_STACK_SIZE);
    }

    @Override
    protected ItemStack copyOf(ItemStack stack) {
        return stack.copy();
    }

    @Override
    public boolean matches(ItemStack stack, ItemVariant resource) {
        return resource.matches(stack);
    }
}
