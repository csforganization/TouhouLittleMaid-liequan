package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.ysbbbbbb.kaleidoscopecookery.block.kitchen.MillstoneBlock;
import com.github.ysbbbbbb.kaleidoscopecookery.block.kitchen.PotBlock;
import com.github.ysbbbbbb.kaleidoscopecookery.block.kitchen.SteamerBlock;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.BambooTrayBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.ChoppingBoardBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.MillstoneBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.PotBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.SteamerBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.StockpotBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.TeapotBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.crafting.recipe.*;
import com.github.ysbbbbbb.kaleidoscopecookery.crafting.serializer.TeapotRecipeSerializer;
import com.github.ysbbbbbb.kaleidoscopecookery.crafting.soupbase.SoupBaseManager;
import com.github.ysbbbbbb.kaleidoscopecookery.init.ModItems;
import com.github.ysbbbbbb.kaleidoscopecookery.init.tag.TagCommon;
import com.github.ysbbbbbb.kaleidoscopecookery.init.tag.TagMod;
import com.github.ysbbbbbb.kaleidoscopecookery.item.KitchenShovelItem;
import com.github.ysbbbbbb.kaleidoscopecookery.item.OilPotItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

import java.util.List;
import java.util.function.Predicate;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

/** 仅由已加载森罗的服务端创建。翻炒、计时、取餐和刀具损耗由厨具自己的交互处理。 */
final class KaleidoscopeKitchen implements Kitchen {
    private static final Predicate<ItemStack> SHOVEL = new CookingItems.ItemFilter(
            item -> item.builtInRegistryHolder().is(TagMod.KITCHEN_SHOVEL), s -> s.is(TagMod.KITCHEN_SHOVEL));
    private static final Predicate<ItemStack> KNIFE = new CookingItems.ItemFilter(
            item -> item.builtInRegistryHolder().is(TagMod.KITCHEN_KNIFE), s -> s.is(TagMod.KITCHEN_KNIFE));
    private static final Predicate<ItemStack> LID = Ingredient.of(ModItems.STOCKPOT_LID);
    private static final Predicate<ItemStack> OIL = new CookingItems.ItemFilter(
            item -> item instanceof OilPotItem || item.builtInRegistryHolder().is(TagMod.OIL)
                    || item.builtInRegistryHolder().is(TagMod.KITCHEN_SHOVEL),
            s -> s.is(TagMod.OIL) || s.getItem() instanceof OilPotItem && OilPotItem.hasOil(s)
                    || SHOVEL.test(s) && KitchenShovelItem.hasOil(s));

    private record SoupBase(Identifier id) implements Predicate<ItemStack> {
        @Override
        public boolean test(ItemStack stack) {
            var base = SoupBaseManager.getAllSoupBases().get(id);
            return base != null && base.isSoupBase(stack);
        }
    }

    private static Predicate<ItemStack> carrier(Ingredient ingredient) {
        return ingredient == null || ingredient.isEmpty() ? null : ingredient;
    }

    static BlockPos millCenter(Level level, BlockPos hit, BlockState state) {
        if (!state.hasProperty(MillstoneBlock.PART)) return hit;
        var part = state.getValue(MillstoneBlock.PART);
        if (part.isCenter()) return hit;
        // NinePart 的第二个坐标沿世界 Z 轴，不随出料口方向旋转。
        var center = hit.offset(-part.getPosX(), 0, -part.getPosY());
        if (!level.isLoaded(center)) return hit;
        var middle = level.getBlockState(center);
        return middle.is(state.getBlock()) && middle.getValue(MillstoneBlock.PART).isCenter()
                && level.getBlockEntity(center) instanceof MillstoneBlockEntity ? center : hit;
    }

    private static Dish wok(Identifier id, List<Ingredient> ingredients, ItemStack result, Ingredient serving,
                            boolean flexible, int stirs) {
        // 森罗默认把锅铲写在 carrier 中，但用铲盛菜不会消耗它。不能按份数预留锅铲或把它锁给第一口锅。
        var vessel = carrier(serving);
        var tool = SHOVEL;
        if (vessel != null && serving.items().allMatch(item -> item.is(TagMod.KITCHEN_SHOVEL)
                && !item.is(TagMod.INGREDIENT_CONTAINER))) {
            tool = serving;
            vessel = null;
        }
        return new Dish(id, Kind.WOK, ingredients, result, tool, vessel, OIL, flexible, false, stirs);
    }

