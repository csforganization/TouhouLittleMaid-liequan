package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkGrip;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Predicate;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.AddonKitchen.read;
import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

/** 酒馆的三层酒桶。仅读取配方与实物，开盖、装桶、酿造、品质和龙头计时都交给原模组。 */
final class TavernKitchen implements Kitchen {
    static final int BUCKETS = 4;
    static final int PORTION = 16;
    private static final Identifier TAP = Identifier.parse("kaleidoscope_tavern:tap");
    private static final ClassValue<MethodHandle> SLOTS = new ClassValue<>() {
        @Override
        protected MethodHandle computeValue(Class<?> type) {
            try {
                return MethodHandles.publicLookup().findVirtual(type, "getStackInSlot",
                        MethodType.methodType(ItemStack.class, int.class));
            } catch (ReflectiveOperationException missing) {
                // 某些版本用匿名子类限制单格上限，只能经公开父类读取。
                var parent = type.getSuperclass();
                if (parent != null && parent != Object.class) return get(parent);
                throw new LinkageError("No tavern inventory accessor", missing);
            }
        }
    };

    private static final ClassValue<MethodHandle> FILL = new ClassValue<>() {
        @Override
        protected MethodHandle computeValue(Class<?> type) {
            try {
                return MethodHandles.publicLookup().findVirtual(type, "getFilledStack",
                        MethodType.methodType(ItemStack.class, int.class));
            } catch (ReflectiveOperationException missing) {
                throw new LinkageError("Missing tavern bottle accessor", missing);
            }
        }
    };

    static Dish describe(Identifier id, Recipe<?> recipe) {
        var liquid = (Fluid) read(recipe, "fluid");
        var bucket = liquid.getBucket();
        var result = (Item) read(recipe, "result");
        var carrier = (Ingredient) read(recipe, "carrier");
        var ingredients = (List<?>) read(recipe, "requiredIngredients");
        int count = (int) read(recipe, "resultCount");
        if (bucket == Items.AIR || ingredients.size() > 4 || carrier.isEmpty() || count <= 0
                || !(result instanceof BlockItem) || carrier.items().noneMatch(i -> i.value() instanceof BlockItem)) return null;
        // 只有可放置、带品质的酒瓶才能由龙头原样交付。普通物品或特殊容器不走此流程。
        try {
            FILL.get(result.getClass());
        } catch (LinkageError unsupported) {
            return null;
        }
        var required = new ArrayList<>(Collections.nCopies(BUCKETS, Ingredient.of(bucket)));
        for (var item : ingredients) required.add((Ingredient) item);
        var made = new ItemStack(result, (int) Math.min(result.getDefaultMaxStackSize(), (long) PORTION * count));
        return new Dish(id, Kind.TAVERN_BARREL, required, made, null, carrier, null, false);
    }

    /** 桶口一次只接受一格同组件的 16 件配料。先合并散放在盒袋中的同类栈，再按整份分配标签。 */
    static List<ItemStack> allocate(List<ItemStack> inventory, Dish dish, List<Predicate<ItemStack>> demands, boolean partial) {
        int end = dish.ingredients().size();
        if (end == BUCKETS) return CookingItems.allocate(inventory, demands, partial);
        var stock = new LinkedHashMap<ItemVariant, ItemStack>();
        for (var stack : inventory) {
            if (stack.isEmpty()) continue;
            var first = stock.putIfAbsent(ItemVariant.of(stack), stack.copy());
            if (first != null) first.grow(stack.getCount());
        }
        var groups = new ArrayList<ItemStack>();
        for (var stack : stock.values()) {
            if (stack.getMaxStackSize() >= PORTION && stack.getCount() >= PORTION)
                groups.add(stack.copyWithCount(stack.getCount() / PORTION));
        }
        var solids = CookingItems.allocate(groups, demands.subList(BUCKETS, end), partial);
        if (solids.isEmpty()) return List.of();
        var units = new ArrayList<>(demands);
        units.subList(BUCKETS, end).clear();
        for (var stack : solids) {
            if (stack.isEmpty()) continue;
            stack.setCount(PORTION);
            stock.get(ItemVariant.of(stack)).shrink(PORTION);
        }
        var singles = CookingItems.allocate(new ArrayList<>(stock.values()), units, partial);
        if (singles.isEmpty()) return List.of();
        var plan = new ArrayList<>(singles);
        plan.addAll(BUCKETS, solids);
        return plan;
    }

