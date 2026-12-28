package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkGrip;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.phys.AABB;

import java.util.*;
import java.util.function.Predicate;

public final class CookingItems {
    private CookingItems() {}

    static List<ItemStack> inventory(EntityMaid maid) {
        var result = new ArrayList<ItemStack>();
        var inv = maid.getAvailableInv(false);
        for (int i = 0; i < inv.size(); i++) {
            var stack = ItemUtil.getStack(inv, i);
            if (!stack.isEmpty()) result.add(stack);
        }
        return result;
    }

    /** 仅合并配方规划副本，保留首次出现顺序与完整组件，实际取料仍按真实槽位扣减。 */
    static List<ItemStack> compact(List<ItemStack> inventory) {
        int size = inventory.size();
        if (size < 2) return inventory;
        var grouped = new Object2ObjectOpenHashMap<ItemVariant, ItemStack>(Math.min(size, 12));
        int used = 0;
        for (int i = 0; i < size; i++) {
            var stack = inventory.get(i);
            var first = grouped.putIfAbsent(ItemVariant.of(stack), stack);
            if (first != null) {
                first.grow(stack.getCount());
            } else {
                if (i != used) inventory.set(used, stack);
                used++;
            }
        }
        if (used < size) inventory.subList(used, size).clear();
        return inventory;
    }

    /** 带容量的二分匹配。某个槽同时匹配宽标签和窄标签时允许重新分配，不能重复使用同一件原料。 */
    public static List<ItemStack> match(List<ItemStack> inventory, List<Ingredient> ingredients) {
        if (ingredients.isEmpty() || ingredients.size() > 32) return List.of();
        // 大多数不匹配的配方在展开堆叠数量之前就可以排除。
        for (var ingredient : ingredients) {
            boolean found = false;
            for (var stack : inventory) {
                if (!stack.isEmpty() && ingredient.test(stack)) {
                    found = true;
                    break;
                }
            }
            if (!found) return List.of();
        }
        return allocate(inventory, ingredients, false);
    }

    /** 菜谱预览允许部分匹配，避免同一份食材同时在两个原料槽里显示为可用。 */
    static List<ItemStack> allocate(List<ItemStack> inventory, List<? extends Predicate<ItemStack>> ingredients, boolean partial) {
        int size = ingredients.size();
        if (size == 0) return List.of();
        if (inventory.isEmpty()) return partial ? Collections.nCopies(size, ItemStack.EMPTY) : List.of();
        if (size == 1) {
            var rule = ingredients.getFirst();
            for (var stack : inventory) {
                if (!stack.isEmpty() && rule.test(stack)) return List.of(stack.copyWithCount(1));
            }
            return partial ? List.of(ItemStack.EMPTY) : List.of();
        }
        // 不把所有大堆叠平铺成单件列表。只有实际匹配到的槽才需要记录每件的去向。
        int[][] owners = new int[inventory.size()][];
        int[] next = new int[inventory.size()];
        for (int i = 0; i < size; i++) {
            if (i != 0) Arrays.fill(next, 0);
            if (!assign(inventory, ingredients, owners, next, i) && !partial) return List.of();
        }
        var result = new ArrayList<>(Collections.nCopies(size, ItemStack.EMPTY));
        for (int slot = 0; slot < owners.length; slot++) {
            var used = owners[slot];
            if (used == null) continue;
            for (int owner : used) {
                if (owner == 0) break;
                result.set(owner - 1, inventory.get(slot).copyWithCount(1));
            }
        }
        return result;
    }

    private static boolean assign(List<ItemStack> inventory, List<? extends Predicate<ItemStack>> ingredients,
                                  int[][] owners, int[] next, int index) {
        var rule = ingredients.get(index);
        for (int slot = 0; slot < owners.length; slot++) {
            var stack = inventory.get(slot);
            int limit = Math.min(stack.getCount(), ingredients.size());
            if (next[slot] >= limit || !rule.test(stack)) continue;
            var used = owners[slot];
            if (used == null) owners[slot] = used = new int[limit];
            // 同一栈的每一件满足相同的条件。每次增广按原顺序访问，递归共享游标，防止重复占用。
            while (next[slot] < limit) {
                int unit = next[slot]++;
                int previous = used[unit];
                if (previous == 0 || assign(inventory, ingredients, owners, next, previous - 1)) {
                    used[unit] = index + 1;
                    return true;
                }
            }
        }
        return false;
    }

    static boolean consume(List<ItemStack> inventory, ItemStack unit) {
        int left = unit.getCount();
        for (var stack : inventory) {
            if (!stack.isEmpty() && same(unit, stack)) {
                int used = Math.min(left, stack.getCount());
                stack.shrink(used);
                left -= used;
                if (left == 0) return true;
            }
        }
        return false;
    }

    /** 在从盒袋创建物品栈之前按类型排除无关物品。真正使用时仍以包括组件的完整条件为准。 */
    record ItemFilter(Predicate<Item> possible, Predicate<ItemStack> matches) implements Predicate<ItemStack> {
        @Override
        public boolean test(ItemStack stack) {
            return matches.test(stack);
        }
    }

