package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;
import java.util.function.Predicate;

public interface Kitchen {
    enum Kind {
        WOK("kaleidoscope_cookery:pot"), SOUP("kaleidoscope_cookery:stockpot"),
        BOARD("kaleidoscope_cookery:chopping_board"), COOKING_POT("farmersdelight:cooking_pot"),
        CUTTING_BOARD("farmersdelight:cutting_board"), STEAMER("kaleidoscope_cookery:steamer"),
        MILL("kaleidoscope_cookery:millstone"), TRAY("kaleidoscope_cookery:bamboo_tray"),
        TEAPOT("kaleidoscope_cookery:teapot"), MAT("ubesdelight:baking_mat_bamboo", "ubesdelight:baking_mat_kelp"),
        PICKLE("kaleidoscope_chinesefood:pickle_jar"), PRESS("kaleidoscope_tavern:pressing_tub"),
        STOVE("farmersdelight:stove"), CAMPFIRE("minecraft:campfire", "minecraft:soul_campfire"),
        SMOKER("minecraft:smoker"), FURNACE("minecraft:furnace"), TABLE("minecraft:crafting_table"),
        POUNDING("orients_hotpot_chronicles:cutting_board"), STONE_MILL("orients_hotpot_chronicles:stone_mill"),
        BEER_BARREL("drinkbeer:beer_barrel"), TAVERN_BARREL("kaleidoscope_tavern:barrel");

        public final Identifier block;

        private final List<Identifier> alternatives;

        Kind(String block, String... alternatives) {
            this.block = Identifier.parse(block);
            this.alternatives = java.util.Arrays.stream(alternatives).map(Identifier::parse).toList();
        }

        public boolean matches(BlockEntity entity) {
            if (entity == null) return false;
            var id = BuiltInRegistries.BLOCK.getKey(entity.getBlockState().getBlock());
            return block.equals(id) || alternatives.contains(id);
        }

        public boolean cutting() {
            return this == BOARD || this == CUTTING_BOARD || this == POUNDING;
        }

        private static final java.util.Map<Identifier, Kind> BY_BLOCK = new java.util.HashMap<>();

        static {
            for (var kind : values()) {
                BY_BLOCK.put(kind.block, kind);
                for (var id : kind.alternatives) BY_BLOCK.put(id, kind);
            }
        }

        public static Kind at(Level level, BlockPos pos) {
            if (level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE)) return TABLE;
            return at(level.getBlockEntity(pos));
        }

        /** 绑定、占用和工单都使用厨具中心。只有点中森罗石磨时才访问可选模组。 */
        public static BlockPos station(Level level, BlockPos hit) {
            if (!level.isLoaded(hit)) return hit;
            var state = level.getBlockState(hit);
            var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if (TAVERN_BARREL.block.equals(id)) return TavernKitchen.origin(level, hit, state);
            if (!MILL.block.equals(id)) return hit;
            try {
                return KaleidoscopeKitchen.millCenter(level, hit, state);
            } catch (LinkageError unavailable) {
                // 旧接口缺失时仍可直接点击中心，不能把邻近厨具当作同一座石磨。
                return hit;
            }
        }

