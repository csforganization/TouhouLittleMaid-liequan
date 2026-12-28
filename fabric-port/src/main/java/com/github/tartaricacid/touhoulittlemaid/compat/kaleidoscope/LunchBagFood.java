package com.github.tartaricacid.touhoulittlemaid.compat.kaleidoscope;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.ysbbbbbb.kaleidoscopecookery.item.TransmutationLunchBagItem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;

/** 仅在已注册饭袋物品时加载森罗接口。女仆不满足原版饭袋的玩家判定，需单独扣除一份。 */
public final class LunchBagFood {
    private static boolean incompatible;

    private LunchBagFood() {}

    public static ItemStack finish(EntityMaid maid, ItemStack bag) {
        if (maid.level().isClientSide() || incompatible || !ServerConfig.ALLOW_LUNCH_BAG.get()) return bag;
        try {
            var contents = TransmutationLunchBagItem.getItems(bag);
            for (int i = 0; i < contents.getSlots(); i++) {
                ItemStack stack = contents.getStackInSlot(i);
                if (!stack.has(DataComponents.CONSUMABLE) || !stack.has(DataComponents.FOOD)) continue;
                var meal = contents.extractItem(i, 1, false);
                if (meal.isEmpty()) return bag;
                TransmutationLunchBagItem.setItems(bag, contents);
                var returned = meal.finishUsingItem(maid.level(), maid);
                if (!returned.isEmpty()) ItemsUtil.giveItemToMaid(maid, returned);
                break;
            }
        } catch (LinkageError error) {
            incompatible = true;
            TouhouLittleMaid.LOGGER.warn("Lunch bag integration unavailable: {}", error.getClass().getSimpleName());
        }
        return bag;
    }

    @Nullable
    public static FoodProperties firstFood(ItemStack bag) {
        if (incompatible) return null;
        try {
            var contents = TransmutationLunchBagItem.getItems(bag);
            for (int i = 0; i < contents.getSlots(); i++) {
                ItemStack food = contents.getStackInSlot(i);
                if (!food.isEmpty() && food.has(DataComponents.CONSUMABLE) && food.has(DataComponents.FOOD)) {
                    return food.get(DataComponents.FOOD);
                }
            }
        } catch (LinkageError error) {
            incompatible = true;
            TouhouLittleMaid.LOGGER.warn("Lunch bag integration unavailable: {}", error.getClass().getSimpleName());
        }
        return null;
    }
}
