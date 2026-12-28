package com.github.tartaricacid.touhoulittlemaid.entity.ai.fishing;

import com.github.tartaricacid.touhoulittlemaid.api.entity.fishing.IFishingType;
import com.github.tartaricacid.touhoulittlemaid.compat.aquaculture.AquacultureCompat;
import com.google.common.collect.Lists;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public final class FishingTypeManager {
    private static final List<IFishingType> FISHING_TYPES = Lists.newArrayList();
    private static final DefaultFishingType DEFAULT_FISHING_TYPE = new DefaultFishingType();

    public void addFishingType(IFishingType fishingType) {
        FISHING_TYPES.add(fishingType);
    }

    public static void init() {
        FishingTypeManager manager = new FishingTypeManager();
        AquacultureCompat.registerFishingType(manager);
    }

    /** 任务面板、星盘取竿、找座位与鱼钩存活检查使用相同的联动规则。 */
    public static boolean isFishingRod(ItemStack stack) {
        return !stack.isEmpty() && (DEFAULT_FISHING_TYPE.isFishingRod(stack)
                || !FISHING_TYPES.isEmpty() && getFishingType(stack) != DEFAULT_FISHING_TYPE);
    }

    public static IFishingType getFishingType(ItemStack itemStack) {
        for (IFishingType fishingType : FISHING_TYPES) {
            if (fishingType.isFishingRod(itemStack)) {
                return fishingType;
            }
        }
        return DEFAULT_FISHING_TYPE;
    }
}
