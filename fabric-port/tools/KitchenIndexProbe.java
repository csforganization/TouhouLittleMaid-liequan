package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.recipe.v1.ingredient.FabricIngredient;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;

/** Verify the real cooking index and ingredient matching, including changes to an active data pack. */
public final class KitchenIndexProbe implements DedicatedServerModInitializer {
    private static final Kitchen.Kind POT = Kitchen.Kind.COOKING_POT;
    private static final List<Kitchen.Kind> TABLES = List.of(Kitchen.Kind.WOK, POT);
    private static volatile int sink;
    private static MethodHandle index, stock, related;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String action : List.of("base", "initial", "replaced", "removed")) {
                dispatcher.register(Commands.literal("tlm_food_index_" + action).requires(s -> s.getEntity() == null)
                        .executes(ctx -> {
                            try {
                                var book = Cookbook.get(ctx.getSource().getLevel());
                                if (action.equals("base")) baseline(book);
                                else dynamic(book, action);
                                System.out.println("TLM_PROBE PASS kitchen index " + action);
                            } catch (Throwable error) {
                                error.printStackTrace();
                                System.out.println("TLM_PROBE FAIL " + error);
                            }
                            return 1;
                        }));
            }
        });
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static BitSet candidates(Cookbook book, Kitchen.Kind kind, List<ItemStack> inventory) throws Throwable {
        return (BitSet) index.invokeExact(book, kind, inventory);
    }

    private static boolean matches(Kitchen.Dish dish, List<ItemStack> inventory) {
        for (var ingredient : dish.ingredients()) {
            for (var stack : inventory) if (ingredient.test(stack)) return true;
        }
        return false;
    }

    private static BitSet selected(Cookbook book, Kitchen.Kind kind, List<ItemStack> inventory) throws Throwable {
        var options = book.dishes(kind);
        var found = candidates(book, kind, inventory);
        Object items = stock.invokeExact(inventory);
        for (int i = found.nextSetBit(0); i >= 0; i = found.nextSetBit(i + 1)) {
            if (!(boolean) related.invokeExact(items, options.get(i))) found.clear(i);
        }
        return found;
    }

    private static int verify(Cookbook book, Kitchen.Kind kind, List<ItemStack> inventory) throws Throwable {
        var options = book.dishes(kind);
        var actual = selected(book, kind, inventory);
        check(actual.length() <= options.size(), "index beyond table");
        for (int i = 0; i < options.size(); i++) {
            var dish = options.get(i);
            if (actual.get(i) != matches(dish, inventory)) throw new AssertionError("ingredient mismatch " + dish.id());
        }
        return options.size();
    }

    private static void baseline(Cookbook book) throws Throwable {
        var stockClass = Class.forName(Cookbook.class.getPackageName() + ".KitchenStock");
        var planner = Class.forName(Cookbook.class.getPackageName() + ".KitchenPlanner");
        var caller = MethodHandles.lookup();
        index = MethodHandles.privateLookupIn(Cookbook.class, caller).findVirtual(Cookbook.class, "related",
                MethodType.methodType(BitSet.class, Kitchen.Kind.class, List.class));
        stock = MethodHandles.privateLookupIn(stockClass, caller)
                .findConstructor(stockClass, MethodType.methodType(void.class, List.class))
                .asType(MethodType.methodType(Object.class, List.class));
        related = MethodHandles.privateLookupIn(planner, caller).findStatic(planner, "related",
                        MethodType.methodType(boolean.class, stockClass, Kitchen.Dish.class))
                .asType(MethodType.methodType(boolean.class, Object.class, Kitchen.Dish.class));

        var all = new HashSet<Item>();
        var rules = new TreeMap<String, Integer>();
        for (var kind : TABLES) {
            check(!book.dishes(kind).isEmpty(), "missing table " + kind);
            for (var dish : book.dishes(kind)) {
                for (var ingredient : dish.ingredients()) {
                    ingredient.items().forEach(h -> all.add(h.value()));
                    if (ingredient.getClass() == Ingredient.class) continue;
                    var extension = (FabricIngredient) (Object) ingredient;
                    var custom = extension.getCustomIngredient();
                    String key = custom == null ? "unknown" : custom.getSerializer().getIdentifier().toString();
                    rules.merge(key + " test=" + extension.requiresTesting(), 1, Integer::sum);
                }
            }
        }
        var unused = BuiltInRegistries.ITEM.stream().filter(it -> it != Items.AIR && it instanceof BlockItem && !all.contains(it))
                .map(ItemStack::new).filter(s -> s.getMaxStackSize() == 64 && !s.has(DataComponents.CONTAINER))
                .limit(108).toList();
        check(unused.size() == 108, "missing unused slots");
        var possible = BuiltInRegistries.ITEM.stream().filter(all::contains).toList();
        check(!possible.isEmpty(), "no ingredients");
        var random = new Random(1769);
        int checks = 0;
        for (var kind : TABLES) {
            checks += verify(book, kind, List.of());
            checks += verify(book, kind, unused);
            for (int n = 0; n < 128; n++) {
                var inventory = new ArrayList<ItemStack>();
                for (int i = random.nextInt(13); i > 0; i--) {
                    var stack = new ItemStack(possible.get(random.nextInt(possible.size())));
                    if (random.nextBoolean()) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                    inventory.add(stack);
                }
                checks += verify(book, kind, inventory);
            }
            System.out.println("TLM_METRIC index " + kind + " recipes=" + book.dishes(kind).size()
                    + " unrelatedCandidates=" + candidates(book, kind, unused).cardinality());
        }
        System.out.println("TLM_PROBE ingredient checks=" + checks + " custom=" + rules + " items=" + possible.size());
        var metrics = new ServerMetrics();
        for (int round = -1; round < 4; round++) {
            int n = 512, sum = 0;
            metrics.start();
            for (int i = 0; i < n; i++) {
                for (var kind : TABLES) sum += selected(book, kind, unused).cardinality();
            }
            sink = sum;
            if (round >= 0) metrics.finish("index", n);
        }
    }

    private static void dynamic(Cookbook book, String action) throws Throwable {
        var tag = Identifier.parse("tlm_index:tag");
        var special = Identifier.parse("tlm_index:special");
        var menu = book.dishes(POT);
        var simpleDish = book.find(tag);
        var preciseDish = book.find(special);
        if (action.equals("removed")) {
            check(simpleDish == null && preciseDish == null, "old dishes after removal");
            verify(book, POT, List.of(new ItemStack(Items.COD)));
            return;
        }
        int a = menu.indexOf(simpleDish), b = menu.indexOf(preciseDish);
        check(a >= 0 && b >= 0, "pack did not load");
        boolean first = action.equals("initial");
        var cod = new ItemStack(Items.COD);
        var glint = cod.copy();
        glint.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        for (var s : List.of(cod, glint, new ItemStack(Items.SALMON), new ItemStack(Items.BEETROOT), new ItemStack(Items.STONE))) {
            var inventory = List.of(s);
            var found = selected(book, POT, inventory);
            check(found.get(a) == (s.is(Items.BEETROOT) || s.is(first ? Items.COD : Items.SALMON)), "wrong tag");
            check(found.get(b) == (s == glint || s.is(Items.BEETROOT)), "lost component restriction");
            verify(book, POT, inventory);
        }
        System.out.println("TLM_PROBE dynamic index " + action + " tag, union, exact glint, non-matching stack PASS");
    }
}
