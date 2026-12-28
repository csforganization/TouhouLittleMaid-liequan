package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.AddonKitchen.read;
import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

/** 酿酒桶的四个原料格、杯格和成品格。按玩家菜单的放入规则操作，计时、消耗和退桶由原模组处理。 */
final class BeerKitchen implements Kitchen {
    private static final int CUPS = 4;
    private static final int OUTPUT = 5;

    static Dish describe(Identifier id, Recipe<?> recipe) {
        var inputs = AddonKitchen.ingredients(recipe);
        var result = (ItemStack) read(recipe, "getResultItemNoRegistryAccess");
        var cups = (ItemStack) read(recipe, "getBeerCup");
        if (inputs.size() != CUPS || cups.isEmpty() || result.isEmpty() || result.getCount() > cups.getMaxStackSize()
                || result.getCount() != (int) read(recipe, "getRequiredCupCount")) return null;
        return new Dish(id, Kind.BEER_BARREL, inputs, result.copy(), null, Ingredient.of(cups.getItem()), null, false);
    }

    private static Container inventory(BlockEntity block) {
        if (read(block, "getBrewingInventory") instanceof Container inv && inv.getContainerSize() == OUTPUT + 1) return inv;
        throw new LinkageError("Unknown brewing inventory layout");
    }

    @Override
    public boolean idle(ServerLevel level, BlockEntity block, Dish dish) {
        return inventory(block).isEmpty() && (boolean) read(block, "canModifyInputs") && !(boolean) read(block, "isOutputReady");
    }

    /** 玩家或管道改过投料后放弃当前批次，不再消耗下一轮的空杯，也不领走他人开酿的酒。 */
    boolean intact(BlockEntity block, Dish dish, List<ItemStack> plan, boolean loaded) {
        if (!loaded) return (boolean) read(block, "canModifyInputs") && !(boolean) read(block, "isOutputReady");
        var inv = inventory(block);
        if ((boolean) read(block, "isOutputReady")) return ItemStack.matches(inv.getItem(OUTPUT), dish.result());
        var mugs = inv.getItem(CUPS);
        if (mugs.getCount() != dish.vessels() || !dish.carrier().test(mugs)) return false;
        for (int i = 0; i < CUPS; i++) if (!ItemStack.matches(inv.getItem(i), plan.get(i))) return false;
        return true;
    }

    @Override
    public boolean waiting(BlockEntity block, Dish dish, int added) {
        return added == CUPS && !(boolean) read(block, "canModifyInputs");
    }

    @Override
    public Action step(ServerLevel level, BlockEntity block, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        var inv = inventory(block);
        if ((boolean) read(block, "isOutputReady")) {
            if (added != CUPS || !CookingItems.same(dish.result(), inv.getItem(OUTPUT))) return ABORT;
            return collect(maid, inv, plan);
        }
        if (!(boolean) read(block, "canModifyInputs")) return WAIT;
        if (!inv.getItem(OUTPUT).isEmpty() || !inv.getItem(CUPS).isEmpty()) return ABORT;
        for (int i = 0; i < CUPS; i++) {
            var actual = inv.getItem(i);
            if (i < added ? !ItemStack.matches(actual, plan.get(i)) : !actual.isEmpty()) return ABORT;
        }
        boolean mugs = added == CUPS;
        int count = mugs ? dish.vessels() : 1;
        var bag = maid.getAvailableInv(false);
        try (var tx = Transaction.openOuter()) {
            var stack = mugs ? WorkInventory.extract(maid, bag, dish.carrier(), count, tx)
                    : WorkInventory.exact(maid, bag, plan.get(added), 1, tx);
            if (stack.isEmpty()) return mugs ? NO_VESSEL : WAIT;
            if (!inv.canPlaceItem(added, stack) || stack.getCount() > inv.getMaxStackSize(stack)) return ABORT;
            try (var hand = WorkHand.hold(maid, stack)) {
                inv.setItem(added, stack);
                tx.commit();
                hand.swing();
            }
        }
        return mugs ? LOADED : ADDED;
    }

    private static Action collect(EntityMaid maid, Container inv, List<ItemStack> plan) {
        // 成品和本次投料产生的空桶一起试装。桶内后来放入的其他物品留在原位。
        var bag = maid.getAvailableInv(false);
        try (var tx = Transaction.openOuter()) {
            if (!WorkInventory.store(maid, bag, inv.getItem(OUTPUT), false, tx).isEmpty()) return FULL;
            int buckets = 0;
            for (int i = 0; i < CUPS; i++) {
                var input = plan.get(i);
                var item = inv.getItem(i);
                if ((!input.is(Items.WATER_BUCKET) && !input.is(Items.MILK_BUCKET)) || !ItemStack.matches(item, new ItemStack(Items.BUCKET))) continue;
                if (!WorkInventory.store(maid, bag, item, false, tx).isEmpty()) return FULL;
                buckets |= 1 << i;
            }
            var beer = inv.removeItem(OUTPUT, inv.getItem(OUTPUT).getCount());
            try (var hand = WorkHand.hold(maid, beer)) {
                for (int i = 0; i < CUPS; i++) if ((buckets & (1 << i)) != 0) inv.removeItem(i, 1);
                tx.commit();
                hand.swing();
            }
        }
        return DONE;
    }
}
