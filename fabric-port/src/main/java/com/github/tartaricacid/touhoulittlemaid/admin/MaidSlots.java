package com.github.tartaricacid.touhoulittlemaid.admin;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.FurnaceBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.TankBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.SlottedStorage;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** 档案中的槽位用固定分组和组内下标定位，背包类型变化不能改变其他分组的含义。 */
public final class MaidSlots {
    public record Slot(String group, int index, ItemStack stack) {
        public MaidBrowserPackage.Slot preview() {
            var custom = stack.getCustomName();
            String name = custom == null ? "" : MaidDirectory.plain(custom.getString(64), 64);
            int max = stack.isDamageableItem() ? stack.getMaxDamage() : 0;
            return new MaidBrowserPackage.Slot(group, index, stack.getItem(), stack.getCount(), name,
                    max > 0 ? stack.getDamageValue() : 0, max, stack.isEnchanted());
        }

        public String key() {
            return group + "." + index;
        }
    }

    private MaidSlots() {}

    public static List<Slot> items(EntityMaid maid) {
        var result = new ArrayList<Slot>();
        for (String group : List.of("armor", "hands", "bag", "baubles", "task", "hidden")) {
            var storage = storage(maid, group);
            for (int i = 0; i < storage.getSlotCount(); i++) {
                // ItemUtil 从不可变 ItemVariant 创建独立栈，容器 getItem 则需另行复制。
                var stack = ItemUtil.getStack(storage, i);
                if (!stack.isEmpty()) result.add(new Slot(group, i, stack));
            }
        }
        for (String group : List.of("furnace", "tank")) {
            var container = utility(maid, group);
            if (container == null) continue;
            for (int i = 0; i < container.getContainerSize(); i++) {
                var stack = container.getItem(i);
                if (!stack.isEmpty()) result.add(new Slot(group, i, stack.copy()));
            }
        }
        return result;
    }

    static boolean unchanged(EntityMaid maid, List<Slot> expected) {
        var actual = items(maid);
        if (actual.size() != expected.size()) return false;
        for (int i = 0; i < actual.size(); i++) {
            var a = actual.get(i);
            var b = expected.get(i);
            if (a.index != b.index || !a.group.equals(b.group) || !ItemStack.matches(a.stack, b.stack)) return false;
        }
        return true;
    }

    static boolean unchanged(EntityMaid maid, Slot slot) {
        var storage = storage(maid, slot.group);
        if (storage != null) {
            return slot.index >= 0 && slot.index < storage.getSlotCount()
                    && ItemStack.matches(ItemUtil.getStack(storage, slot.index), slot.stack);
        }
        var container = utility(maid, slot.group);
        return container != null && slot.index >= 0 && slot.index < container.getContainerSize()
                && ItemStack.matches(container.getItem(slot.index), slot.stack);
    }

    static boolean clear(EntityMaid maid, Slot slot) {
        var storage = storage(maid, slot.group);
        if (storage != null && slot.index >= 0 && slot.index < storage.getSlotCount()) {
            if ("hands".equals(slot.group) && maid.isUsingItem()) maid.stopUsingItem();
            ItemsUtil.setStackInSlot(storage, slot.index, ItemStack.EMPTY);
            return ItemUtil.getStack(storage, slot.index).isEmpty();
        }
        var utility = utility(maid, slot.group);
        if (utility == null || slot.index < 0 || slot.index >= utility.getContainerSize()) return false;
        utility.setItem(slot.index, ItemStack.EMPTY);
        return utility.getItem(slot.index).isEmpty();
    }

    private static SlottedStorage<ItemVariant> storage(EntityMaid maid, String group) {
        return switch (group) {
            case "armor" -> maid.getArmorInvWrapper();
            case "hands" -> maid.getHandsInvWrapper();
            case "bag" -> maid.getMaidInv();
            case "baubles" -> maid.getMaidBauble();
            case "task" -> maid.getTaskInv();
            case "hidden" -> maid.getHideInv();
            default -> null;
        };
    }

    private static Container utility(EntityMaid maid, String group) {
        if ("furnace".equals(group) && maid.getMaidBackpackType() instanceof FurnaceBackpack) {
            return maid.getBackpackManager().getFurnaceData();
        }
        if ("tank".equals(group) && maid.getMaidBackpackType() instanceof TankBackpack) {
            return maid.getBackpackManager().getTankData();
        }
        return null;
    }
}
