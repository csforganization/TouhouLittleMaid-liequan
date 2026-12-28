package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage.Need;
import com.google.common.hash.Hashing;
import com.mojang.serialization.JsonOps;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.recipe.v1.ingredient.FabricIngredient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeMap;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Predicate;

public final class Cookbook {
    // 同一个管理器也能换整张表。按不可变配方表的身份取缓存，不对全量条目求哈希。
    private static final Map<RecipeMap, Cookbook> CACHE = new WeakHashMap<>();
    final Object revision = new Object();
    private final Map<Identifier, Kitchen.Dish> recipes = new LinkedHashMap<>();
    private final Map<Identifier, Identifier> stoveSources = new HashMap<>();
    private final Map<Identifier, String> definitions = new HashMap<>();
    private final Map<Kitchen.Kind, List<Kitchen.Dish>> byStation = new EnumMap<>(Kitchen.Kind.class);
    private final Map<Kitchen.Kind, FoodIndex> foodIndex = new EnumMap<>(Kitchen.Kind.class);
    private Map<Item, List<Kitchen.Dish>> producers;
    private final Map<Predicate<ItemStack>, Boolean> soupProducts = new HashMap<>();
    private final Map<Kitchen.Kind, Kitchen> kitchens = new EnumMap<>(Kitchen.Kind.class);
    private final Map<Predicate<ItemStack>, List<Item>> samples = new HashMap<>();
    private final Map<Kitchen.Dish, List<ChefCatalog.Food>> groups = new IdentityHashMap<>();
    private final Set<Kitchen.Kind> unavailable = EnumSet.noneOf(Kitchen.Kind.class);

