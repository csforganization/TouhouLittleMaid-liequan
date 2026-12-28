package com.github.tartaricacid.touhoulittlemaid.entity.task.meal;

import com.github.tartaricacid.touhoulittlemaid.compat.kaleidoscope.LunchBagFood;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagItem;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.ItemUseAnimation;

import javax.annotation.Nullable;

/** 森罗茶杯和部分酒类直接实现使用计时与饮用回调，没有 FOOD 或 CONSUMABLE 组件。 */
public final class MealItems {
    private static final Identifier BAG = Identifier.fromNamespaceAndPath("kaleidoscope_cookery", "transmutation_lunch_bag");

    private MealItems() {}

    public static boolean isBag(ItemStack stack) {
        return !stack.isEmpty() && BAG.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    /** 部分联动的成叠茶酒会直接把空杯丢在地上。开喝前先将其余饮品收好，空间不足则不动原栈。 */
    public static boolean prepareServing(EntityMaid maid, ItemStack inHand) {
        if (inHand.getCount() <= 1 || !isSpecialDrink(inHand)) return true;
        var rest = inHand.copyWithCount(inHand.getCount() - 1);
        try (var tx = Transaction.openOuter()) {
            if (!WorkInventory.store(maid, maid.getAvailableBackpackInv(), rest, false, tx).isEmpty()) return false;
            tx.commit();
        }
        inHand.setCount(1);
        return true;
    }

    public static boolean isDrink(ItemStack stack) {
        if (isSpecialDrink(stack)) return true;
        // 其他模组的常规饮品仍走 FOOD 的营养和有害效果检查。不能只凭饮用动画把药水当餐食。
        if (!stack.has(DataComponents.FOOD)) return false;
        var consumable = stack.get(DataComponents.CONSUMABLE);
        return consumable != null && consumable.consumeTicks() > 0
                && consumable.animation() == ItemUseAnimation.DRINK
                && !BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("minecraft");
    }

    public static boolean isSpecialDrink(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        // 果园的两款果茶沿用进食动画，仍按饮品处理喂食间隔。
        if (id.getNamespace().equals("kaleidoscope_orchard")
                && (id.getPath().equals("mangosteen_tea") || id.getPath().equals("lychee_cherry_tea"))) {
            return stack.has(DataComponents.FOOD) && stack.has(DataComponents.CONSUMABLE);
        }
        if (knownDrinkSource(id)) return stack.getUseAnimation() == ItemUseAnimation.DRINK;
        if (!stack.is(TagItem.MAID_DRINKS)) return false;
        var consumable = stack.get(DataComponents.CONSUMABLE);
        return consumable != null && consumable.consumeTicks() > 0 && stack.getUseAnimation() == ItemUseAnimation.DRINK;
    }

    // 读取包含组件覆写的真实样品，不能只看注册物品的默认栈。
    public static boolean possibleMeal(ItemStackTemplate sample) {
        if (sample.get(DataComponents.CONSUMABLE) != null) return true;
        var id = BuiltInRegistries.ITEM.getKey(sample.item().value());
        return BAG.equals(id) || knownDrinkSource(id);
    }

    private static boolean knownDrinkSource(Identifier id) {
        return switch (id.getNamespace()) {
            case "kaleidoscope_cookery", "kaleidoscope_flora", "kaleidoscope_tavern", "kaleidoscope_world_liquor",
                    "drinkbeer", "kaleidoscope_orchard", "kaleidoscope_christmas", "kaleidoscope_chinesefood", "kaleidoscope_end" -> true;
            case "ubesdelight" -> id.getPath().equals("milk_tea_ube");
            case "smc" -> id.getPath().equals("ice_tea");
            default -> false;
        };
    }

    public static boolean cookingOutput(ItemStack stack) {
        return stack.has(DataComponents.FOOD) || stack.is(TagItem.MAID_COOKING_INGREDIENTS) || isSpecialDrink(stack);
    }

    @Nullable
    public static FoodProperties nutrition(ItemStack stack) {
        if (isBag(stack)) {
            return ServerConfig.ALLOW_LUNCH_BAG.get() ? LunchBagFood.firstFood(stack) : null;
        }
        return stack.get(DataComponents.FOOD);
    }

    public static boolean specialMeal(ItemStack stack) {
        return isSpecialDrink(stack) || isBag(stack) && nutrition(stack) != null;
    }
}
