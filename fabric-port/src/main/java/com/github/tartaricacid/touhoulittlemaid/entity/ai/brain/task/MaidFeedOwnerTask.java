package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.task.IFeedTask;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFeedOwner;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MealItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.function.Predicate;
import java.util.function.UnaryOperator;

public class MaidFeedOwnerTask extends MaidHandTask {
    private static final int MAX_DELAY_TIME = 20;
    private final IFeedTask task;
    private final float walkSpeed;
    private long nextDrink;
    private final int closeEnoughDist;

    public MaidFeedOwnerTask(IFeedTask task, int closeEnoughDist, float walkSpeed) {
        super(ImmutableMap.of(MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT));
        this.task = task;
        this.walkSpeed = walkSpeed;
        this.closeEnoughDist = closeEnoughDist;
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid maid) {
        if (super.checkExtraStartConditions(worldIn, maid) && !WorkHand.busy(maid)) {
            LivingEntity owner = maid.getOwner();
            if (owner instanceof Player player && owner.isAlive() && !owner.isSpectator()
                    && owner.level() == worldIn && maid.isWithinHome(owner.blockPosition())) {
                if (task.getClass() == TaskFeedOwner.class && !TaskFeedOwner.needsFoodOrTreatment(player)) return false;
                if (owner.closerThan(maid, closeEnoughDist)) {
                    return true;
                }
                BehaviorUtils.setWalkAndLookTargetMemories(maid, owner, walkSpeed, 1);
            }
            return false;
        }
        return false;
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        LivingEntity owner = maid.getOwner();
        if (owner instanceof Player player && owner.isAlive()) {
            boolean dying = player.getHealth() / player.getMaxHealth() < 0.5f;
            var inv = maid.getAvailableInv(true);
            // 搜索时不搬动物品，按原有优先级取用一份。茶、酒和食物都交给原物品处理。
            var best = new ItemStack[]{ItemStack.EMPTY};
            Predicate<ItemStack> select = stack -> {
                if (gameTimeIn < nextDrink && MealItems.isDrink(stack) || !task.isFood(stack, player)) return false;
                switch (task.getPriority(stack, player)) {
                    case HIGH -> {
                        best[0] = stack;
                        return true;
                    }
                    case LOW -> {
                        if (best[0].isEmpty() || task.getPriority(best[0], player) == IFeedTask.Priority.LOWEST) best[0] = stack;
                    }
                    case LOWEST -> {
                        if (dying && best[0].isEmpty()) best[0] = stack;
                    }
                    default -> {}
                }
                return false;
            };
            if (WorkInventory.direct(inv, null, select).isEmpty()) {
                WorkInventory.peekStored(maid, task.getClass() == TaskFeedOwner.class ? MealItems::possibleMeal : null, select);
            }
            // 现成食物和药食优先。没有合适物品、主人确有可清除的负面状态时才检查罐中牛奶。
            var milk = best[0].isEmpty() && task.getClass() == TaskFeedOwner.class && !player.getActiveEffects().isEmpty()
                    ? maid.getBackpackManager().automation().workSupply() : null;
            if (best[0].isEmpty() && (milk == null || milk.bucket().getItem() != Items.MILK_BUCKET
                    || !task.isFood(milk.bucket().toStack(), player))) return;
            if (!MaidInteraction.visible(maid, owner)) {
                BehaviorUtils.setWalkAndLookTargetMemories(maid, owner, walkSpeed, 1);
                return;
            }
            maid.getLookControl().setLookAt(player);
            UnaryOperator<ItemStack> serve = food -> {
                if (!inReach(worldIn, maid, player) || !task.isFood(food, player)
                        || task.getClass() == TaskFeedOwner.class && !TaskFeedOwner.needsFoodOrTreatment(player)) return food;
                var priority = task.getPriority(food, player);
                if (priority == IFeedTask.Priority.NONE
                        || priority == IFeedTask.Priority.LOWEST && player.getHealth() * 2 >= player.getMaxHealth()) return food;
                if (MealItems.isDrink(food)) nextDrink = gameTimeIn + 600;
                var result = task.feed(food, player);
                MaidActivityRewards.onWork(maid);
                WorkHand.swing(maid, InteractionHand.MAIN_HAND);
                setNextCheckTickCount(maid.getRandom().nextIntBetweenInclusive(6, 11));
                if (player instanceof ServerPlayer serverPlayer) {
                    InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.MAID_FEED_PLAYER);
                }
                return result;
            };
            if (milk == null) prepare(maid, best[0], serve);
            else prepareBucket(maid, milk.bucket(), () -> inReach(worldIn, maid, player)
                    && task.isFood(milk.bucket().toStack(), player)
                    && WorkInventory.peekItem(maid, maid.getAvailableInv(true), Items.MILK_BUCKET).isEmpty(), serve);
        }
    }

    private boolean inReach(ServerLevel level, EntityMaid maid, Player player) {
        return maid.getOwner() == player && player.isAlive() && !player.isSpectator() && player.level() == level
                && player.closerThan(maid, closeEnoughDist) && maid.isWithinHome(player.blockPosition())
                && MaidInteraction.visible(maid, player);
    }
}