    static List<ItemStack> leftovers(List<ItemStack> inventory, List<ItemStack> plan) {
        var remaining = new ArrayList<ItemStack>();
        for (var stack : inventory) if (stack.getMaxStackSize() >= PORTION) remaining.add(stack.copy());
        for (var stack : plan) if (!stack.isEmpty()) CookingItems.consume(remaining, stack);
        return CookingItems.compact(remaining);
    }

    static BlockPos origin(Level level, BlockPos pos, BlockState state) {
        var definition = state.getBlock().getStateDefinition();
        var index = definition.getProperty("index");
        var layer = definition.getProperty("layer");
        if (index == null || layer == null || !(state.getValue(index) instanceof Integer cell)
                || cell < 0 || cell > 8 || !(state.getValue(layer) instanceof AttachFace face)) return pos;
        int y = face == AttachFace.CEILING ? 2 : face == AttachFace.WALL ? 1 : 0;
        var center = pos.offset(1 - cell % 3, -y, 1 - cell / 3);
        return level.isLoaded(center) && Kind.TAVERN_BARREL.matches(level.getBlockEntity(center)) ? center : pos;
    }

    private static ItemStack stack(Object inventory, int slot) {
        try {
            return (ItemStack) SLOTS.get(inventory.getClass()).invoke(inventory, slot);
        } catch (Error | RuntimeException e) {
            throw e;
        } catch (Throwable failure) {
            throw new LinkageError("Missing tavern inventory", failure);
        }
    }

    private static int quality(BlockEntity barrel) {
        return (int) read(barrel, "getBrewLevel");
    }

    static boolean readyForLiquid(ServerLevel level, BlockEntity barrel, List<ItemStack> plan, int added) {
        return added < BUCKETS && added < plan.size() && open(barrel) && quality(barrel) == 0
                && accessible(level, barrel) && intact(barrel, plan, added);
    }

    private static boolean open(BlockEntity barrel) {
        return (boolean) read(barrel, "isOpen");
    }

    private static Direction facing(BlockEntity barrel) {
        return barrel.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
    }

    private static BlockPos tap(BlockEntity barrel) {
        return barrel.getBlockPos().above().relative(facing(barrel), 2);
    }

