package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** 只模拟库存。每次交互都用实际产量重新核对后续步骤，不从模拟结果生成物品。 */
final class KitchenPlanner {
    record Step(BlockPos station, Kitchen.Dish dish, List<ItemStack> plan, List<ItemStack> reserve) {
        // 只合并成功路线开头同一台磨的连续步骤，不能把成菜另需的同种原料也磨掉。
        Step combineMill(Option next, ItemStack unit, int steps) {
            if (dish.kind() != Kitchen.Kind.MILL || next.dish != dish || !station.equals(next.station)) return this;
            var input = plan.getFirst();
            if (steps != input.getCount() || steps >= MillstoneWork.LIMIT || steps >= input.getMaxStackSize()
                    || !CookingItems.same(input, unit)) return this;
            return new Step(station, dish, List.of(input.copyWithCount(steps + 1)), reserve);
        }
    }
    record Station(BlockPos pos, BlockEntity block, Kitchen.Kind kind, boolean canUseTap) {}
    private record Option(BlockPos station, Kitchen.Dish dish) {}
    private record Trial(List<ItemStack> stock, Step first, int steps) {}

    private final Map<Item, List<Option>> byProduct = new LinkedHashMap<>();
    private final ServerLevel level;
    private final Cookbook book;
    private final KitchenStock stock;
    private final Function<Boolean, List<Station>> nearby;
    private final KitchenSupplies.View view;
    private List<Station> stations;
    private boolean tables;
    private boolean complete;
    private final List<ItemStack> inventory;
    /** 多个临时库存视图可以共用一次选菜的总搜索限额。 */
    static final class Budget {
        private int remaining;

        Budget(int limit) {
            remaining = limit;
        }

        boolean exhausted() {
            return remaining <= 0;
        }
    }

    private final Budget budget;

    KitchenPlanner(ServerLevel level, Cookbook book, KitchenStock stock, List<ItemStack> inventory, int budget,
                   Function<Boolean, List<Station>> nearby, KitchenSupplies.View view) {
        this(level, book, stock, inventory, new Budget(budget), nearby, view);
    }

    KitchenPlanner(ServerLevel level, Cookbook book, KitchenStock stock, List<ItemStack> inventory, Budget budget,
                   Function<Boolean, List<Station>> nearby, KitchenSupplies.View view) {
        this.view = view;
        this.level = level;
        this.book = book;
        this.stock = stock;
        this.nearby = nearby;
        this.inventory = inventory;
        this.budget = budget;
    }

    // 查到实际缺少哪件物品后再收集做法。自定义条件可能看组件，不能只依据展示物品过滤。
    private void collect(Item product) {
        if (complete || product != null && byProduct.containsKey(product)) return;
        var recipes = product == null ? null : book.producers(product);
        boolean needTables = product == null;
        if (product == null) {
            complete = true;
            byProduct.clear();
        } else {
            if (recipes.isEmpty()) return;
            byProduct.put(product, new ArrayList<>(1));
            for (var dish : recipes) if (dish.kind() == Kitchen.Kind.TABLE) needTables = true;
        }
        if (stations == null || needTables && !tables) {
            stations = nearby.apply(needTables);
            tables = needTables;
        }
        for (var station : stations) {
            var kind = station.kind;
            var kitchen = book.kitchen(kind);
            if (kitchen == null) continue;
            try {
                for (var dish : recipes == null ? book.dishes(kind) : recipes) {
                    if (dish.kind() != kind || dish.flexible() || !kitchen.allows(level, station.block, dish)) continue;
                    var work = kitchen.atStation(station.block, dish, station.canUseTap);
                    if (view != null) work = view.plan(work, stock);
                    if (stock.has(work.tool())) add(station.pos, work);
                }
            } catch (LinkageError problem) {
                book.unavailable(kind, problem);
            }
        }
    }

    private void add(BlockPos station, Kitchen.Dish dish) {
        var list = byProduct.computeIfAbsent(dish.result().getItem(), item -> new ArrayList<>());
        for (var option : list) if (option.dish == dish) return;
        list.add(new Option(station, dish));
    }

    static Kitchen.State missing(List<ItemStack> inventory, Kitchen.Dish dish) {
        if (dish.tool() != null && inventory.stream().noneMatch(dish.tool())) return Kitchen.State.NEED_TOOL;
        if (dish.base() != null && inventory.stream().noneMatch(dish.base())) return Kitchen.State.NEED_BASE;
        if (dish.carrier() != null && inventory.stream().filter(dish.carrier()).mapToInt(ItemStack::getCount).sum() < dish.vessels())
            return Kitchen.State.NEED_VESSEL;
        return Kitchen.State.NEED_FOOD;
    }

    private static List<Predicate<ItemStack>> inputs(Kitchen.Dish dish) {
        var all = new ArrayList<Predicate<ItemStack>>(dish.ingredients());
        if (dish.base() != null) all.add(dish.base());
        if (dish.carrier() != null) all.addAll(Collections.nCopies(dish.vessels(), dish.carrier()));
        return all;
    }

    /** 石磨的原料和酿酒桶的空杯都只有一个槽。预览、直接加工和多步备料统一按可合堆数量计算。 */
    static List<ItemStack> allocate(List<ItemStack> stock, Kitchen.Dish dish, boolean partial) {
        var demands = inputs(dish);
        if (dish.kind() == Kitchen.Kind.TAVERN_BARREL) return TavernKitchen.allocate(stock, dish, demands, partial);
        if ((dish.kind() == Kitchen.Kind.STONE_MILL || dish.kind() == Kitchen.Kind.PRESS) && dish.ingredients().size() > 1) {
            restrictStack(stock, demands, 0, dish.ingredients().size());
        } else if (dish.kind() == Kitchen.Kind.BEER_BARREL && dish.vessels() > 1) {
            restrictStack(stock, demands, demands.size() - dish.vessels(), dish.vessels());
        }
        return CookingItems.allocate(stock, demands, partial);
    }

