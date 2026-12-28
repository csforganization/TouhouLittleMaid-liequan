package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.api.task.meal.IMaidMeal;
import com.github.tartaricacid.touhoulittlemaid.api.task.meal.MaidMealType;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.DefaultMaidHealSelfMeal;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MaidMealManager;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MealItems;
import com.github.tartaricacid.touhoulittlemaid.util.HandUtils;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public class MaidHealSelfTask extends MaidCheckRateTask {
    private static final int MAX_DELAY_TIME = 50;
    // TODO 配置文件管控
    private static final int MAX_CHECK_MISSING_HEATH = 2;

    public MaidHealSelfTask() {
        super(ImmutableMap.of());
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel serverLevel, EntityMaid maid) {
        if (super.checkExtraStartConditions(serverLevel, maid)) {
            float missingHealth = maid.getMaxHealth() - maid.getHealth();
            return !WorkHand.busy(maid) && maid.getTask().enableEating(maid)
                    && missingHealth >= MAX_CHECK_MISSING_HEATH;
        }
        return false;
    }

    @Override
    protected void start(ServerLevel serverLevel, EntityMaid maid, long gameTime) {
        List<IMaidMeal> maidMeals = MaidMealManager.getMaidMeals(MaidMealType.HEAL_MEAL);

        // 先查询手部的物品能否吃：能就直接开吃，否就进行后续工作
        for (InteractionHand hand : HandUtils.NATIVE_HANDS) {
            if (eatInHand(maid, hand, maidMeals)) return;
        }

        // 对手部进行处理：如果没有空的手部，那就取副手
        InteractionHand eatHand = InteractionHand.OFF_HAND;
        for (InteractionHand hand : HandUtils.NATIVE_HANDS) {
            if (maid.getItemInHand(hand).isEmpty()) {
                eatHand = hand;
                break;
            }
        }
        var backpackInv = maid.getAvailableBackpackInv();
        // 默认过滤器只负责触发补货；实际选餐按槽位、注册顺序检查所有回血餐。
        ItemsUtil.findStackSlot(backpackInv, DefaultMaidHealSelfMeal::isHealMeal);
        for (int slot = 0; slot < backpackInv.size(); slot++) {
            ItemStack stack = ItemUtil.getStack(backpackInv, slot);
            if (stack.isEmpty()) continue;
            for (IMaidMeal meal : maidMeals) {
                if (meal.canMaidEat(maid, stack, eatHand)) {
                    int take = stack.getCount() > 1 && MealItems.isDrink(stack) ? 1 : stack.getCount();
                    ItemStack food = ItemsUtil.extractItem(backpackInv, slot, take, false, null);
                    if (food.isEmpty()) return;
                    ItemStack previous = maid.getItemInHand(eatHand).copy();
                    maid.setItemInHand(eatHand, food);
                    maid.memoryHandItemStack(previous);
                    eatInHand(maid, eatHand, maidMeals);
                    return;
                }
            }
        }
        if (WorkInventory.active(maid)) {
            var hand = eatHand;
            var food = WorkInventory.extract(maid, backpackInv,
                    s -> maidMeals.stream().anyMatch(m -> m.canMaidEat(maid, s, hand)), 1, null);
            if (!food.isEmpty()) {
                maid.memoryHandItemStack(maid.getItemInHand(hand).copy());
                maid.setItemInHand(hand, food);
                eatInHand(maid, hand, maidMeals);
            }
        }
    }

    private static boolean eatInHand(EntityMaid maid, InteractionHand hand, List<IMaidMeal> meals) {
        ItemStack stack = maid.getItemInHand(hand);
        if (stack.isEmpty()) return false;
        for (IMaidMeal meal : meals) {
            if (meal.canMaidEat(maid, stack, hand)) {
                if (!MealItems.prepareServing(maid, stack)) return false;
                meal.onMaidEat(maid, stack, hand);
                return true;
            }
        }
        return false;
    }
}
