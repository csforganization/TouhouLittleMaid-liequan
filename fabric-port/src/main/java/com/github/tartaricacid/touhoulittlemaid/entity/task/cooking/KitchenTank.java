package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 本次选菜或开帽的临时试装。只改库存副本，真正接液由女仆到达厨具后逐桶完成。 */
final class KitchenTank {
    private final List<ItemStack> inventory;
    private final ItemStack bucket;
    private final int units;
    private final int empty;
    private final int ready;
    private final Map<Request, Preview> previews = new HashMap<>();
    private List<ItemStack> index;

    private record Request(int filled, int empty) {}

    static final class Preview {
        final List<ItemStack> items;
        final KitchenStock stock;
        private ChefCatalog catalog;

        Preview(List<ItemStack> items) {
            this.items = items;
            this.stock = new KitchenStock(items);
        }

        ChefCatalog catalog(Cookbook book) {
            if (catalog == null) catalog = new ChefCatalog(book, items, stock);
            return catalog;
        }
    }

    KitchenTank(List<ItemStack> inventory, ItemStack bucket, int units) {
        this.inventory = inventory;
        this.bucket = bucket;
        this.units = units;
        int empty = 0, ready = 0;
        for (var stack : inventory) {
            if (TankBackpackData.workBucket(stack)) empty += stack.getCount();
            else if (CookingItems.same(stack, bucket)) ready += stack.getCount();
        }
        this.empty = empty;
        this.ready = ready;
    }

    // 自动选菜的索引只看物品种类。数量、配方组件和是否有实际可用的桶仍由精确分配检查。
    List<ItemStack> index() {
        if (empty == 0 || ready > 0) return inventory;
        if (index == null) {
            index = new ArrayList<>(inventory);
            index.add(bucket);
        }
        return index;
    }

    private int required(Kitchen.Dish dish) {
        int count = Kitchen.needs(dish.base(), bucket) ? 1 : 0;
        for (var ingredient : dish.ingredients()) if (ingredient.test(bucket)) count++;
        return count - ready;
    }

    Kitchen.State missing(Kitchen.Dish dish) {
        int count = required(dish);
        if (count <= 0) return KitchenPlanner.missing(inventory, dish);
        if (dish.kind() == Kitchen.Kind.TAVERN_BARREL ? ready + empty == 0 : empty < count) return Kitchen.State.NEED_BUCKET;
        if (units < count) return Kitchen.State.NEED_LIQUID;
        var preview = preview(dish, count);
        return KitchenPlanner.missing(preview == null ? inventory : preview.items, dish);
    }

    @Nullable
    Preview preview(Kitchen.Dish dish) {
        return preview(dish, required(dish));
    }

    private @Nullable Preview preview(Kitchen.Dish dish, int missing) {
        if (missing <= 0) return null;
        // 酒桶逐次接液，每次倒完立即退桶。整批放入菜单的配方则必须同时备齐容器。
        if (dish.kind() == Kitchen.Kind.TAVERN_BARREL) {
            if (ready + empty == 0) return null;
            return simulate(Math.min(units, missing), ready > 0 ? 0 : 1);
        }
        int count = Math.min(Math.min(units, empty), missing);
        return count == 0 ? null : simulate(count, count);
    }

    @Nullable
    Preview preparation() {
        return empty == 0 ? null : simulate(1, 1);
    }

    private Preview simulate(int amount, int use) {
        var key = new Request(amount, use);
        var previous = previews.get(key);
        if (previous != null) return previous;
        var result = new ArrayList<ItemStack>(inventory.size() + 1);
        for (var stack : inventory) {
            if (use > 0 && TankBackpackData.workBucket(stack)) {
                int take = Math.min(stack.getCount(), use);
                use -= take;
                if (take < stack.getCount()) result.add(stack.copyWithCount(stack.getCount() - take));
            } else result.add(stack);
        }
        result.add(bucket.copyWithCount(amount));
        var preview = new Preview(result);
        previews.put(key, preview);
        return preview;
    }
}
