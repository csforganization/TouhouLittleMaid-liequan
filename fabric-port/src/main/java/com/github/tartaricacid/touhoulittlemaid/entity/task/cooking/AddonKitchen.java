package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

/** 附属模组不参与编译依赖。只调用对应配方和方块公开的接口，接口不可用时关闭该厨具。 */
final class AddonKitchen implements Kitchen {
    private static final ClassValue<Map<String, Method>> GETTERS = new ClassValue<>() {
        @Override
        protected Map<String, Method> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    static Object read(Object source, String getter) {
        try {
            var type = source.getClass();
            var method = GETTERS.get(type).computeIfAbsent(getter, name -> {
                try {
                    return type.getMethod(name);
                } catch (NoSuchMethodException missing) {
                    throw unavailable(missing);
                }
            });
            return method.invoke(source);
        } catch (ReflectiveOperationException e) {
            throw unavailable(e);
        }
    }

    private static LinkageError unavailable(ReflectiveOperationException failure) {
        if (failure instanceof InvocationTargetException invocation && invocation.getCause() instanceof RuntimeException problem) {
            throw problem;
        }
        return new LinkageError("Missing optional kitchen method", failure);
    }

    static List<Ingredient> ingredients(Recipe<?> recipe) {
        return ((List<?>) read(recipe, "getIngredients")).stream().map(Ingredient.class::cast).toList();
    }

    static Dish describe(Identifier id, Recipe<?> recipe) {
        var type = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
        if (type == null) return null;
        return switch (type.toString()) {
            case "ubesdelight:baking_mat" -> new Dish(id, Kind.MAT, ingredients(recipe),
                    ((ItemStackTemplate) read(recipe, "getMandatoryResult")).create(),
                    (Ingredient) read(recipe, "getTool"), null, null, false);
            case "kaleidoscope_chinesefood:pickle_jar" -> {
                var result = (ItemStack) read(recipe, "getOutput");
                var container = result.getCraftingRemainder();
                // 原坛每格必须装满四件。配方里的数量和产出表示一份，实际发酵四份。
                var batch = ingredients(recipe).stream().flatMap(i -> Collections.nCopies(4, i).stream()).toList();
                yield new Dish(id, Kind.PICKLE, batch, result.copyWithCount(Math.min(16, result.getCount() * 4)), null,
                        container == null ? null : Ingredient.of(container.item().value()), null, false);
            }
            case "kaleidoscope_tavern:pressing_tub" -> {
                int amount = (int) read(recipe, "getFluidAmount");
                if (amount <= 0 || 1000 % amount != 0 || 1000 / amount > 32) yield null;
                var fruit = (Ingredient) read(recipe, "getIngredient");
                yield new Dish(id, Kind.PRESS, Collections.nCopies(1000 / amount, fruit),
                        (ItemStack) read(recipe, "getResult"), null, Ingredient.of(Items.BUCKET), null, false);
            }
            default -> null;
        };
    }

    static boolean flag(BlockEntity entity, String name) {
        var state = entity.getBlockState();
        var property = state.getBlock().getStateDefinition().getProperty(name);
        if (property == null) throw new LinkageError("Missing kitchen state " + name);
        return Boolean.TRUE.equals(state.getValue(property));
    }

    @Override
    public boolean waiting(BlockEntity entity, Dish dish, int added) {
        return dish.kind() == Kind.PICKLE && flag(entity, "fermenting");
    }

    @Override
    public boolean idle(ServerLevel level, BlockEntity entity, Dish dish) {
        return switch (dish.kind()) {
            case MAT -> (boolean) read(entity, "isEmpty") && !flag(entity, "processing");
            case PICKLE -> entity instanceof Container jar && jar.isEmpty() && !flag(entity, "fermenting");
            case PRESS -> entity instanceof Container tub && !flag(entity, "tilt") && tub.isEmpty()
                    && (int) read(entity, "getFluidAmount") == 0;
            default -> false;
        };
    }

    @Override
    public ItemStack nextInHand(BlockEntity block, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        if (dish.kind() == Kind.PICKLE && (!flag(block, "open") || added == plan.size()
                && ((Container) block).countItem(dish.result().getItem()) == 0)) return ItemStack.EMPTY;
        if (dish.kind() == Kind.PRESS && !((Container) block).isEmpty()) return ItemStack.EMPTY;
        if ((dish.kind() == Kind.PRESS || dish.kind() == Kind.PICKLE) && added >= plan.size()) {
            return CookingItems.servingItem(maid, dish.result(), dish.carrier(), 1);
        }
        return Kitchen.super.nextInHand(block, maid, dish, plan, added);
    }

    @Override
    public Action step(ServerLevel level, BlockEntity entity, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        return switch (dish.kind()) {
            case MAT -> bake(entity, maid, dish, plan, added);
            case PICKLE -> pickle(entity, (Container) entity, maid, dish, plan, added);
            case PRESS -> PressingWork.step(level, entity, maid, dish, plan, added);
            default -> ABORT;
        };
    }

    private static Action bake(BlockEntity mat, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        var pos = mat.getBlockPos();
        if (added < plan.size()) {
            var slots = (List<?>) read(mat, "getItems");
            if (flag(mat, "processing") || slots.size() < plan.size()) return ABORT;
            for (int i = 0; i < slots.size(); i++) {
                var actual = (ItemStack) slots.get(i);
                if (i < added ? !CookingItems.same(actual, plan.get(i)) : !actual.isEmpty()) return ABORT;
            }
            if (!Kitchen.use(maid, pos, s -> CookingItems.same(s, plan.get(added)), 1)) return WAIT;
            var stored = (ItemStack) ((List<?>) read(mat, "getItems")).get(added);
            return CookingItems.same(plan.get(added), stored) ? ADDED : ABORT;
        }
        if ((boolean) read(mat, "isEmpty")) return ABORT;
        if (!Kitchen.use(maid, pos, dish.tool(), 1)) return NO_TOOL;
        if ((boolean) read(mat, "isEmpty")) return DONE;
        return flag(mat, "processing") ? PROGRESS : ABORT;
    }

    private static Action pickle(BlockEntity block, Container jar, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        var pos = block.getBlockPos();
        if (flag(block, "fermenting")) return added == plan.size() ? WAIT : ABORT;
        boolean open = flag(block, "open");
        if (added < plan.size()) {
            if (size(jar) != added) return ABORT;
            if (!open) {
                CookingItems.use(maid, pos, null, 0, true);
                return flag(block, "open") ? PROGRESS : ABORT;
            }
            if (!Kitchen.use(maid, pos, s -> CookingItems.same(s, plan.get(added)), 1)) return WAIT;
            return size(jar) == added + 1 ? ADDED : ABORT;
        }
        if (jar.isEmpty()) return ABORT;
        if (jar.countItem(dish.result().getItem()) == size(jar)) {
            if (!open) {
                CookingItems.use(maid, pos, null, 0, true);
                return flag(block, "open") ? PROGRESS : ABORT;
            }
            var space = CookingItems.checkSpace(maid, dish.result(), dish.carrier(), 1);
            if (space != DONE) return space;
            int before = size(jar);
            if (!Kitchen.use(maid, pos, dish.carrier(), 1)) return NO_VESSEL;
            return jar.isEmpty() ? DONE : size(jar) < before ? SERVED : WAIT;
        }
        if (!open || size(jar) != plan.size()) return ABORT;
        CookingItems.use(maid, pos, null, 0, true);
        return flag(block, "fermenting") ? PROGRESS : ABORT;
    }

    private static int size(Container inventory) {
        int count = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) count += inventory.getItem(i).getCount();
        return count;
    }
}
