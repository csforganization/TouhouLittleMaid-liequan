package com.github.tartaricacid.touhoulittlemaid.entity.backpack.data;

import cn.sh1rocu.touhoulittlemaid.util.transfer.SafeItemStacks;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeMap;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/** 九宫格中的样品不参与库存。只记住配方键及实物，不跨重载持有配方对象。 */
final class CraftingTemplate {
    record Demand(ItemStack sample, int amount) {}
    final String id;
    final List<Demand> demands;
    private final NonNullList<ItemStack> samples;
    private final @Nullable ResourceKey<Recipe<?>> key;
    private final int slots;
    // null 仅用于没有产物记录的旧模板。新档产物损坏会解码为空栈，必须重新记忆。
    private @Nullable ItemStack expected;
    private @Nullable WeakReference<RecipeMap> paused;
    private @Nullable Blocked blocked;
    private long retry;

    private record Blocked(long revision, int size, boolean astrolabe, int reserve) {}

    private CraftingTemplate(String id, NonNullList<ItemStack> samples, int slots, @Nullable ItemStack expected) {
        this.id = id;
        var name = Identifier.tryParse(id);
        this.key = name == null ? null : ResourceKey.create(Registries.RECIPE, name);
        this.samples = samples;
        this.slots = slots;
        this.expected = expected;
        // 相同组件的格子合并取料。配方仍然按原九宫格的顺序和空格逐格验证。
        var groups = new ArrayList<Demand>();
        for (var sample : samples) {
            if (sample.isEmpty()) continue;
            boolean seen = false;
            for (var group : groups) {
                if (ItemStack.isSameItemSameComponents(group.sample, sample)) {
                    seen = true;
                    break;
                }
            }
            if (!seen) groups.add(new Demand(sample.copyWithCount(1), countSamples(sample)));
        }
        demands = List.copyOf(groups);
    }

    static @Nullable CraftingTemplate remember(ServerLevel level, List<ItemStack> grid) {
        if (grid.size() != 9) return null;
        var samples = NonNullList.withSize(9, ItemStack.EMPTY);
        for (int i = 0; i < 9; i++) samples.set(i, grid.get(i).copyWithCount(1));
        var input = input(samples);
        var recipe = level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).orElse(null);
        if (recipe == null || input.isEmpty()) return null;
        var output = recipe.value().assemble(input);
        if (output.isEmpty() || !output.isItemEnabled(level.enabledFeatures())) return null;
        return new CraftingTemplate(recipe.id().identifier().toString(), samples, mask(samples), output.copy());
    }

    static @Nullable CraftingTemplate read(ValueInput input) {
        String id = input.getStringOr("recipe", "");
        if (id.isEmpty()) return null;
        var samples = NonNullList.withSize(9, ItemStack.EMPTY);
        SafeItemStacks.loadContainer(input, samples);
        var slots = input.getInt("recipe_slots");
        var result = input.read("recipe_result", SafeItemStacks.OPTIONAL);
        boolean legacy = slots.isEmpty() && result.isEmpty();
        return new CraftingTemplate(id, samples, legacy ? mask(samples) : slots.orElse(0),
                legacy ? null : result.orElse(ItemStack.EMPTY));
    }

    void save(ValueOutput output) {
        SafeItemStacks.saveContainer(output, samples);
        if (expected != null) {
            output.putInt("recipe_slots", slots);
            output.store("recipe_result", SafeItemStacks.OPTIONAL, expected);
        }
    }

    private static int mask(List<ItemStack> grid) {
        int mask = 0;
        for (int i = 0; i < grid.size(); i++) {
            if (!grid.get(i).isEmpty()) mask |= 1 << i;
        }
        return mask;
    }

    private int countSamples(ItemStack stack) {
        int count = 0;
        for (var sample : samples) {
            if (!sample.isEmpty() && ItemStack.isSameItemSameComponents(sample, stack)) count++;
        }
        return count;
    }

    int count(ItemStack stack) {
        for (var demand : demands) {
            if (ItemStack.isSameItemSameComponents(demand.sample, stack)) return demand.amount;
        }
        return 0;
    }

    CraftingInput input() {
        return input(samples);
    }

    private static CraftingInput input(List<ItemStack> samples) {
        var grid = new ArrayList<ItemStack>(9);
        for (var sample : samples) grid.add(sample.copyWithCount(1));
        return CraftingInput.of(3, 3, grid);
    }

    @Nullable CraftingRecipe recipe(ServerLevel level) {
        if (key == null || slots == 0 || slots != mask(samples) || expected != null && expected.isEmpty()) return null;
        var holder = level.getServer().getRecipeManager().byKey(key).orElse(null);
        return holder != null && holder.value() instanceof CraftingRecipe recipe ? recipe : null;
    }

    boolean valid(ServerLevel level) {
        var recipe = recipe(level);
        if (recipe == null) return false;
        var input = input();
        return recipe.matches(input, level) && accepts(level, recipe.assemble(input));
    }

    boolean accepts(ServerLevel level, ItemStack result) {
        return !result.isEmpty() && result.isItemEnabled(level.enabledFeatures())
                && (expected == null || ItemStack.matches(expected, result));
    }

    void completed(ItemStack result) {
        if (expected == null) expected = result.copy();
        paused = null;
        blocked = null;
    }

    void pause(ServerLevel level) {
        paused = new WeakReference<>(level.getServer().getRecipeManager().recipes);
        blocked = null;
        retry = level.getGameTime() + 200;
    }

    void full(ServerLevel level, EntityMaid maid, int reserve) {
        paused = new WeakReference<>(level.getServer().getRecipeManager().recipes);
        blocked = new Blocked(maid.getItemManager().backpackRevision(), maid.getAvailableBackpackInv().size(),
                WorkInventory.active(maid), reserve);
        retry = level.getGameTime() + 100;
    }

    boolean waiting(ServerLevel level, EntityMaid maid, int reserve) {
        // 表被替换后下一轮即可重试。自定义配方也可能只依赖游戏时间等外部条件。
        if (paused == null || level.getGameTime() >= retry || paused.get() != level.getServer().getRecipeManager().recipes) return false;
        return blocked == null || blocked.revision == maid.getItemManager().backpackRevision()
                && blocked.size == maid.getAvailableBackpackInv().size() && blocked.reserve == reserve
                && blocked.astrolabe == WorkInventory.active(maid);
    }
}
