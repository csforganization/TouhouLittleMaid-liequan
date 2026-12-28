package com.github.tartaricacid.touhoulittlemaid.entity.task.meal;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.task.meal.IMaidMeal;
import com.github.tartaricacid.touhoulittlemaid.api.task.meal.MaidMealType;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Consumable;

import java.util.Collections;
import java.util.List;
import java.util.Map;

public class MaidMealManager {
    private static Map<MaidMealType, List<IMaidMeal>> ALL_MEAL_TYPES;

    public MaidMealManager() {
        ALL_MEAL_TYPES = Maps.newEnumMap(MaidMealType.class);
    }

    public static void init() {
        MaidMealManager manager = new MaidMealManager();
        manager.addMaidMeal(MaidMealType.WORK_MEAL, new DefaultMaidWorkMeal());
        manager.addMaidMeal(MaidMealType.HEAL_MEAL, new DefaultMaidHealSelfMeal());
        manager.addMaidMeal(MaidMealType.HOME_MEAL, new DefaultMaidHomeMeal());
        for (ILittleMaid littleMaid : TouhouLittleMaid.EXTENSIONS) {
            littleMaid.addMaidMeal(manager);
        }
        ALL_MEAL_TYPES = ImmutableMap.copyOf(ALL_MEAL_TYPES);
    }

    public void addMaidMeal(MaidMealType type, IMaidMeal maidMeal) {
        ALL_MEAL_TYPES.putIfAbsent(type, Lists.newArrayList());
        ALL_MEAL_TYPES.get(type).add(maidMeal);
    }

    static boolean isTimedFood(ItemStack stack) {
        // 默认餐食依赖持续使用结束时的回调来消费物品、归还暂存的副手。
        if (MealItems.isBag(stack)) return MealItems.nutrition(stack) != null;
        if (MealItems.isSpecialDrink(stack)) return true;
        Consumable consumable = stack.get(DataComponents.CONSUMABLE);
        return stack.has(DataComponents.FOOD) && consumable != null && consumable.consumeTicks() > 0;
    }

    public static float mealValue(FoodProperties food) {
        // 26.2 的 saturation 已是饱和值，不是 1.20.1 的 saturationModifier。
        return food.nutrition() + food.saturation();
    }

    public static List<IMaidMeal> getMaidMeals(MaidMealType type) {
        List<IMaidMeal> maidMeals = ALL_MEAL_TYPES.get(type);
        if (maidMeals == null) {
            return Collections.emptyList();
        }
        return maidMeals;
    }
}
