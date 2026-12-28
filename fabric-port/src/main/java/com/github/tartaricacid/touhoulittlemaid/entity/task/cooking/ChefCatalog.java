package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage.Need;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Predicate;

/** 一次开帽只建一次库存索引。仅配方的固定部分随 Cookbook 保留，库存、工具和厨具状态均在本次读取。 */
final class ChefCatalog {
    record Food(Ingredient ingredient, int slots, Need empty) {}

    private final Cookbook book;
    private final List<ItemStack> inventory;
    private final KitchenStock stock;
    private final BitSet matches = new BitSet();
    private final List<ItemStack> candidates = new ArrayList<>();
    private List<ItemStack> defaultStacks;

    ChefCatalog(Cookbook book, List<ItemStack> inventory) {
        this(book, inventory, new KitchenStock(inventory));
    }

    ChefCatalog(Cookbook book, List<ItemStack> inventory, KitchenStock stock) {
        this.book = book;
        this.inventory = inventory;
        this.stock = stock;
    }

    static List<Food> group(Cookbook book, Kitchen.Dish dish) {
        // Cookbook 只接收不超过 32 个食材槽的配方。相同原料占用的槽位保留在掩码中。
        if (dish.ingredients().size() == 1) {
            var test = dish.ingredients().getFirst();
            return List.of(new Food(test, 1, preview(Need.FOOD, 1, 0, test, book.examples(test))));
        }
        var groups = new LinkedHashMap<Ingredient, Integer>();
        for (int i = 0; i < dish.ingredients().size(); i++) {
            groups.merge(dish.ingredients().get(i), 1 << i, (a, b) -> a | b);
        }
        var food = new ArrayList<Food>(groups.size());
        groups.forEach((test, slots) -> food.add(new Food(test, slots,
                preview(Need.FOOD, Integer.bitCount(slots) * dish.units(Integer.numberOfTrailingZeros(slots)),
                        0, test, book.examples(test)))));
        return List.copyOf(food);
    }

    // 自定义条件还可能校验组件，不能把它们的样品误当成整张可替换的物品标签。
    private static Need preview(int role, int count, int present, Predicate<ItemStack> filter, List<Item> samples) {
        if (filter.getClass() == Ingredient.class) {
            var values = ((Ingredient) filter).values;
            if (values.size() > samples.size()) return new Need(role, count, present, samples, values.unwrapKey().orElse(null));
        }
        return new Need(role, count, present, samples);
    }

    // 未声明示例的自定义条件需要逐项试验。只在打开界面期间共用样品，不让整套物品常驻菜谱缓存。
    List<Item> defaults(Predicate<ItemStack> test) {
        if (defaultStacks == null) {
            defaultStacks = BuiltInRegistries.ITEM.stream().map(Item::getDefaultInstance).filter(s -> !s.isEmpty()).toList();
        }
        return defaultStacks.stream().filter(test).limit(4).map(ItemStack::getItem).toList();
    }

    private int count(int limit) {
        int result = 0;
        for (int i = matches.nextSetBit(0); i >= 0; i = matches.nextSetBit(i + 1)) {
            result += inventory.get(i).getCount();
            if (result >= limit) return limit;
        }
        return result;
    }

    List<Need> needs(Kitchen.Dish dish) {
        var food = book.food(dish);
        var needs = new ArrayList<Need>(food.size() + 3);
        matches.clear();
        for (var group : food) stock.include(group.ingredient, matches);
        stock.include(dish.base(), matches);
        stock.include(dish.carrier(), matches);
        if (food.size() == 1 && dish.base() == null && dish.carrier() == null
                && dish.kind() != Kitchen.Kind.STONE_MILL && dish.kind() != Kitchen.Kind.PRESS) {
            // 不与其他槽位竞争，直接按数量计算即可。
            var empty = food.getFirst().empty;
            needs.add(withCount(empty, count(empty.required())));
        } else if (matches.isEmpty()) {
            for (var group : food) needs.add(group.empty);
            supply(needs, Need.BASE, dish.base(), 1, 0, null);
        } else {
            candidates.clear();
            // 多种食材、配方标签交叠或要求堆叠时，按原库存顺序走与工作相同的精确分配。
            for (int i = matches.nextSetBit(0); i >= 0; i = matches.nextSetBit(i + 1)) candidates.add(inventory.get(i));
            var plan = KitchenPlanner.allocate(candidates, dish, true);
            int end = dish.ingredients().size();
            int filled = 0;
            for (int i = 0; i < end; i++) if (!plan.get(i).isEmpty()) filled |= 1 << i;
            var loose = dish.kind() == Kitchen.Kind.TAVERN_BARREL && end > TavernKitchen.BUCKETS
                    && Integer.bitCount(filled) < end ? TavernKitchen.leftovers(candidates, plan) : List.<ItemStack>of();
            for (var group : food) {
                int units = dish.units(Integer.numberOfTrailingZeros(group.slots));
                int available = Integer.bitCount(filled & group.slots) * units;
                if (units > 1 && available < group.empty.required()) {
                    // 不同组件不能拼成一格。用一次后扣除相应数量，不能让跨标签原料重复计数。
                    for (int n = available; n < group.empty.required(); n += units) {
                        ItemStack best = ItemStack.EMPTY;
                        for (var stack : loose) if (stack.getCount() > best.getCount() && group.ingredient.test(stack)) best = stack;
                        if (best.isEmpty()) break;
                        int used = Math.min(units - 1, best.getCount());
                        available += used;
                        best.shrink(used);
                    }
                }
                needs.add(withCount(group.empty, available));
            }
            if (dish.base() != null) {
                var base = plan.get(end++);
                supply(needs, Need.BASE, dish.base(), 1, base.isEmpty() ? 0 : 1, base.isEmpty() ? null : base.getItem());
            }
            equipment(needs, Need.TOOL, dish.tool());
            if (dish.carrier() != null) {
                int vessels = 0;
                Item example = null;
                for (int i = end; i < plan.size(); i++) {
                    var stack = plan.get(i);
                    if (stack.isEmpty()) continue;
                    if (example == null) example = stack.getItem();
                    vessels++;
                }
                supply(needs, Need.CONTAINER, dish.carrier(), dish.vessels(), vessels, example);
            }
            return needs;
        }
        equipment(needs, Need.TOOL, dish.tool());
        supply(needs, Need.CONTAINER, dish.carrier(), dish.vessels(), 0, null);
        return needs;
    }

    private static Need withCount(Need empty, int count) {
        return count == 0 ? empty : new Need(Need.FOOD, empty.required(), count, empty.examples(), empty.tag());
    }

    void equipment(List<Need> needs, int role, Predicate<ItemStack> filter) {
        if (filter == null) return;
        matches.clear();
        stock.include(filter, matches);
        int first = matches.nextSetBit(0);
        supply(needs, role, filter, 1, count(Integer.MAX_VALUE), first < 0 ? null : inventory.get(first).getItem());
    }

    private void supply(List<Need> needs, int role, Predicate<ItemStack> filter, int required, int available, Item example) {
        if (filter != null) needs.add(preview(role, required, available, filter,
                example == null ? book.examples(filter, this) : List.of(example)));
    }
}