    private static boolean attached(ServerLevel level, BlockEntity barrel, BlockPos pos) {
        if (!level.isLoaded(pos)) return false;
        var state = level.getBlockState(pos);
        return TAP.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()))
                && state.getValue(BlockStateProperties.HORIZONTAL_FACING) == facing(barrel)
                && barrel.getBlockPos().equals(Kind.station(level, pos.relative(facing(barrel).getOpposite())));
    }

    private static boolean intact(BlockEntity barrel, List<ItemStack> plan, int added) {
        var tank = read(barrel, "getFluid");
        if ((int) read(tank, "getFluidAmountMb") != 1000 * Math.min(added, BUCKETS)
                || added != 0 && !plan.getFirst().is(((Fluid) read(tank, "getFluid")).getBucket())) return false;
        var contents = read(barrel, "getIngredient");
        for (int i = 0; i < 4; i++) {
            var actual = stack(contents, i);
            if (BUCKETS + i < added ? !ItemStack.matches(actual, plan.get(BUCKETS + i)) : !actual.isEmpty()) return false;
        }
        return true;
    }

    /** 选女仆这边露出的上沿，不跨过另一只桶、墙或天花板。 */
    static BlockPos rim(EntityMaid maid, Vec3 eye, BlockPos lid) {
        var level = maid.level();
        var origin = lid.below(2);
        for (int i = 0; i < 4; i++) {
            var face = Direction.from2DDataValue(i);
            var edge = lid.relative(face);
            var target = Vec3.atCenterOf(edge).relative(face, 0.45).add(0, 0.35, 0);
            if (target.distanceToSqr(eye) > 16 || !level.isLoaded(edge) || !maid.isWithinHome(edge)
                    || !origin.equals(Kind.station(level, edge))) continue;
            if (MaidInteraction.visible(maid, eye, edge, target)) return edge;
        }
        return null;
    }

    @Override
    public boolean idle(ServerLevel level, BlockEntity barrel, Dish dish) {
        return quality(barrel) == 0 && stack(read(barrel, "getOutput"), 0).isEmpty() && intact(barrel, List.of(), 0);
    }

    @Override
    public boolean allows(ServerLevel level, BlockEntity barrel, Dish dish) {
        return accessible(level, barrel);
    }

    private static boolean accessible(ServerLevel level, BlockEntity barrel) {
        var lid = barrel.getBlockPos().above(2);
        return barrel.getBlockPos().equals(Kind.station(level, lid)) && level.getBlockState(lid.above()).isAir();
    }

    @Override
    public ItemStack nextInHand(BlockEntity barrel, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        if (added < plan.size() && open(barrel)) return CookingItems.preview(maid, plan.get(added));
        return ItemStack.EMPTY;
    }

    @Override
    public Action step(ServerLevel level, BlockEntity barrel, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        if (quality(barrel) != 0 || !intact(barrel, plan, added) || !allows(level, barrel, dish)) return ABORT;
        var lid = barrel.getBlockPos().above(2);
        if (!open(barrel)) {
            if (added != 0 || !Kitchen.use(maid, lid, null, 0)) return ABORT;
            return open(barrel) ? PROGRESS : ABORT;
        }
        if (added == plan.size()) {
            var edge = rim(maid, maid.getEyePosition(), lid);
            if (edge == null || !Kitchen.use(maid, edge, null, 0)) return ABORT;
            return open(barrel) ? ABORT : SEALED;
        }
        var unit = plan.get(added);
        if (!Kitchen.use(maid, lid, s -> CookingItems.same(s, unit), unit.getCount())) return WAIT;
        return intact(barrel, plan, added + 1) ? ADDED : ABORT;
    }

    // 在桶上存放的酒由酒馆维护，只记女仆自己已放瓶、已开龙头这两项尚未完成的操作。
    static final class Batch {
        int desired = 6;
        int phase;
        int remaining;
        int levelBefore;
        BlockPos outlet;

        private boolean matches(BlockEntity barrel, Dish dish) {
            var output = stack(read(barrel, "getOutput"), 0);
            return quality(barrel) > 0 && dish.id().equals(read(barrel, "getRecipeId"))
                    && output.is(dish.result().getItem()) && !open(barrel);
        }

        State check(ServerLevel level, BlockEntity barrel, Dish dish, List<ItemStack> plan) {
            var pos = tap(barrel);
            if (outlet != null && !pos.equals(outlet)) return State.INTERRUPTED;
            if (phase == 0 && quality(barrel) == 0) {
                return !open(barrel) && intact(barrel, plan, plan.size()) ? State.AGING : State.INTERRUPTED;
            }
            var count = stack(read(barrel, "getOutput"), 0).getCount();
            boolean last = phase == 2 && remaining == 1 && count == 0 && quality(barrel) == 0;
            if (!last && !matches(barrel, dish)) return State.INTERRUPTED;
            if (phase == 0 && quality(barrel) < desired) return State.AGING;
            if (!attached(level, barrel, pos)) return State.NEED_TAP;
            if (KitchenWater.open(level, pos)) return State.BOTTLING;
            var below = level.getBlockState(pos.below());
            if (phase == 0) {
                var support = pos.below(2);
                return below.isAir() && level.getBlockState(support).isFaceSturdy(level, support, Direction.UP)
                        ? State.IDLE : State.BOTTLE_SPACE;
            }
            if (phase == 1) {
                if (count != remaining || !dish.carrier().test(below.getBlock().asItem().getDefaultInstance())) return State.INTERRUPTED;
                return quality(barrel) < desired ? State.AGING : State.IDLE;
            }
            // 龙头可能触发联动提供的免消耗事件。只领取自己开过龙头的这一瓶。
            return (count == remaining - 1 || count == remaining) && below.getBlock().asItem() == dish.result().getItem()
                    ? State.IDLE : State.INTERRUPTED;
        }

        int delay(BlockEntity barrel) {
            if (quality(barrel) == 0) return 40;
            return Math.clamp((int) read(barrel, "getBrewTime"), 80, 600);
        }

        BlockPos target(BlockEntity barrel) {
            return phase == 1 ? tap(barrel) : tap(barrel).below();
        }

        ItemStack nextBottle(BlockEntity barrel, EntityMaid maid, Dish dish) {
            return CookingItems.servingItem(maid, serving(dish, quality(barrel)), dish.carrier(), 1);
        }

        Action serve(ServerLevel level, BlockEntity barrel, EntityMaid maid, Dish dish) {
            var pos = tap(barrel);
            var below = pos.below();
            if (phase == 0) {
                var vessel = CookingItems.preview(maid, dish.carrier());
                if (!(vessel.getItem() instanceof BlockItem bottle)) return NO_VESSEL;
                if (!level.getBlockState(below).isAir() || !level.getBlockState(below.below()).isFaceSturdy(level, below.below(), Direction.UP)) return WAIT;
                var space = CookingItems.checkSpace(maid, serving(dish, quality(barrel)), dish.carrier(), 1);
                if (space != DONE) return space;
                if (!WorkGrip.draw(maid, vessel, 1)) return NO_VESSEL;
                var held = maid.equippedMainHand();
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(below), Direction.UP, below.below(), false);
                var result = held;
                try {
                    result = MaidInteraction.perform(maid, below, held, false, player ->
                            held.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)));
                } finally {
                    WorkGrip.afterUse(maid, held, result);
                    WorkGrip.release(maid);
                }
                if (!level.getBlockState(below).is(bottle.getBlock()) || !result.isEmpty()) return WAIT;
                WorkHand.swing(maid, InteractionHand.MAIN_HAND);
                remaining = stack(read(barrel, "getOutput"), 0).getCount();
                levelBefore = quality(barrel);
                outlet = pos;
                phase = 1;
                return PLACED;
            }
            if (phase == 1) {
                // 玩家可以在摆瓶之后调高目标。以真正开阀时的品质校验成品。
                levelBefore = quality(barrel);
                if (levelBefore < desired) return WAIT;
                if (!Kitchen.use(maid, pos, null, 0) || !KitchenWater.open(level, pos)) return ABORT;
                phase = 2;
                return TAPPED;
            }
            var block = level.getBlockEntity(below);
            if (block == null) return ABORT;
            var items = (List<?>) read(block, "getItems");
            ItemStack actual = ItemStack.EMPTY;
            for (var item : items) {
                if (!(item instanceof ItemStack drink) || drink.isEmpty()) continue;
                if (!actual.isEmpty() || !drink.is(dish.result().getItem()) || drink.getCount() != 1) return ABORT;
                actual = drink;
            }
            if (actual.isEmpty() || levelBefore < 1
                    || !ItemStack.isSameItemSameComponents(actual, serving(dish, levelBefore))
                    && !ItemStack.isSameItemSameComponents(actual, serving(dish, Math.min(levelBefore + 1, 6)))) return ABORT;
            if (CookingItems.checkSpace(maid, actual, null, 0) == FULL) return FULL;
            if (!Kitchen.use(maid, below, null, 0) || !level.isEmptyBlock(below)) return ABORT;
            phase = 0;
            return quality(barrel) == 0 ? DONE : BOTTLED;
        }
    }

    private static ItemStack serving(Dish dish, int quality) {
        var item = dish.result().getItem();
        try {
            return (ItemStack) FILL.get(item.getClass()).invoke(item, quality);
        } catch (Error | RuntimeException failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new LinkageError("Cannot read tavern bottle", failure);
        }
    }
}
