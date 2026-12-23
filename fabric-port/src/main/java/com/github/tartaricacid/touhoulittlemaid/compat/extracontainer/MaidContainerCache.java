package com.github.tartaricacid.touhoulittlemaid.compat.extracontainer;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.WeakHashMap;

/**
 * 女仆容器缓存，缓存女仆的容器列表（物品栏 + Accessories 栏上的背包）
 * 容器优先级：物品栏（永远为首个元素）> back 槽位背包 > accessories 槽位背包 > 其他槽位
 * 同槽位类型按 slotIndex 排序
 */
public class MaidContainerCache {
    private static final WeakHashMap<EntityMaid, List<ContainerRef>> CACHE = new WeakHashMap<>();

    public static List<ContainerRef> getContainers(EntityMaid maid) {
        List<ContainerRef> containers = CACHE.get(maid);
        if (containers == null) {
            containers = buildContainerRefs(maid);
            CACHE.put(maid, containers);
        }
        return containers;
    }

    public static void onEquipped(EntityMaid maid, ItemStack stack, String slotType, int slotIndex) {
        // 额外饰品槽位不在本端口的兼容范围内。
    }

    public static void onUnequipped(EntityMaid maid, String slotType, int slotIndex) {
        // 额外饰品槽位不在本端口的兼容范围内。
    }

    public static void invalidate(EntityMaid maid) {
        CACHE.remove(maid);
    }

    public static int getCacheSize() {
        return CACHE.size();
    }

    private static List<ContainerRef> buildContainerRefs(EntityMaid maid) {
        List<ContainerRef> containers = Lists.newArrayList();

        containers.add(new MaidInventoryRef());
        return containers;
    }
}