    static ItemStack preview(EntityMaid maid, Predicate<ItemStack> filter) {
        if (filter == null) return ItemStack.EMPTY;
        var held = maid.equippedMainHand();
        if (!held.isEmpty() && filter.test(held)) return held.copy();
        Predicate<Item> possible = null;
        if (filter instanceof ItemFilter typed) possible = typed.possible();
        else if (filter.getClass() == Ingredient.class) {
            // 附属自定义原料的展示物品未必穷尽可用物品，不用它们的 values 剪枝。
            var values = ((Ingredient) filter).values;
            possible = item -> values.contains(item.builtInRegistryHolder());
        }
        return WorkInventory.peek(maid, maid.getAvailableInv(false), possible, filter);
    }

    static ItemStack preview(EntityMaid maid, ItemStack unit) {
        var held = maid.equippedMainHand();
        if (!held.isEmpty() && same(unit, held)) return held.copy();
        return WorkInventory.peek(maid, maid.getAvailableInv(false), type -> type == unit.getItem(), s -> same(unit, s));
    }

    static ItemStack take(EntityMaid maid, Predicate<ItemStack> filter, int count) {
        return WorkInventory.extract(maid, maid.getAvailableInv(false), filter, count, null);
    }

    /** 模拟用空容器换回所有成品。既计入腾出的格子，也遵守每份成品的堆叠上限。 */
    /** 盛装前先确认端得走。满包时留在「背包已满」，不反复拿起又收回同一只碗。 */
    static ItemStack servingItem(EntityMaid maid, ItemStack meal, Predicate<ItemStack> carrier, int count) {
        if (meal.isEmpty() || carrier == null || checkSpace(maid, meal, carrier, count) != Kitchen.Action.DONE) {
            return ItemStack.EMPTY;
        }
        return preview(maid, carrier);
    }

    static Kitchen.Action checkSpace(EntityMaid maid, ItemStack meal, Predicate<ItemStack> carrier, int count) {
        try (Transaction tx = Transaction.openOuter()) {
            if (!WorkGrip.previewPutAway(maid, tx)) return Kitchen.Action.FULL;
            var inv = maid.getAvailableInv(false);
            if (carrier != null && WorkInventory.extract(maid, inv, carrier, count, tx).isEmpty()) return Kitchen.Action.NO_VESSEL;
            int limit = Math.max(1, meal.getMaxStackSize());
            for (int left = meal.getCount(); left > 0; left -= limit) {
                var serving = meal.copyWithCount(Math.min(left, limit));
                if (!WorkInventory.store(maid, inv, serving, false, tx).isEmpty()) return Kitchen.Action.FULL;
            }
            // 不提交试装，实际消耗和返还交给厨具自己的交互。
            return Kitchen.Action.DONE;
        }
    }

    static boolean use(EntityMaid maid, BlockPos pos, Predicate<ItemStack> filter, int count) {
        return use(maid, pos, filter, count, false);
    }

    static boolean use(EntityMaid maid, BlockPos pos, Predicate<ItemStack> filter, int count, boolean sneak) {
        return useAt(maid, pos, filter, count, sneak, null);
    }

    static boolean useAt(EntityMaid maid, BlockPos pos, Predicate<ItemStack> filter, int count, boolean sneak,
                         net.minecraft.world.phys.BlockHitResult hit) {
        var inv = maid.getAvailableInv(true);
        ItemStack sample = ItemStack.EMPTY;
        if (filter != null) {
            var main = maid.equippedMainHand();
            if (main.getCount() == count && filter.test(main)) sample = main;
            else if (count == 1) sample = WorkInventory.peek(maid, inv, filter);
            else try (var test = Transaction.openOuter()) {
                sample = WorkInventory.extract(maid, inv, filter, count, test);
            }
            if (sample.isEmpty()) return false;
        }
        if (!WorkGrip.draw(maid, sample, filter == null ? 0 : count)) return false;
        var held = maid.equippedMainHand();
        var remaining = held;
        var item = held.getItem();
        try {
            remaining = MaidInteraction.collectDrops(maid, new AABB(pos).inflate(1.5),
                    () -> hit == null ? MaidInteraction.use(maid, pos, held, sneak)
                            : MaidInteraction.click(maid, hit, held, sneak));
            WorkHand.swing(maid, net.minecraft.world.InteractionHand.MAIN_HAND);
            return true;
        } finally {
            WorkGrip.afterUse(maid, held, remaining);
            // 连续使用的工具和刚从炼药锅接好的水留在手上，其他返还物收回背包。
            boolean keep = remaining.is(item) && remaining.isDamageableItem()
                    || item == Items.BUCKET && remaining.is(Items.WATER_BUCKET);
            if (!remaining.isEmpty() && !keep) WorkGrip.release(maid);
        }
    }

    static boolean same(ItemStack expected, ItemStack actual) {
        return ItemStack.isSameItemSameComponents(expected, actual);
    }
}
