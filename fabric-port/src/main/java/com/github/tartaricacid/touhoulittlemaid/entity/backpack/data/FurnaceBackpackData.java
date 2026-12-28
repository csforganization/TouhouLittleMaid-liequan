package com.github.tartaricacid.touhoulittlemaid.entity.backpack.data;

import cn.sh1rocu.touhoulittlemaid.util.transfer.SafeItemStacks;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/** 每只女仆独立的熔炉。菜单只观察这三个槽和四个进度值，不驱动烧制。 */
public final class FurnaceBackpackData extends SimpleContainer {
    public static final int LIT = 0, DURATION = 1, PROGRESS = 2, TOTAL = 3;
    private static final int INPUT = 0, FUEL = 1, OUTPUT = 2;
    private final RecipeManager.CachedCheck<SingleRecipeInput, SmeltingRecipe> recipes = RecipeManager.createCheck(RecipeType.SMELTING);
    private final SimpleContainerData data = new SimpleContainerData(4);
    private RecipeHolder<SmeltingRecipe> previewRecipe;
    private ItemStack preview = ItemStack.EMPTY;

    public FurnaceBackpackData() {
        super(3);
    }

    public SimpleContainerData getDataAccess() {
        return data;
    }

    public void read(ValueInput input) {
        clearPreview();
        SafeItemStacks.loadContainer(input, getItems());
        data.set(LIT, input.getIntOr("lit_time", 0));
        data.set(DURATION, input.getIntOr("lit_duration", 0));
        data.set(PROGRESS, input.getIntOr("cooking_progress", 0));
        data.set(TOTAL, input.getIntOr("cooking_total_time", 200));
    }

    public void save(ValueOutput output) {
        SafeItemStacks.saveContainer(output, getItems());
        output.putInt("lit_time", data.get(LIT));
        output.putInt("lit_duration", data.get(DURATION));
        output.putInt("cooking_progress", data.get(PROGRESS));
        output.putInt("cooking_total_time", data.get(TOTAL));
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        if (slot == INPUT && !ItemStack.isSameItemSameComponents(getItem(INPUT), stack)) {
            clearPreview();
            data.set(PROGRESS, 0);
        }
        super.setItem(slot, stack);
    }

    @Override
    public ItemStack removeItem(int slot, int count) {
        ItemStack removed = super.removeItem(slot, count);
        if (slot == INPUT && getItem(INPUT).isEmpty()) {
            clearPreview();
            data.set(PROGRESS, 0);
        }
        return removed;
    }

    private void clearPreview() {
        previewRecipe = null;
        preview = ItemStack.EMPTY;
    }

    public void serverTick(ServerLevel level, EntityMaid maid) {
        if (data.get(LIT) > 0) {
            data.set(LIT, data.get(LIT) - 1);
        }
        ItemStack input = getItem(INPUT);
        ItemStack fuel = getItem(FUEL);
        if (input.isEmpty()) {
            if (previewRecipe != null) clearPreview();
            data.set(PROGRESS, 0);
            return;
        }
        if (data.get(LIT) == 0 && fuel.isEmpty()) {
            data.set(PROGRESS, Math.max(0, data.get(PROGRESS) - 2));
            return;
        }
        var single = new SingleRecipeInput(input);
        // 只在普通配方烧制途中复用预览。每刻复核当前表中的同一条目、输入与输出槽；
        // 生火、出炉、重载以及联动条件均走真实配方匹配和组装。
        var recipe = previewRecipe;
        ItemStack result;
        if (recipe != null && data.get(LIT) > 0 && data.get(PROGRESS) + 1 < recipe.value().cookingTime()
                && level.recipeAccess().recipes.byKey(recipe.id()) == recipe && recipe.value().matches(single, level)) {
            result = preview;
        } else {
            recipe = recipes.getRecipeFor(single, level).orElse(null);
            result = recipe == null ? ItemStack.EMPTY : recipe.value().assemble(single);
            if (recipe != null && recipe.value().getClass() == SmeltingRecipe.class
                    && recipe.value().input().getClass() == Ingredient.class
                    && data.get(PROGRESS) + 1 < recipe.value().cookingTime()) {
                previewRecipe = recipe;
                preview = result;
            } else {
                clearPreview();
            }
        }
        ItemStack output = getItem(OUTPUT);
        if (recipe == null || result.isEmpty() || !result.isItemEnabled(level.enabledFeatures())
                || (!output.isEmpty() && !ItemStack.isSameItemSameComponents(output, result))
                || output.getCount() + result.getCount() > Math.min(getMaxStackSize(), result.getMaxStackSize())) {
            data.set(PROGRESS, 0);
            return;
        }
        if (data.get(LIT) == 0) {
            int duration = level.fuelValues().burnDuration(fuel);
            if (duration <= 0) {
                // 空桶等不可燃物占着燃料槽时直接中断；只有空槽会逐 tick 退火。
                data.set(PROGRESS, 0);
                return;
            }
            data.set(DURATION, duration);
            data.set(LIT, duration);
            var remainder = fuel.getItem().getCraftingRemainder();
            fuel.shrink(1);
            if (fuel.isEmpty()) {
                setItem(FUEL, remainder == null ? ItemStack.EMPTY : remainder.create());
            }
        }
        data.set(TOTAL, recipe.value().cookingTime());
        data.set(PROGRESS, data.get(PROGRESS) + 1);
        if (data.get(PROGRESS) < data.get(TOTAL)) {
            return;
        }
        data.set(PROGRESS, 0);
        if (output.isEmpty()) {
            setItem(OUTPUT, result);
        } else {
            output.grow(result.getCount());
        }
        if (input.is(Items.WET_SPONGE) && getItem(FUEL).is(Items.BUCKET)) {
            setItem(FUEL, new ItemStack(Items.WATER_BUCKET));
        }
        input.shrink(1);
        float xp = recipe.value().experience();
        int earned = (int) xp + (maid.getRandom().nextFloat() < xp - (int) xp ? 1 : 0);
        if (earned > 0) {
            maid.setExperience(maid.getExperience() + earned);
        }
        setChanged();
    }
}