    static Dish describe(Identifier id, Recipe<?> recipe) {
        if (recipe instanceof PotRecipe r) {
            return wok(id, r.ingredients(), r.result().create(), r.carrier(), false, r.stirFryCount());
        }
        if (recipe instanceof FlexPotRecipe r) {
            return wok(id, r.ingredients(), r.result().create(), r.carrier(), true, r.stirFryCount());
        }
        if (recipe instanceof StockpotRecipe r) {
            return new Dish(id, Kind.SOUP, r.ingredients(), r.result().create(), LID, carrier(r.carrier()), new SoupBase(r.soupBase()), false);
        }
        if (recipe instanceof FlexStockpotRecipe r) {
            return new Dish(id, Kind.SOUP, r.ingredients(), r.result().create(), LID, carrier(r.carrier()), new SoupBase(r.soupBase()), true);
        }
        if (recipe instanceof ChoppingBoardRecipe r) {
            return new Dish(id, Kind.BOARD, List.of(r.getIngredient()), r.getResult().create(),
                    KNIFE, null, null, false);
        }
        if (recipe instanceof SteamerRecipe r) {
            return new Dish(id, Kind.STEAMER, List.of(r.getIngredient()), r.getResult().create(), null, null, null, false);
        }
        if (recipe instanceof BambooTrayRecipe r) {
            return new Dish(id, Kind.TRAY, List.of(r.getIngredient()), r.getResult().create(), null, null,
                    null, false, r.getSubtype() == BambooTrayRecipe.Subtype.WETTING);
        }
        if (recipe instanceof MillstoneRecipe r && !r.results().isEmpty()) {
            return new Dish(id, Kind.MILL, List.of(r.ingredient()), r.results().getFirst().stack().create(), null, null, null, false);
        }
        if (recipe instanceof TeapotRecipe r && r.ingredientCount() == 1) {
            var fluid = r.displayTeaFluid();
            var bucket = fluid.equals(Identifier.withDefaultNamespace("water")) ? Items.WATER_BUCKET :
                    fluid.getPath().equals("milk") || r.teaFluidTag().map(t -> t.location().getPath().equals("milk")).orElse(false)
                            ? Items.MILK_BUCKET : null;
            if (bucket == null) return null;
            return new Dish(id, Kind.TEAPOT, List.of(r.ingredient()), r.result().create().copyWithCount(TeapotRecipe.OUTPUT_COUNT),
                    null, Ingredient.of(ModItems.EMPTY_CUP), Ingredient.of(bucket), false);
        }
        if (recipe instanceof RiceBowlRecipe r) {
            // 1.6 和 1.7 的 getIngredients 签名不同，按两版共用的米饭标签解析。
            var rice = Ingredient.of(BuiltInRegistries.ITEM.getOrThrow(TagCommon.COOKED_RICE));
            return new Dish(id, Kind.TABLE, List.of(r.getIngredient(), rice), r.getResult().create(), null, null, null, false);
        }
        return null;
    }

    private static boolean waterSoup(Dish dish) {
        return dish.base() instanceof SoupBase base && KitchenWater.water(base.id());
    }

    @Override
    public boolean needsTap(BlockEntity entity, Dish dish) {
        return entity instanceof StockpotBlockEntity pot && pot.getStatus() == 0 && !pot.hasLid() && pot.isEmpty() && waterSoup(dish)
                && pot.getLevel() != null && KitchenWater.connected(pot.getLevel(), pot.getBlockPos().above())
                && StockpotTap.available();
    }

    @Override
    public Dish atStation(BlockEntity entity, Dish dish) {
        if (entity instanceof StockpotBlockEntity pot && waterSoup(dish)
                && (pot.getStatus() == 1 && KitchenWater.water(pot.getSoupBaseId()) || needsTap(entity, dish))) {
            // 只修改这台厨具的用料预览，不把供水条件写回公共配方。
            return new Dish(dish.id(), dish.kind(), dish.ingredients(), dish.result(), dish.tool(), dish.carrier(),
                    null, dish.flexible(), dish.wet(), dish.stirs());
        }
        return dish;
    }

    @Override
    public boolean allows(ServerLevel level, BlockEntity entity, Dish dish) {
        if (entity instanceof StockpotBlockEntity pot && pot.getStatus() == 1) {
            return KitchenWater.water(pot.getSoupBaseId()) && (waterSoup(dish) || dish.base() == null);
        }
        if (entity instanceof BambooTrayBlockEntity tray) {
            var pos = tray.getBlockPos();
            var tip = PointedDripstoneBlock.findStalactiteTipAboveCauldron(level, pos);
            boolean wet = level.isRainingAt(pos.above()) || tip != null
                    && PointedDripstoneBlock.getCauldronFillFluidType(level, tip) == Fluids.WATER;
            return dish.wet() ? wet : !wet && !level.isRaining() && level.canSeeSky(pos.above());
        }
        return true;
    }

