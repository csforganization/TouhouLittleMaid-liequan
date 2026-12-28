package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MealItems;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;
import java.util.function.Predicate;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

final class HearthKitchen implements Kitchen {
    static final Predicate<ItemStack> COAL = s -> s.is(Items.COAL) || s.is(Items.CHARCOAL);

    static boolean needsFuel(BlockEntity station) {
        return station instanceof AbstractFurnaceBlockEntity furnace && !furnace.getBlockState().getValue(BlockStateProperties.LIT)
                && furnace.getItem(1).isEmpty() && furnace.getItem(2).isEmpty();
    }

    static boolean hasFuel(ServerLevel level, BlockEntity station, List<ItemStack> inventory) {
        return !needsFuel(station) || inventory.stream().anyMatch(COAL.and(level.fuelValues()::isFuel));
    }

    static Dish describe(Identifier id, Recipe<?> recipe) {
        if (!(recipe instanceof AbstractCookingRecipe cooking)) return null;
        var kind = switch (cooking) {
            case CampfireCookingRecipe ignored -> Kind.CAMPFIRE;
            case SmokingRecipe ignored -> Kind.SMOKER;
            case SmeltingRecipe ignored -> Kind.FURNACE;
            default -> null;
        };
        if (kind == null) return null;
        var sample = cooking.input().items().findFirst();
        if (sample.isEmpty()) return null;
        var result = cooking.assemble(new SingleRecipeInput(sample.get().value().getDefaultInstance()));
        if (result.isEmpty() || !MealItems.cookingOutput(result)) return null;
        return new Dish(id, kind, List.of(cooking.input()), result, null, null, null, false);
    }

    @Override
    public State condition(ServerLevel level, BlockEntity block, Dish dish) {
        if (block instanceof AbstractFurnaceBlockEntity furnace) {
            return furnace.getItem(1).isEmpty() || level.fuelValues().isFuel(furnace.getItem(1))
                    || !furnace.getItem(2).isEmpty() ? State.IDLE : State.OCCUPIED;
        }
        return block.getBlockState().getValue(BlockStateProperties.LIT) ? State.IDLE : State.NO_HEAT;
    }

    @Override
    public boolean idle(ServerLevel level, BlockEntity block, Dish dish) {
        if (block instanceof AbstractFurnaceBlockEntity furnace) return furnace.getItem(0).isEmpty() && furnace.getItem(2).isEmpty();
        return block instanceof CampfireBlockEntity fire && fire.getItems().stream().allMatch(ItemStack::isEmpty);
    }

    @Override
    public boolean waiting(BlockEntity block, Dish dish, int added) {
        if (added == 0) return false;
        if (block instanceof AbstractFurnaceBlockEntity furnace) {
            return furnace.getBlockState().getValue(BlockStateProperties.LIT) && furnace.getItem(2).isEmpty()
                    && dish.ingredients().getFirst().test(furnace.getItem(0));
        }
        return block instanceof CampfireBlockEntity fire && fire.getItems().stream().anyMatch(dish.ingredients().getFirst());
    }

    @Override
    public ItemStack nextInHand(BlockEntity block, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        if (needsFuel(block)) return CookingItems.preview(maid, COAL);
        return Kitchen.super.nextInHand(block, maid, dish, plan, added);
    }

    @Override
    public Action step(ServerLevel level, BlockEntity block, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        var expected = plan.getFirst();
        if (block instanceof AbstractFurnaceBlockEntity furnace) {
            var out = furnace.getItem(2);
            if (!out.isEmpty()) {
                if (added == 0 || !out.is(dish.result().getItem()) || out.getCount() > dish.result().getCount()) return ABORT;
                if (!WorkInventory.store(maid, maid.getAvailableInv(false), out, true, null).isEmpty()) return FULL;
                var cooked = furnace.removeItem(2, out.getCount());
                try (var hand = WorkHand.hold(maid, cooked)) {
                    WorkInventory.give(maid, cooked);
                    furnace.setChanged();
                    hand.swing();
                }
                return DONE;
            }
            if (added == 0 && !furnace.getItem(0).isEmpty() || added == 1 && !CookingItems.same(expected, furnace.getItem(0))) return ABORT;
            var recipes = level.getServer().getRecipeManager();
            var input = new SingleRecipeInput(expected);
            var recipe = dish.kind() == Kind.SMOKER ? recipes.getRecipeFor(RecipeType.SMOKING, input, level)
                    : recipes.getRecipeFor(RecipeType.SMELTING, input, level);
            if (recipe.isEmpty() || !recipe.get().id().identifier().equals(dish.id())) return ABORT;
            if (needsFuel(furnace)) {
                var fuel = CookingItems.take(maid, COAL.and(level.fuelValues()::isFuel), 1);
                if (fuel.isEmpty()) return NO_FUEL;
                try (var hand = WorkHand.hold(maid, fuel)) {
                    furnace.setItem(1, fuel);
                    furnace.setChanged();
                    hand.swing();
                }
                return PROGRESS;
            }
            if (added != 0) return WAIT;
            var food = CookingItems.take(maid, s -> CookingItems.same(expected, s), 1);
            if (food.isEmpty()) return WAIT;
            try (var hand = WorkHand.hold(maid, food)) {
                furnace.setItem(0, food);
                furnace.setChanged();
                hand.swing();
            }
            return ADDED;
        }
        if (!(block instanceof CampfireBlockEntity fire)) return ABORT;
        if (added > 0) return CookingWork.collect(level, maid, block, dish);
        if (!idle(level, block, dish)) return ABORT;
        var recipe = level.getServer().getRecipeManager().getRecipeFor(RecipeType.CAMPFIRE_COOKING, new SingleRecipeInput(expected), level);
        if (recipe.isEmpty() || !recipe.get().id().identifier().equals(dish.id())) return ABORT;
        var food = CookingItems.take(maid, s -> CookingItems.same(expected, s), 1);
        if (food.isEmpty()) return WAIT;
        try (var hand = WorkHand.hold(maid, food)) {
            boolean placed = fire.placeFood(level, maid, food);
            if (!food.isEmpty()) WorkInventory.give(maid, food);
            if (!placed) return ABORT;
            hand.swing();
        }
        return ADDED;
    }
}
