package com.github.tartaricacid.touhoulittlemaid.event.maid;

import cn.sh1rocu.touhoulittlemaid.api.event.LivingEntityUseItemFinishEvent;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public final class MaidMealRemainder {
    public static void onFinish(LivingEntityUseItemFinishEvent event) {
        if (!(event.getEntity() instanceof EntityMaid maid) || !(maid.level() instanceof ServerLevel)) {
            return;
        }
        // 原版已将 USE_REMAINDER 放入手中，或在堆叠时交给 handleExtraItemsCreatedOnUse。
        ItemStack food = event.getItem();
        ItemStack result = event.getResultStack();
        if (!food.has(DataComponents.FOOD) || food.has(DataComponents.USE_REMAINDER)
                || result.getCount() != food.getCount() - 1 || (!result.isEmpty() && !ItemStack.isSameItem(food, result))) {
            return;
        }
        var crafting = food.getItem().getCraftingRemainder();
        ItemStack container = crafting == null ? configuredContainer(food) : crafting.create();
        if (container.isEmpty()) {
            return;
        }
        if (result.isEmpty()) {
            event.setResultStack(container);
        } else {
            maid.handleExtraItemsCreatedOnUse(container);
        }
    }

    private static ItemStack configuredContainer(ItemStack food) {
        String id = ItemsUtil.getItemId(food.getItem());
        for (Object entry : MaidConfig.MAID_EATEN_RETURN_CONTAINER_LIST.get()) {
            if (entry instanceof List<?> pair && pair.size() == 2 && id.equals(pair.get(0)) && pair.get(1) instanceof String name) {
                Identifier key = Identifier.tryParse(name);
                return key == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(key).map(ItemStack::new).orElse(ItemStack.EMPTY);
            }
        }
        return ItemStack.EMPTY;
    }
}