    @Override
    public State condition(ServerLevel level, BlockEntity entity, Dish dish) {
        return switch (entity) {
            case PotBlockEntity pot -> pot.hasHeatSource(level) ? State.IDLE : State.NO_HEAT;
            case StockpotBlockEntity pot -> pot.hasHeatSource(level) ? State.IDLE : State.NO_HEAT;
            case SteamerBlockEntity basket -> basket.hasHeatSource(level) ? State.IDLE : State.NO_HEAT;
            case MillstoneBlockEntity mill -> mill.hasEntity() ? State.IDLE : State.NO_POWER;
            case TeapotBlockEntity tea -> tea.hasHeatSource(level) ? State.IDLE : State.NO_HEAT;
            default -> Kitchen.super.condition(level, entity, dish);
        };
    }

    @Override
    public int stirDelay(BlockEntity entity, Dish dish, int turns) {
        if (!(entity instanceof PotBlockEntity pot) || pot.getStatus() != 1) return 0;
        int remaining = pot.getCurrentTick();
        int needed = Math.max(0, dish.stirs() - turns);
        if (needed == 0) return Math.clamp(remaining, 5, 20);
        // 留足回锅与连续翻炒的时间。短配方不让出下一次操作机会。
        return Math.clamp((remaining - 30) / (needed + 1), 5, 15);
    }

    @Override
    public boolean waiting(BlockEntity entity, Dish dish, int added) {
        if (added != dish.ingredients().size()) return false;
        return switch (entity) {
            case StockpotBlockEntity pot -> pot.getStatus() == 2;
            case SteamerBlockEntity basket -> basket.getBlockState().getValue(SteamerBlock.HAS_LID)
                    && basket.getItems().stream().anyMatch(s -> !s.isEmpty() && dish.ingredients().getFirst().test(s));
            case BambooTrayBlockEntity tray -> tray.getItems().stream().anyMatch(s -> !s.isEmpty() && dish.ingredients().getFirst().test(s));
            case MillstoneBlockEntity mill -> !mill.getInput().isEmpty() && mill.isOutputEmpty();
            case TeapotBlockEntity tea -> tea.getStatus() == 1;
            default -> false;
        };
    }

    @Override
    public boolean idle(ServerLevel level, BlockEntity entity, Dish dish) {
        return switch (entity) {
            case PotBlockEntity pot -> pot.hasHeatSource(level) && pot.getStatus() == 0 && pot.isEmpty()
                    && !pot.getBlockState().getValue(PotBlock.HAS_OIL);
            case StockpotBlockEntity pot -> pot.hasHeatSource(level) && !pot.hasLid() && pot.isEmpty()
                    && (pot.getStatus() == 0 || pot.getStatus() == 1 && KitchenWater.water(pot.getSoupBaseId()));
            case ChoppingBoardBlockEntity board -> !board.hasItemOnBoard();
            case SteamerBlockEntity basket -> basket.hasHeatSource(level) && basket.getItems().stream().allMatch(ItemStack::isEmpty);
            case BambooTrayBlockEntity tray -> tray.isEmpty();
            case MillstoneBlockEntity mill -> mill.hasEntity() && mill.getInput().isEmpty() && mill.isOutputEmpty();
            case TeapotBlockEntity tea -> tea.hasHeatSource(level) && tea.getStatus() == 0 && tea.getInput().isEmpty()
                    && tea.getTeaFluidId().equals(TeapotRecipeSerializer.EMPTY_TEA_FLUID);
            default -> false;
        };
    }