    private static void restrictStack(List<ItemStack> stock, List<Predicate<ItemStack>> demands, int from, int count) {
        var accepts = demands.get(from);
        var totals = new LinkedHashMap<ItemVariant, Integer>();
        ItemVariant best = null;
        int available = 0;
        for (var stack : stock) {
            if (stack.isEmpty() || stack.getMaxStackSize() < count || !accepts.test(stack)) continue;
            var candidate = ItemVariant.of(stack);
            int n = totals.merge(candidate, stack.getCount(), Integer::sum);
            if (n > available) {
                available = n;
                best = candidate;
                if (n >= count) break;
            }
        }
        Collections.fill(demands.subList(from, from + count), best == null ? ignored -> false : best::matches);
    }

    static boolean related(KitchenStock stock, Kitchen.Dish dish) {
        var food = dish.ingredients();
        for (int i = 0; i < food.size(); i++) if (stock.has(food.get(i))) return true;
        return false;
    }

    static Step direct(KitchenStock stock, List<ItemStack> inventory, BlockPos station, Kitchen.Dish dish) {
        if (!stock.has(dish.tool()) || !stock.has(dish.base()) || !stock.has(dish.carrier())) return null;
        for (int i = 0; i < dish.ingredients().size(); i++) if (!stock.has(dish.ingredients().get(i))) return null;
        if (dish.kind() == Kitchen.Kind.MILL) {
            // 可用库存已扣除其他工单，并按物品及组件合并。一次只能拿同一叠，优先装满一磨。
            var input = ItemStack.EMPTY;
            int most = 0;
            for (var stack : inventory) {
                int count = Math.min(MillstoneWork.LIMIT, Math.min(stack.getCount(), stack.getMaxStackSize()));
                if (count <= most || !dish.ingredients().getFirst().test(stack)) continue;
                input = stack;
                most = count;
                if (count == MillstoneWork.LIMIT) break;
            }
            return most == 0 ? null : new Step(station, dish, List.of(input.copyWithCount(most)), List.of());
        }
        var plan = allocate(inventory, dish, false);
        if (plan.isEmpty()) return null;
        int food = dish.ingredients().size();
        return new Step(station, dish, List.copyOf(plan.subList(0, food)), List.copyOf(plan.subList(food, plan.size())));
    }

    Step prepare(BlockPos station, Kitchen.Dish goal) {
        if (budget.exhausted()) return null;
        if (goal.kind() == Kitchen.Kind.SOUP && !stock.has(goal.base()) && !book.canMakeSoupBase(goal.base())) return null;
        var result = simulate(new Option(station, goal), new Trial(inventory, null, 0), new HashSet<>());
        if (result == null || result.first == null) return null;
        Step step = result.first;
        // 预留完成整道菜还会用到的原料、底料和容器。已加工出的中间产物不属于原始库存。
        var reserve = new ArrayList<ItemStack>();
        for (int i = 0; i < inventory.size(); i++) {
            var source = inventory.get(i);
            int used = source.getCount() - result.stock.get(i).getCount();
            for (int n = 0; n < used; n++) reserve.add(source.copyWithCount(1));
        }
        for (var unit : step.plan) CookingItems.consume(reserve, unit);
        reserve.removeIf(ItemStack::isEmpty);
        return new Step(step.station, step.dish, step.plan, reserve);
    }

    private Trial simulate(Option option, Trial trial, Set<Identifier> active) {
        if (--budget.remaining < 0 || active.size() >= 4 || trial.steps >= 10) return null;
        var dish = option.dish;
        if (dish.tool() != null && trial.stock.stream().noneMatch(dish.tool()) || !active.add(dish.id())) return null;
        try {
            var units = allocate(trial.stock, dish, true);
            int missing = units.indexOf(ItemStack.EMPTY);
            if (missing < 0) {
                var stock = new ArrayList<ItemStack>(trial.stock.size() + 1);
                for (var stack : trial.stock) stock.add(stack.copy());
                for (var unit : units) if (!CookingItems.consume(stock, unit)) return null;
                stock.add(dish.result().copy());
                Step first = trial.first == null ? new Step(option.station, dish,
                        List.copyOf(units.subList(0, dish.ingredients().size())), List.of())
                        : trial.first.combineMill(option, units.getFirst(), trial.steps);
                return new Trial(stock, first, trial.steps + 1);
            }
            var test = inputs(dish).get(missing);
            // 先试直接可做的半成品。多条路线可用时优先使用手头已有的食材。
            List<Option> matches = new ArrayList<>();
            if (test.getClass() == Ingredient.class) {
                var ingredient = (Ingredient) test;
                for (var holder : ingredient.values) {
                    collect(holder.value());
                    var options = byProduct.get(holder.value());
                    if (options != null && !options.isEmpty()) matches.addAll(options);
                }
            } else {
                collect(null);
                for (var options : byProduct.values()) {
                    for (var maker : options) if (test.test(maker.dish.result())) matches.add(maker);
                }
            }
            matches.removeIf(o -> active.contains(o.dish.id()) || !test.test(o.dish.result()));
            matches.sort(Comparator.comparingInt(o -> o.dish.ingredients().size()));
            for (var maker : matches) {
                if (budget.exhausted()) return null;
                var updated = simulate(maker, trial, active);
                if (updated == null) continue;
                active.remove(dish.id());
                var finished = simulate(option, updated, active);
                if (finished != null) return finished;
                active.add(dish.id());
            }
            return null;
        } finally {
            active.remove(dish.id());
        }
    }
}
