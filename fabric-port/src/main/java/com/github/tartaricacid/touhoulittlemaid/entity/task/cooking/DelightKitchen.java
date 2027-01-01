package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.entity.BlockEntity;
import vectorwing.farmersdelight.common.block.entity.AbstractStoveBlockEntity;
import vectorwing.farmersdelight.common.block.entity.CookingPotBlockEntity;
import vectorwing.farmersdelight.common.block.entity.CuttingBoardBlockEntity;
import vectorwing.farmersdelight.common.crafting.CookingPotRecipe;
import vectorwing.farmersdelight.common.crafting.CuttingBoardRecipe;

import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

final class DelightKitchen implements Kitchen {
    static Dish describe(Identifier id, Recipe<?> recipe) {
        if (recipe instanceof CookingPotRecipe r) {
            var container = r.container();
            return new Dish(id, Kind.COOKING_POT, r.input(), r.result().create(), null,
                    container == null ? null : net.minecraft.world.item.crafting.Ingredient.of(container.item().value()), null, false);
        }
        if (recipe instanceof CuttingBoardRecipe r && !r.getResults().isEmpty()) {
            return new Dish(id, Kind.CUTTING_BOARD, List.of(r.getInput()), r.getResults().getFirst().create(),
                    r.getTool(), null, null, false);
        }
        return null;
    }