    @Override
    public ItemStack nextInHand(BlockEntity block, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        if (block instanceof PotBlockEntity wok) {
            if (wok.getStatus() == 0 && !wok.getBlockState().getValue(PotBlock.HAS_OIL)) {
                return CookingItems.preview(maid, dish.base());
            }
            if (wok.getStatus() == 2 && dish.carrier() != null) {
                var meal = wok.getResult();
                return CookingItems.servingItem(maid, meal, dish.carrier(), meal.getCount());
            }
        } else if (block instanceof StockpotBlockEntity pot) {
            if (pot.getStatus() == 0) return CookingItems.preview(maid, dish.base());
            if (pot.hasLid() || pot.getStatus() == 2) return ItemStack.EMPTY;
            if (pot.getStatus() == 3) {
                return CookingItems.servingItem(maid, pot.getResult().copyWithCount(1), dish.carrier(), 1);
            }
        } else if (block instanceof TeapotBlockEntity tea) {
            if (tea.getStatus() == 1) return ItemStack.EMPTY;
            if (tea.getStatus() == 2) {
                return CookingItems.servingItem(maid, tea.getResult().copyWithCount(1), dish.carrier(), 1);
            }
            if (tea.getTeaFluidId().equals(TeapotRecipeSerializer.EMPTY_TEA_FLUID)) {
                return CookingItems.preview(maid, dish.base());
            }
        } else if (block instanceof SteamerBlockEntity basket && basket.getBlockState().getValue(SteamerBlock.HAS_LID)) {
            return ItemStack.EMPTY;
        }
        return Kitchen.super.nextInHand(block, maid, dish, plan, added);
    }

