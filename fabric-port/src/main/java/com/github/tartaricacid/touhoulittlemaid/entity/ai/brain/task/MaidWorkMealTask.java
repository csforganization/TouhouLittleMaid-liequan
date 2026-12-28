package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.api.task.IFarmTask;
import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.api.task.meal.IMaidMeal;
import com.github.tartaricacid.touhoulittlemaid.api.task.meal.MaidMealType;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagItem;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.FavorabilityManager;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.Type;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFeedAnimal;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFishing;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskHoney;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.FieldCrops;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.DefaultMaidWorkMeal;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MealItems;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MaidMealManager;
import com.github.tartaricacid.touhoulittlemaid.util.HandUtils;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

public class MaidWorkMealTask extends MaidCheckRateTask {
    private static final int MAX_DELAY_TIME = 50;

    public MaidWorkMealTask() {
        super(ImmutableMap.of());
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel serverLevel, EntityMaid maid) {
        if (super.checkExtraStartConditions(serverLevel, maid)) {
            String workMealTypeName = Type.WORK_MEAL.getTypeName();
            FavorabilityManager manager = maid.getFavorabilityManager();
            return !WorkHand.busy(maid) && maid.getTask().enableEating(maid)
                    && manager.canAdd(workMealTypeName);
        }
        return false;
    }

    /** 工作餐不能消耗正在收集或投喂的物资，紧急回血与呼吸仍独立判断。 */
    private static boolean reserved(EntityMaid maid, IMaidTask task, ItemStack stack) {
        if (maid.getTaskManager().isCookingBusy() && maid.getTaskManager().cooking().reservedMeal(maid, stack)) return true;
        return switch (task) {
            case IFarmTask farm -> farm.isSeed(stack) || stack.is(TagItem.MAID_FARM_PRODUCTS) || FieldCrops.melonSlice(stack);
            case TaskHoney ignored -> stack.is(Items.HONEY_BOTTLE);
            case TaskFishing ignored -> stack.is(ItemTags.FISHES);
            case TaskFeedAnimal ignored -> stack.is(ItemTags.COW_FOOD) || stack.is(ItemTags.SHEEP_FOOD)
                    || stack.is(ItemTags.PIG_FOOD) || stack.is(ItemTags.CHICKEN_FOOD) || stack.is(ItemTags.RABBIT_FOOD);
            default -> false;
        };
    }

    @Override
    protected void start(ServerLevel serverLevel, EntityMaid maid, long gameTime) {
        List<IMaidMeal> maidMeals = MaidMealManager.getMaidMeals(MaidMealType.WORK_MEAL);

        var task = maid.getTask();
        // 先查询手部的物品能否吃：能就直接开吃，否就进行后续工作
        for (InteractionHand hand : HandUtils.NATIVE_HANDS) {
            ItemStack itemInHand = maid.getItemInHand(hand);

            if (itemInHand.isEmpty() || reserved(maid, task, itemInHand)) {
                continue;
            }

            for (IMaidMeal maidMeal : maidMeals) {
                if (maidMeal.canMaidEat(maid, itemInHand, hand)) {
                    if (!MealItems.prepareServing(maid, itemInHand)) break;
                    maidMeal.onMaidEat(maid, itemInHand, hand);
                    return;
                }
            }
        }

        // 对手部进行处理：如果没有空的手部，那就取副手
        InteractionHand eatHand = InteractionHand.OFF_HAND;
        for (InteractionHand hand : HandUtils.NATIVE_HANDS) {
            if (maid.getItemInHand(hand).isEmpty()) {
                eatHand = hand;
                break;
            }
        }
        ItemStack itemInHand = maid.getItemInHand(eatHand);

        // 尝试在背包中寻找食物放入
        boolean hasFood = false;
        var backpackInv = maid.getAvailableBackpackInv();

        // 若没有食物则借助此调用触发 MaidRequestItemEvent 来尝试获取食物
        if (!WorkInventory.active(maid)) {
            ItemsUtil.findStackSlot(backpackInv, s -> !reserved(maid, task, s) && DefaultMaidWorkMeal.isWorkMeal(s));
        }

        swapItemCheck:
        for (int i = 0; i < backpackInv.size(); i++) {
            int cnt = backpackInv.getAmountAsInt(i);
            if (cnt == 0) continue;
            ItemStack stack = backpackInv.getResource(i).toStack(cnt);
            if (stack.isEmpty() || reserved(maid, task, stack)) {
                continue;
            }
            for (IMaidMeal maidMeal : maidMeals) {
                if (maidMeal.canMaidEat(maid, stack, eatHand)) {
                    // 森罗等联动在整叠饮品上使用时会把空杯直接丢在地上。
                    int take = cnt > 1 && MealItems.isDrink(stack) ? 1 : cnt;
                    ItemStack foodStack = ItemsUtil.extractItem(backpackInv, i, take, false, null);
                    if (foodStack.isEmpty()) return;
                    ItemStack handStack = itemInHand.copy();
                    maid.setItemInHand(eatHand, foodStack);
                    maid.memoryHandItemStack(handStack);
                    itemInHand = maid.getItemInHand(eatHand);
                    hasFood = true;
                    break swapItemCheck;
                }
            }
        }

        // 收进星盘的果实和食材是农场产出。农务期间只从随身背包取工作餐。
        if (!hasFood && !(task instanceof IFarmTask) && WorkInventory.active(maid)) {
            var hand = eatHand;
            // 普通背包已按顺序检查过，直接检查星盘。扩展餐食可能接受没有食物组件的物品。
            boolean vanilla = maidMeals.size() == 1 && maidMeals.getFirst().getClass() == DefaultMaidWorkMeal.class;
            var chosen = WorkInventory.peekStored(maid, vanilla ? MealItems::possibleMeal : null, stack -> {
                if (reserved(maid, task, stack)) return false;
                for (int i = 0; i < maidMeals.size(); i++) {
                    if (maidMeals.get(i).canMaidEat(maid, stack, hand)) return true;
                }
                return false;
            });
            var meal = WorkInventory.exact(maid, backpackInv, chosen, 1, null);
            if (!meal.isEmpty()) {
                maid.memoryHandItemStack(itemInHand.copy());
                maid.setItemInHand(hand, meal);
                itemInHand = meal;
                hasFood = true;
            }
        }
        // 开吃
        if (hasFood) {
            for (IMaidMeal maidMeal : maidMeals) {
                if (maidMeal.canMaidEat(maid, itemInHand, eatHand)) {
                    maidMeal.onMaidEat(maid, itemInHand, eatHand);
                    return;
                }
            }
        }
    }
}