    public static void init() {
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success) CACHE.clear();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> CACHE.clear());
    }

    public static Cookbook get(ServerLevel level) {
        return CACHE.computeIfAbsent(level.getServer().getRecipeManager().recipes, Cookbook::new);
    }

    private Cookbook(RecipeMap table) {
        boolean kaleidoscope = FabricLoader.getInstance().isModLoaded("kaleidoscope_cookery");
        boolean delight = FabricLoader.getInstance().isModLoaded("farmersdelight");
        var barrels = new HashSet<Map<Ingredient, Integer>>();
        boolean warned = false;
        for (var holder : table.values()) {
            var id = holder.id().identifier();
            try {
                var type = BuiltInRegistries.RECIPE_TYPE.getKey(holder.value().getType());
                if (type == null) continue;
                var dish = switch (type.getNamespace()) {
                    case "minecraft" -> holder.value() instanceof net.minecraft.world.item.crafting.CraftingRecipe craft
                            ? TableKitchen.describe(id, craft, kaleidoscope) : HearthKitchen.describe(id, holder.value());
                    case "kaleidoscope_cookery" -> kaleidoscope ? KaleidoscopeKitchen.describe(id, holder.value()) : null;
                    case "farmersdelight" -> delight ? DelightKitchen.describe(id, holder.value()) : null;
                    case "orients_hotpot_chronicles" -> HotpotKitchen.describe(id, holder.value(), type.getPath());
                    case "drinkbeer" -> type.getPath().equals("brewing") ? BeerKitchen.describe(id, holder.value()) : null;
                    case "kaleidoscope_tavern" -> type.getPath().equals("barrel")
                            ? TavernKitchen.describe(id, holder.value()) : AddonKitchen.describe(id, holder.value());
                    case "kaleidoscope_chinesefood", "ubesdelight" ->
                            AddonKitchen.describe(id, holder.value());
                    default -> null;
                };
                if (dish == null || dish.result().isEmpty() || dish.ingredients().isEmpty()
                        || dish.ingredients().size() > 32 || dish.vessels() > 64 || dish.result().getCount() > 99) continue;
                switch (dish.kind()) {
                    case BOARD, SOUP, WOK, STEAMER, TEAPOT, MILL, TRAY -> kitchens.computeIfAbsent(dish.kind(), k -> new KaleidoscopeKitchen());
                    case CUTTING_BOARD, COOKING_POT, STOVE -> kitchens.computeIfAbsent(dish.kind(), k -> new DelightKitchen());
                    case CAMPFIRE, SMOKER, FURNACE -> kitchens.computeIfAbsent(dish.kind(), k -> new HearthKitchen());
                    case TABLE -> kitchens.computeIfAbsent(dish.kind(), k -> new TableKitchen());
                    case POUNDING, STONE_MILL -> kitchens.computeIfAbsent(dish.kind(), k -> new HotpotKitchen());
                    case BEER_BARREL -> kitchens.computeIfAbsent(dish.kind(), k -> new BeerKitchen());
                    case TAVERN_BARREL -> {
                        // 酒馆与果园有同料异产配方。按原配方表顺序保留实际命中的一份，重载后重建。
                        var key = new HashMap<Ingredient, Integer>();
                        for (var item : dish.ingredients()) key.merge(item, 1, Integer::sum);
                        if (!barrels.add(key)) continue;
                        kitchens.computeIfAbsent(dish.kind(), k -> new TavernKitchen());
                    }
                    case MAT, PICKLE, PRESS -> kitchens.computeIfAbsent(dish.kind(), k -> new AddonKitchen());
                }
                if (delight && dish.kind() == Kitchen.Kind.CAMPFIRE) {
                    var stoveId = Identifier.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "stove/" + id.getNamespace() + "/" + id.getPath());
                    var stove = new Kitchen.Dish(stoveId, Kitchen.Kind.STOVE, dish.ingredients(), dish.result(), null, null, null, false);
                    kitchens.computeIfAbsent(Kitchen.Kind.STOVE, k -> new DelightKitchen());
                    recipes.put(stoveId, stove);
                    stoveSources.put(stoveId, id);
                    byStation.computeIfAbsent(Kitchen.Kind.STOVE, k -> new ArrayList<>()).add(stove);
                }
                recipes.put(id, dish);
                byStation.computeIfAbsent(dish.kind(), k -> new ArrayList<>()).add(dish);
            } catch (LinkageError | RuntimeException problem) {
                if (!warned) {
                    TouhouLittleMaid.LOGGER.warn("Skipping unavailable cooking recipe {} ({})", id, problem.getClass().getSimpleName());
                    warned = true;
                }
            }
        }
        var order = Comparator.comparing(Kitchen.Dish::flexible)
                .thenComparing(d -> d.result().getItem().getDescriptionId()).thenComparing(Kitchen.Dish::id);
        byStation.replaceAll((kind, list) -> {
            list.sort(order);
            return List.copyOf(list);
        });
    }

    // 只有跨刻加工的配方才需要存档校验。同一张表内每道实际做过的菜最多编码一次。
    // 编码不展开标签，恢复工单时还要用当前配方逐个复核原料。
    String definition(ServerLevel level, Identifier id) {
        var source = stoveSources.getOrDefault(id, id);
        var known = definitions.get(source);
        if (known != null) return known;
        String digest = "?";
        try {
            var holder = level.getServer().getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, source)).orElseThrow();
            var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
            var data = Recipe.CODEC.encodeStart(ops, holder.value()).result().orElseThrow();
            digest = Hashing.sha256().hashString(GsonHelper.toStableString(data), StandardCharsets.UTF_8).toString();
        } catch (LinkageError | RuntimeException error) {
            // 部分插件动态提供的配方没有可逆编码。仍可正常做菜，换表时不接续未经确认的旧工单。
            TouhouLittleMaid.LOGGER.debug("Cannot verify cooking recipe {} across reloads ({})", source, error.getClass().getSimpleName());
        }
        definitions.put(source, digest);
        return digest;
    }

    // 自动选菜只考虑至少一种食材已在库存中的成菜。指定菜和中间步骤不使用这个筛选。
    // 位号对应厨具原有的配方顺序。只索引原版原料和明确声明无需检查组件的 Fabric 原料。
    private static final class FoodIndex {
        private final Map<Item, BitSet> uses = new IdentityHashMap<>();
        private final BitSet custom = new BitSet();

        FoodIndex(List<Kitchen.Dish> dishes) {
            for (int i = 0; i < dishes.size(); i++) {
                for (var ingredient : dishes.get(i).ingredients()) {
                    if (ingredient.getClass() == Ingredient.class) {
                        for (var holder : ingredient.values) include(holder.value(), i);
                    } else {
                        var extension = (FabricIngredient) (Object) ingredient;
                        if (extension.getCustomIngredient() == null || extension.requiresTesting()) {
                            custom.set(i);
                            break;
                        }
                        // 联动原料的 values 可能只是占位。用公开的 items() 获取当前配方表里的物品。
                        int index = i;
                        ingredient.items().forEach(holder -> include(holder.value(), index));
                    }
                }
            }
        }

        private void include(Item item, int index) {
            uses.computeIfAbsent(item, ignored -> new BitSet()).set(index);
        }

        BitSet related(List<ItemStack> inventory) {
            var result = (BitSet) custom.clone();
            for (int i = 0; i < inventory.size(); i++) {
                var matches = uses.get(inventory.get(i).getItem());
                if (matches != null) result.or(matches);
            }
            return result;
        }
    }

    BitSet related(Kitchen.Kind kind, List<ItemStack> inventory) {
        var index = foodIndex.get(kind);
        if (index == null) {
            index = new FoodIndex(dishes(kind));
            foodIndex.put(kind, index);
        }
        return index.related(inventory);
    }

    List<ChefCatalog.Food> food(Kitchen.Dish dish) {
        var food = groups.get(dish);
        if (food != null) return food;
        var recipe = recipes.get(dish.id());
        // 随厨具状态生成的临时配方不放入长期索引。
        if (recipe == null || recipe.ingredients() != dish.ingredients()) return ChefCatalog.group(this, dish);
        if (recipe != dish) return food(recipe);
        food = ChefCatalog.group(this, dish);
        groups.put(dish, food);
        return food;
    }

    List<Item> examples(Ingredient ingredient) {
        var examples = samples.get(ingredient);
        if (examples != null) return examples;
        if (ingredient.getClass() == Ingredient.class) {
            var values = ingredient.values;
            if (values.size() == 1) examples = List.of(values.get(0).value());
            else {
                int count = Math.min(Need.MAX_EXAMPLES, values.size());
                var items = new ArrayList<Item>(count);
                for (int i = 0; i < count; i++) items.add(values.get(i).value());
                examples = List.copyOf(items);
            }
        } else {
            examples = ingredient.items().limit(Need.MAX_EXAMPLES).map(h -> h.value()).toList();
        }
        samples.put(ingredient, examples);
        return examples;
    }

    List<Item> examples(Predicate<ItemStack> filter, ChefCatalog catalog) {
        if (filter instanceof Ingredient ingredient) return examples(ingredient);
        var examples = samples.get(filter);
        if (examples == null) {
            examples = catalog.defaults(filter);
            samples.put(filter, examples);
        }
        return examples;
    }

    public Kitchen.Dish find(Identifier id) {
        var dish = id == null ? null : recipes.get(id);
        return dish == null || unavailable.contains(dish.kind()) ? null : dish;
    }

    public List<Kitchen.Dish> dishes(Kitchen.Kind kind) {
        return unavailable.contains(kind) ? List.of() : byStation.getOrDefault(kind, List.of());
    }

    // 只有确实需要备料时才建索引。每种厨具内沿用菜谱顺序，方块状态、工具和材料每次重新确认。
    List<Kitchen.Dish> producers(Item item) {
        if (producers == null) {
            producers = new IdentityHashMap<>();
            for (var dishes : byStation.values()) {
                for (var dish : dishes) {
                    if (!dish.flexible()) producers.computeIfAbsent(dish.result().getItem(), key -> new ArrayList<>()).add(dish);
                }
            }
        }
        return producers.getOrDefault(item, List.of());
    }

    // 同一种汤底共享检查结果。缺水时无需为每只女仆再次搜索全部工作台和厨具。
    // 附属可添加产物带组件的汤底，用真实产物判断，配方重载时随整本菜谱失效。
    boolean canMakeSoupBase(Predicate<ItemStack> base) {
        return soupProducts.computeIfAbsent(base, test -> {
            for (var recipe : recipes.values()) {
                if (!recipe.flexible() && test.test(recipe.result())) return true;
            }
            return false;
        });
    }

    Kitchen kitchen(Kitchen.Kind kind) {
        return unavailable.contains(kind) ? null : kitchens.get(kind);
    }

    public void unavailable(Kitchen.Kind kind, Throwable problem) {
        if (unavailable.add(kind)) {
            TouhouLittleMaid.LOGGER.warn("Kitchen {} unavailable until reload ({})", kind, problem.getClass().getSimpleName());
        }
    }
}