        public static Kind at(BlockEntity entity) {
            return entity == null ? null : BY_BLOCK.get(BuiltInRegistries.BLOCK.getKey(entity.getBlockState().getBlock()));
        }
    }

    record Dish(Identifier id, Kind kind, List<Ingredient> ingredients, ItemStack result,
                Predicate<ItemStack> tool, Predicate<ItemStack> carrier, Predicate<ItemStack> base, boolean flexible, boolean wet, int stirs) {
        public Dish(Identifier id, Kind kind, List<Ingredient> ingredients, ItemStack result,
                    Predicate<ItemStack> tool, Predicate<ItemStack> carrier, Predicate<ItemStack> base,
                    boolean flexible, boolean wet) {
            this(id, kind, ingredients, result, tool, carrier, base, flexible, wet, 0);
        }

        public Dish(Identifier id, Kind kind, List<Ingredient> ingredients, ItemStack result,
                    Predicate<ItemStack> tool, Predicate<ItemStack> carrier, Predicate<ItemStack> base, boolean flexible) {
            this(id, kind, ingredients, result, tool, carrier, base, flexible, false);
        }

        public Dish {
            ingredients = List.copyOf(ingredients);
        }

        public int units(int index) {
            return kind == Kind.TAVERN_BARREL && index >= TavernKitchen.BUCKETS ? TavernKitchen.PORTION : 1;
        }

        public int vessels() {
            if (carrier == null) return 0;
            return Math.max(1, result.getCount());
        }
    }

    // CLEARED 与 DONE 一样结束工单，但厨具或产物已被别人清空，女仆本次没有操作。
    enum Action { MOVING, JUMPED, SEALED, PLACED, TAPPED, BOTTLED, WAIT, PROGRESS, STIRRED, ADDED, LOADED, SERVED, DONE, CLEARED, ABORT, FULL, NO_FUEL, NO_TOOL, NO_VESSEL }

    enum State {
        IDLE, OVER_LIMIT, UNKNOWN_RECIPE, CHANGED_RESULT, WRONG_STATION, NO_STATION, UNLOADED, DISTANT, UNREACHABLE,
        OCCUPIED, NO_HEAT, NO_POWER, WEATHER, NEED_TOOL, NEED_BASE, NEED_VESSEL, NEED_FOOD, FULL, NEED_FUEL,
        WALKING, PREPARING, COOKING, WAITING, SERVING, FINISHED, INTERRUPTED, PAUSED, FILLING, NEED_WATER, PRESSING,
        AGING, BOTTLING, NEED_TAP, BOTTLE_SPACE, NEED_ROOM, BORROWING, OILING, RETURNING, DRAWING, NEED_LIQUID, NEED_BUCKET
    }

    /** 检查环境和加工进度时不与方块交互，避免等待期间来回跑。 */
    default State condition(ServerLevel level, BlockEntity entity, Dish dish) {
        return allows(level, entity, dish) ? State.IDLE : State.WEATHER;
    }

    /** 已加水的石磨等按现场状态调整本次投入，配方册本身保持不可变。 */
    default Dish atStation(BlockEntity entity, Dish dish) {
        return dish;
    }

    /** 锅在工作范围内时，龙头仍可能超出范围或被遮挡。此时保留原用水需求，允许改用桶。 */
    default Dish atStation(BlockEntity entity, Dish dish, boolean canUseTap) {
        return !canUseTap && needsTap(entity, dish) ? dish : atStation(entity, dish);
    }

    /** 食谱用水且空锅上方已有供水龙头时，先到这个位置操作。 */
    default boolean needsTap(BlockEntity entity, Dish dish) {
        return false;
    }

    default boolean waiting(BlockEntity entity, Dish dish, int added) {
        return false;
    }

    /** 炒锅还可以安全等待几刻。只有森罗侧需要读取该模组的进度。 */
    default int stirDelay(BlockEntity entity, Dish dish, int turns) {
        return 0;
    }

    boolean idle(ServerLevel level, BlockEntity entity, Dish dish);
    default boolean allows(ServerLevel level, BlockEntity entity, Dish dish) {
        return true;
    }

    /** 预备动作只读本工单要用的实物。不可为动画预扣物品或让预览代替交互时的检查。 */
    default ItemStack nextInHand(BlockEntity block, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        if (added < plan.size()) return CookingItems.preview(maid, plan.get(added));
        return CookingItems.preview(maid, dish.tool() != null ? dish.tool() : dish.carrier());
    }

    Action step(ServerLevel level, BlockEntity entity, EntityMaid maid, Dish dish, List<ItemStack> plan, int added);

    static boolean needs(Predicate<ItemStack> filter, ItemStack stack) {
        return filter != null && !stack.isEmpty() && filter.test(stack);
    }

    static boolean use(EntityMaid maid, BlockPos pos, Predicate<ItemStack> filter, int count) {
        return CookingItems.use(maid, pos, filter, count);
    }
}