    @Override
    public State condition(ServerLevel level, BlockEntity entity, Dish dish) {
        if (entity instanceof AbstractStoveBlockEntity stove) {
            if (stove.shouldDropItems()) return State.OCCUPIED;
            if (!entity.getBlockState().getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT)) return State.NO_HEAT;
        }
        return entity instanceof CookingPotBlockEntity pot && !pot.isHeated() ? State.NO_HEAT : State.IDLE;
    }

    @Override
    public boolean waiting(BlockEntity entity, Dish dish, int added) {
        if (entity instanceof AbstractStoveBlockEntity stove) {
            return added > 0 && stove.streamItems().anyMatch(dish.ingredients().getFirst());
        }
        if (!(entity instanceof CookingPotBlockEntity pot) || added != dish.ingredients().size()
                || !pot.getMeal().isEmpty() || !pot.getInventory().getStackInSlot(8).isEmpty()) return false;
        for (int i = 0; i < added; i++) {
            if (!dish.ingredients().get(i).test(pot.getInventory().getStackInSlot(i))) return false;
        }
        return true;
    }

    @Override
    public boolean idle(ServerLevel level, BlockEntity entity, Dish dish) {
        if (entity instanceof AbstractStoveBlockEntity stove) return stove.isEmpty() && condition(level, stove, dish) == State.IDLE;
        if (entity instanceof CuttingBoardBlockEntity board) return board.isEmpty();
        if (!(entity instanceof CookingPotBlockEntity pot) || !pot.isHeated()) return false;
        var inv = pot.getInventory();
        for (int i = 0; i < inv.getSlotCount(); i++) {
            if (!inv.getStackInSlot(i).isEmpty()) return false;
        }
        return true;
    }

    @Override
    public ItemStack nextInHand(BlockEntity block, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        if (added == plan.size() && block instanceof CookingPotBlockEntity pot) {
            if (pot.getMeal().isEmpty() || !pot.getInventory().getStackInSlot(8).isEmpty()) return ItemStack.EMPTY;
            return CookingItems.servingItem(maid, pot.getMeal().copyWithCount(1), pot::isContainerValid, 1);
        }
        return Kitchen.super.nextInHand(block, maid, dish, plan, added);
    }

    @Override
    public Action step(ServerLevel level, BlockEntity entity, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        if (entity instanceof AbstractStoveBlockEntity stove) {
            if (added > 0) return CookingWork.collect(level, maid, stove, dish);
            if (!idle(level, stove, dish)) return ABORT;
            var recipe = stove.getCookingRecipe(plan.getFirst());
            if (recipe.isEmpty()) return ABORT;
            var id = recipe.get().id().identifier();
            if (!dish.id().getPath().equals("stove/" + id.getNamespace() + "/" + id.getPath())) return ABORT;
            var item = CookingItems.take(maid, s -> CookingItems.same(plan.getFirst(), s), 1);
            if (item.isEmpty()) return WAIT;
            try (var hand = WorkHand.hold(maid, item)) {
                boolean placed = stove.placeFood(maid, item, recipe.get());
                if (!item.isEmpty()) WorkInventory.give(maid, item);
                if (!placed) return ABORT;
                hand.swing();
            }
            return ADDED;
        }
        if (entity instanceof CuttingBoardBlockEntity board) {
            if (added == 0) {
                if (!board.isEmpty()) return ABORT;
                if (!Kitchen.use(maid, board.getBlockPos(), s -> CookingItems.same(plan.getFirst(), s), 1)) return WAIT;
                return board.isEmpty() ? ABORT : ADDED;
            }
            if (board.isEmpty()) return CLEARED;
            if (!CookingItems.same(plan.getFirst(), board.getStoredItem())) return ABORT;
            if (!Kitchen.use(maid, board.getBlockPos(), dish.tool(), 1)) return NO_TOOL;
            return board.isEmpty() ? DONE : WAIT;
        }
        if (!(entity instanceof CookingPotBlockEntity pot) || plan.size() > 6) return ABORT;
        if (!pot.isHeated()) return WAIT;
        var inventory = pot.getInventory();
        var bag = maid.getAvailableInv(false);
        if (added < plan.size()) {
            for (int i = 0; i < inventory.getSlotCount(); i++) {
                var actual = inventory.getStackInSlot(i);
                if (i < added ? actual.getCount() != 1 || !CookingItems.same(plan.get(i), actual) : !actual.isEmpty()) return ABORT;
            }
            var sample = plan.get(added);
            if (!inventory.insertItem(added, sample.copy(), true).isEmpty()) return WAIT;
            var input = WorkInventory.exact(maid, bag, sample, 1, null);
            if (input.isEmpty()) return WAIT;
            try (var hand = WorkHand.hold(maid, input)) {
                var remainder = inventory.insertItem(added, input, false);
                if (!remainder.isEmpty()) {
                    WorkInventory.give(maid, remainder);
                    return WAIT;
                }
                pot.setChanged();
                hand.swing();
            }
            return ADDED;
        }
        if (!inventory.getStackInSlot(8).isEmpty()) {
            var output = inventory.getStackInSlot(8);
            if (!output.is(dish.result().getItem())) return ABORT;
            if (!WorkInventory.store(maid, bag, output, true, null).isEmpty()) return FULL;
            var cooked = inventory.extractItem(8, output.getCount(), false);
            if (cooked.isEmpty()) return WAIT;
            try (var hand = WorkHand.hold(maid, cooked)) {
                WorkInventory.give(maid, cooked);
                pot.setChanged();
                hand.swing();
            }
            return pot.getMeal().isEmpty() ? DONE : PROGRESS;
        }
        if (pot.getMeal().isEmpty()) return waiting(pot, dish, added) ? WAIT : ABORT;
        if (!pot.getMeal().is(dish.result().getItem())) return ABORT;
        var space = CookingItems.checkSpace(maid, pot.getMeal().copyWithCount(1), pot::isContainerValid, 1);
        if (space != DONE) return space;
        var vessel = CookingItems.take(maid, pot::isContainerValid, 1);
        if (vessel.isEmpty()) return NO_VESSEL;
        try (var hand = WorkHand.hold(maid, vessel)) {
            var meal = pot.useHeldItemOnMeal(vessel);
            if (!vessel.isEmpty()) WorkInventory.give(maid, vessel);
            if (meal.isEmpty()) return WAIT;
            WorkInventory.give(maid, meal);
            pot.setChanged();
            hand.swing();
        }
        return pot.getMeal().isEmpty() ? DONE : SERVED;
    }
}