    @Override
    public Action step(ServerLevel level, BlockEntity entity, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        var pos = entity.getBlockPos();
        if (entity instanceof SteamerBlockEntity basket) {
            var contents = basket.getItems().stream().filter(s -> !s.isEmpty()).toList();
            boolean lid = basket.getBlockState().getValue(SteamerBlock.HAS_LID);
            if (added == 0) {
                if (!contents.isEmpty() || !basket.hasHeatSource(level)) return ABORT;
                if (lid) return toggleLid(maid, basket, false);
                if (!Kitchen.use(maid, pos, s -> CookingItems.same(plan.getFirst(), s), 1)) return WAIT;
                return basket.getItems().stream().anyMatch(s -> !s.isEmpty()) ? ADDED : ABORT;
            }
            if (contents.size() != 1) return ABORT;
            boolean cooked = contents.getFirst().is(dish.result().getItem());
            if (!cooked && !CookingItems.same(contents.getFirst(), plan.getFirst())) return ABORT;
            if (cooked == lid) return toggleLid(maid, basket, !lid);
            if (!cooked) return WAIT;
            if (CookingItems.checkSpace(maid, contents.getFirst(), null, 0) == FULL) return FULL;
            Kitchen.use(maid, pos, null, 0);
            return basket.getItems().stream().allMatch(ItemStack::isEmpty) ? DONE : WAIT;
        }
        if (entity instanceof BambooTrayBlockEntity tray) {
            if (added == 0) {
                if (!tray.isEmpty()) return ABORT;
                if (!Kitchen.use(maid, pos, s -> CookingItems.same(plan.getFirst(), s), 1)) return WAIT;
                return tray.isEmpty() ? ABORT : ADDED;
            }
            var items = tray.getItems().stream().filter(s -> !s.isEmpty()).toList();
            if (items.size() != 1) return ABORT;
            if (CookingItems.same(items.getFirst(), plan.getFirst())) return WAIT;
            if (!items.getFirst().is(dish.result().getItem())) return ABORT;
            if (CookingItems.checkSpace(maid, items.getFirst(), null, 0) == FULL) return FULL;
            Kitchen.use(maid, pos, null, 0);
            return tray.isEmpty() ? DONE : WAIT;
        }
        if (entity instanceof MillstoneBlockEntity mill) {
            if (added != 0) return MillstoneWork.collect(level, maid, mill, dish);
            if (!idle(level, mill, dish)) return ABORT;
            return MillstoneWork.feed(level, maid, mill, dish, plan.getFirst());
        }
        if (entity instanceof TeapotBlockEntity tea) return TeaService.brew(level, tea, maid, dish, plan.getFirst(), added);
        if (entity instanceof ChoppingBoardBlockEntity board) {
            if (added == 0) {
                if (board.hasItemOnBoard()) return ABORT;
                if (!Kitchen.use(maid, pos, s -> CookingItems.same(plan.getFirst(), s), 1)) return WAIT;
                return board.hasItemOnBoard() ? ADDED : ABORT;
            }
            if (!board.hasItemOnBoard()) return CLEARED;
            if (!CookingItems.same(plan.getFirst(), board.getCurrentCutStack())) return ABORT;
            if (!Kitchen.use(maid, pos, dish.tool(), 1)) return NO_TOOL;
            return board.hasItemOnBoard() ? PROGRESS : DONE;
        }
        if (entity instanceof PotBlockEntity pot) {
            if (!pot.hasHeatSource(level)) return WAIT;
            if (pot.getStatus() == 0) {
                if (!pot.getBlockState().getValue(PotBlock.HAS_OIL)) {
                    if (added != 0 || !pot.isEmpty()) return ABORT;
                    if (!Kitchen.use(maid, pos, dish.base(), 1)) return WAIT;
                    return pot.getBlockState().getValue(PotBlock.HAS_OIL) ? PROGRESS : ABORT;
                }
                if (!valid(pot.getInputs(), plan, added)) return ABORT;
                pot.setAutomationRecipeId(dish.id());
                if (added < plan.size()) {
                    if (!Kitchen.use(maid, pos, s -> CookingItems.same(plan.get(added), s), 1)) return WAIT;
                    return valid(pot.getInputs(), plan, added + 1) ? ADDED : ABORT;
                }
            }
            if (pot.getStatus() < 2) {
                if (!Kitchen.use(maid, pos, dish.tool(), 1)) return NO_TOOL;
                return pot.getStatus() == 1 ? STIRRED : PROGRESS;
            }
            if (pot.getStatus() != 2 || !pot.getResult().is(dish.result().getItem())) return ABORT;
            var space = CookingItems.checkSpace(maid, pot.getResult(), dish.carrier(), pot.getResult().getCount());
            if (space != DONE) return space;
            var serve = dish.carrier() == null ? dish.tool() : dish.carrier();
            if (!Kitchen.use(maid, pos, serve, dish.carrier() == null ? 1 : Math.max(1, pot.getResult().getCount()))) {
                return dish.carrier() == null ? NO_TOOL : NO_VESSEL;
            }
            return pot.getStatus() == 0 ? DONE : WAIT;
        }
        if (entity instanceof StockpotBlockEntity pot) {
            if (!pot.hasHeatSource(level)) return WAIT;
            switch (pot.getStatus()) {
                case 0 -> {
                    if (added != 0 || pot.hasLid() || !pot.isEmpty()) return ABORT;
                    if (!Kitchen.use(maid, pos, dish.base(), 1)) return WAIT;
                    return pot.getStatus() == 1 ? PROGRESS : ABORT;
                }
                case 1 -> {
                    if (pot.hasLid()) return WAIT;
                    if (!(dish.base() instanceof SoupBase base) || !base.id().equals(pot.getSoupBaseId())
                            || !valid(pot.getInputs(), plan, added)) return ABORT;
                    pot.setAutomationRecipeId(dish.id());
                    if (added < plan.size()) {
                        if (!Kitchen.use(maid, pos, s -> CookingItems.same(plan.get(added), s), 1)) return WAIT;
                        return valid(pot.getInputs(), plan, added + 1) ? ADDED : ABORT;
                    }
                    if (!Kitchen.use(maid, pos, dish.tool(), 1)) return NO_TOOL;
                    return pot.hasLid() ? PROGRESS : WAIT;
                }
                case 2 -> { return WAIT; }
                case 3 -> {
                    if (!pot.getResult().is(dish.result().getItem())) return ABORT;
                    if (pot.hasLid()) {
                        if (CookingItems.checkSpace(maid, new ItemStack(ModItems.STOCKPOT_LID), null, 0) == FULL) return FULL;
                        Kitchen.use(maid, pos, null, 0);
                        return pot.hasLid() ? WAIT : PROGRESS;
                    }
                    var space = CookingItems.checkSpace(maid, pot.getResult().copyWithCount(1), dish.carrier(), 1);
                    if (space != DONE) return space;
                    int before = pot.getTakeoutCount();
                    if (!Kitchen.use(maid, pos, dish.carrier(), 1)) return NO_VESSEL;
                    if (pot.getStatus() == 0 || pot.getTakeoutCount() <= 0) return DONE;
                    return pot.getTakeoutCount() < before ? SERVED : WAIT;
                }
                default -> { return ABORT; }
            }
        }
        return ABORT;
    }

    private static Action toggleLid(EntityMaid maid, SteamerBlockEntity basket, boolean lid) {
        CookingItems.use(maid, basket.getBlockPos(), null, 0, true);
        return basket.getBlockState().getValue(SteamerBlock.HAS_LID) == lid ? PROGRESS : ABORT;
    }

    private static boolean valid(List<ItemStack> inputs, List<ItemStack> plan, int count) {
        int i = 0;
        for (var stack : inputs) {
            if (stack.isEmpty()) continue;
            if (i >= count || !CookingItems.same(plan.get(i++), stack)) return false;
        }
        return i == count;
    }
}
