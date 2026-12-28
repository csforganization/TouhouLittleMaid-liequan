package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** 仅在一次同步选菜或配方预览中使用，配方间复用，绝不跨游戏刻保存物品引用。 */
final class KitchenStock {
    private final List<ItemStack> inventory;
    private final Reference2IntOpenHashMap<Item> first;
    private final int[] next;
    private final Map<Predicate<ItemStack>, BitSet> custom = new IdentityHashMap<>();

    KitchenStock(List<ItemStack> inventory) {
        this.inventory = inventory;
        this.first = new Reference2IntOpenHashMap<>(inventory.size());
        first.defaultReturnValue(-1);
        this.next = new int[inventory.size()];
        for (int i = inventory.size() - 1; i >= 0; i--) {
            var stack = inventory.get(i);
            if (!stack.isEmpty()) next[i] = first.put(stack.getItem(), i);
        }
    }

    boolean has(Predicate<ItemStack> filter) {
        if (filter == null) return true;
        if (first.isEmpty()) return false;
        if (filter.getClass() != Ingredient.class) return !customMatches(filter).isEmpty();
        var values = ((Ingredient) filter).values;
        if (values.size() > inventory.size()) {
            for (int i = 0; i < inventory.size(); i++) {
                var stack = inventory.get(i);
                if (!stack.isEmpty() && filter.test(stack)) return true;
            }
        } else {
            for (int i = 0; i < values.size(); i++) {
                if (first.containsKey(values.get(i).value())) return true;
            }
        }
        return false;
    }

    void include(Predicate<ItemStack> filter, BitSet matches) {
        if (filter == null || first.isEmpty()) return;
        if (filter.getClass() != Ingredient.class) {
            matches.or(customMatches(filter));
            return;
        }
        var values = ((Ingredient) filter).values;
        for (int i = 0; i < values.size(); i++) {
            for (int slot = first.getInt(values.get(i).value()); slot >= 0; slot = next[slot]) matches.set(slot);
        }
    }

    // Fabric 的自定义原料可能依赖组件，items() 仅供展示，不能当成所有可用物品的枚举。
    private BitSet customMatches(Predicate<ItemStack> filter) {
        var indices = custom.get(filter);
        if (indices == null) {
            indices = new BitSet();
            for (int i = 0; i < inventory.size(); i++) {
                var stack = inventory.get(i);
                if (!stack.isEmpty() && filter.test(stack)) indices.set(i);
            }
            custom.put(filter, indices);
        }
        return indices;
    }
}
