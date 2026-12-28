package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MealItems;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

/** 只在实际工作台旁操作。先按配方还原格子，用服务器真实合成结果和剩余物一次性结算。 */
final class TableKitchen implements Kitchen {
    static Dish describe(Identifier id, CraftingRecipe recipe, boolean kaleidoscope) {
        if (!(recipe instanceof ShapedRecipe || recipe instanceof ShapelessRecipe)) {
            var serializer = BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer());
            return kaleidoscope && serializer != null && serializer.toString().equals("kaleidoscope_cookery:rice_bowl")
                    ? KaleidoscopeKitchen.describe(id, recipe) : null;
        }
        // 26.2 原版的两种配方完全不读取输入。先排除非食物，避免为整本工作台配方创建九宫格。
        // 联动子类可能读真实原料的组件，仍用样品组装。
        var output = fixedOutput(recipe) ? recipe.assemble(CraftingInput.EMPTY) : sampleOutput(recipe);
        if (output.isEmpty()) return null;
        var item = BuiltInRegistries.ITEM.getKey(output.getItem());
        if (item == null || !MealItems.cookingOutput(output)
                && !(item.getPath().endsWith("_tea_bag") && supportedTeaBag(item.getNamespace()))) return null;
        var placement = recipe.placementInfo();
        if (placement.isImpossibleToPlace() || placement.ingredients().isEmpty() || placement.ingredients().size() > 9) return null;
        return new Dish(id, Kind.TABLE, placement.ingredients(), output, null, null, null, false);
    }

    private static boolean fixedOutput(CraftingRecipe recipe) {
        return recipe.getClass() == ShapedRecipe.class || recipe.getClass() == ShapelessRecipe.class;
    }

    private static ItemStack sampleOutput(CraftingRecipe recipe) {
        var placement = recipe.placementInfo();
        if (placement.isImpossibleToPlace() || placement.ingredients().isEmpty() || placement.ingredients().size() > 9) return ItemStack.EMPTY;
        var sample = new ArrayList<ItemStack>(placement.ingredients().size());
        for (var ingredient : placement.ingredients()) {
            var item = ingredient.items().findFirst();
            if (item.isEmpty()) return ItemStack.EMPTY;
            sample.add(item.get().value().getDefaultInstance());
        }
        return recipe.assemble(grid(recipe, sample));
    }

    private static boolean supportedTeaBag(String namespace) {
        return switch (namespace) {
            case "minecraft", "farmersdelight", "ubesdelight", "moredelight", "newyearsdelight",
                    "orients_hotpot_chronicles", "kaleidoscope_cookery", "kaleidoscope_tavern",
                    "kaleidoscope_chinesefood", "kaleidoscope_orchard", "kaleidoscope_grilling",
                    "kaleidoscope_world_liquor", "kaleidoscope_end", "kaleidoscope_flora", "kaleidoscope_christmas" -> true;
            default -> false;
        };
    }

    private static CraftingInput grid(CraftingRecipe recipe, List<ItemStack> units) {
        if (recipe instanceof ShapedRecipe shaped) {
            var slots = new ArrayList<ItemStack>();
            for (int index : shaped.placementInfo().slotsToIngredientIndex()) {
                slots.add(index < 0 ? ItemStack.EMPTY : units.get(index));
            }
            return CraftingInput.of(shaped.getWidth(), shaped.getHeight(), slots);
        }
        var slots = new ArrayList<>(units);
        while (slots.size() < 9) slots.add(ItemStack.EMPTY);
        return CraftingInput.of(3, 3, slots);
    }

    @Override
    public boolean idle(ServerLevel level, BlockEntity entity, Dish dish) {
        return true;
    }

    @Override
    public Action step(ServerLevel level, BlockEntity entity, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        var recipes = level.getServer().getRecipeManager();
        var key = ResourceKey.create(Registries.RECIPE, dish.id());
        var holder = recipes.byKey(key).orElse(null);
        if (holder == null || !(holder.value() instanceof CraftingRecipe recipe) || added != 0) return ABORT;
        var inventory = maid.getAvailableInv(false);
        try (Transaction tx = Transaction.openOuter()) {
            var units = new ArrayList<ItemStack>();
            for (var stack : plan) {
                var unit = WorkInventory.exact(maid, inventory, stack, 1, tx);
                if (unit.isEmpty()) return WAIT;
                units.add(unit);
            }
            var input = grid(recipe, units);
            // 新模组可能添加相同原料的另一道菜。复核选中的配方，不让全表首个匹配覆盖选择。
            if (!recipe.matches(input, level)) return ABORT;
            var result = recipe.assemble(input);
            if (!result.is(dish.result().getItem()) || result.getCount() != dish.result().getCount()
                    || fixedOutput(recipe) && !ItemStack.isSameItemSameComponents(result, dish.result())
                    || !result.isItemEnabled(level.enabledFeatures())) return ABORT;
            try (var hand = WorkHand.hold(maid, result)) {
                if (!WorkInventory.store(maid, inventory, result, false, tx).isEmpty()) return FULL;
                for (var rest : recipe.getRemainingItems(input)) {
                    if (!rest.isEmpty() && !WorkInventory.store(maid, inventory, rest, false, tx).isEmpty()) return FULL;
                }
                tx.commit();
                hand.swing();
            }
        }
        return DONE;
    }
}
