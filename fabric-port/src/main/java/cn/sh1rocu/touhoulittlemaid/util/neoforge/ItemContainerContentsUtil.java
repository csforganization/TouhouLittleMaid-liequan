package cn.sh1rocu.touhoulittlemaid.util.neoforge;

import net.fabricmc.fabric.mixin.transfer.ItemContainerContentsAccessor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.ItemContainerContents;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@SuppressWarnings("UnstableApiUsage")
public class ItemContainerContentsUtil {
    private ItemContainerContentsUtil() {

    }

    public static int getSlots(ItemContainerContents contents) {
        var containerAccessor = (ItemContainerContentsAccessor) (Object) contents;
        return containerAccessor == null ? 0 : containerAccessor.fabric_getItems().size();
    }

    /** 只读检查单格，不拷贝物品、创建流或向调用者暴露底层列表。 */
    @Nullable
    public static ItemStackTemplate getTemplateInSlot(ItemContainerContents contents, int slot) {
        var containerAccessor = (ItemContainerContentsAccessor) (Object) contents;
        return containerAccessor == null ? null : containerAccessor.fabric_getItems().get(slot).orElse(null);
    }

    public static ItemStack getStackInSlot(ItemContainerContents contents, int slot) {
        var template = getTemplateInSlot(contents, slot);
        return template == null ? ItemStack.EMPTY : template.create();
    }

    /** 私有副本可改槽位。模板与组件补丁不可变，未动过的格子无需反序列化成物品栈。 */
    public static List<Optional<ItemStackTemplate>> copySlots(ItemContainerContents contents) {
        var accessor = (ItemContainerContentsAccessor) (Object) contents;
        return new ArrayList<>(accessor.fabric_getItems());
    }

    /** 与 fromItems 一样截掉末尾空槽，内部空槽和相对位置原样保留。 */
    public static ItemContainerContents fromSlots(List<Optional<ItemStackTemplate>> slots) {
        int size = slots.size();
        while (size > 0 && slots.get(size - 1).isEmpty()) size--;
        if (size == 0) return ItemContainerContents.EMPTY;
        return new ItemContainerContents(List.copyOf(size == slots.size() ? slots : slots.subList(0, size)));
    }

    public static void validateSlotIndex(ItemContainerContents contents, int slot) {
        if (slot < 0 || slot >= getSlots(contents)) {
            throw new UnsupportedOperationException("Slot " + slot + " not in valid range - [0," + getSlots(contents) + ")");
        }
    }
}
