package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.AddonKitchen.read;
import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

/** 火锅附属的案板和石磨。只调用原方块交互，保留工具耐久、实际研磨进度及相邻木桶的自动接液。 */
final class HotpotKitchen implements Kitchen {
    static Dish describe(Identifier id, Recipe<?> recipe, String type) {
        if (!type.equals("pounding") && !type.equals("stone_mill")) return null;
        var ingredient = (Ingredient) read(recipe, "ingredient");
        var result = (ItemStack) read(recipe, "result");
        if (type.equals("pounding")) {
            var pin = BuiltInRegistries.ITEM.getOptional(Identifier.parse("orients_hotpot_chronicles:rolling_pin"));
            return pin.map(item -> new Dish(id, Kind.POUNDING, List.of(ingredient), result.copy(),
                    Ingredient.of(item), null, null, false)).orElse(null);
        }
        int count = (int) read(recipe, "ingredientCount");
        boolean wet = (boolean) read(recipe, "requiresWater");
        var vessel = (Optional<?>) read(recipe, "container");
        // 湿磨豆浆使用加水后退回的桶。其他盛具不猜测交互方式。
        if (count < 1 || count > 32 || (wet ? vessel.orElse(null) != Items.BUCKET : vessel.isPresent())) return null;
        return new Dish(id, Kind.STONE_MILL, Collections.nCopies(count, ingredient), result.copy(), null, null,
                wet ? Ingredient.of(Items.WATER_BUCKET) : null, false, wet);
    }

    @Override
    public Dish atStation(BlockEntity block, Dish dish) {
        if (dish.wet() && (int) read(block, "waterUses") > 0) {
            return new Dish(dish.id(), dish.kind(), dish.ingredients(), dish.result(), null,
                    Ingredient.of(Items.BUCKET), null, false, true);
        }
        return dish;
    }

    private static ItemStack stack(BlockEntity block, String getter) {
        return (ItemStack) read(block, getter);
    }

    static int millInputCount(BlockEntity block) {
        return stack(block, "input").getCount();
    }

    @Override
    public boolean idle(ServerLevel level, BlockEntity block, Dish dish) {
        return dish.kind() == Kind.POUNDING ? stack(block, "item").isEmpty() && stack(block, "storedKnife").isEmpty()
                : stack(block, "input").isEmpty() && stack(block, "troughResult").isEmpty();
    }

    @Override
    public ItemStack nextInHand(BlockEntity block, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        if (dish.wet()) {
            if (!stack(block, "troughResult").isEmpty()) return CookingItems.preview(maid, s -> s.is(Items.BUCKET));
            if ((int) read(block, "waterUses") == 0) return CookingItems.preview(maid, dish.base());
        }
        return Kitchen.super.nextInHand(block, maid, dish, plan, added);
    }

    @Override
    public Action step(ServerLevel level, BlockEntity block, EntityMaid maid, Dish dish, List<ItemStack> plan, int added) {
        var pos = block.getBlockPos();
        boolean pound = dish.kind() == Kind.POUNDING;
        var getter = pound ? "item" : "input";
        var current = stack(block, getter);
        if (!pound && !stack(block, "troughResult").isEmpty()) {
            if (added != plan.size() || !current.isEmpty() || !dish.wet()
                    || !ItemStack.matches(stack(block, "troughResult"), dish.result())) return ABORT;
            var bucket = Ingredient.of(Items.BUCKET);
            var room = CookingItems.checkSpace(maid, dish.result(), bucket, 1);
            if (room != DONE) return room;
            if (!Kitchen.use(maid, pos, bucket, 1)) return NO_VESSEL;
            return stack(block, "troughResult").isEmpty() ? DONE : ABORT;
        }
        if (current.getCount() != added || added > 0 && !CookingItems.same(current, plan.getFirst())) return ABORT;
        if (dish.wet() && (int) read(block, "waterUses") == 0) {
            if (!Kitchen.use(maid, pos, dish.base(), 1)) return WAIT;
            return (int) read(block, "waterUses") > 0 ? PROGRESS : ABORT;
        }
        if (added < plan.size()) {
            // 火锅附属的石磨一次接收一份配方。旧工单可能已放入部分原料，只补足余量。
            var input = plan.get(added);
            int count = pound ? 1 : plan.size() - added;
            for (int i = 0; i < plan.size(); i++) if (!CookingItems.same(plan.get(i), input)) return ABORT;
            if (!Kitchen.use(maid, pos, s -> CookingItems.same(input, s), count)) return WAIT;
            var after = stack(block, getter);
            return after.getCount() > added && after.getCount() <= plan.size() && CookingItems.same(after, input) ? ADDED : ABORT;
        }
        if (!dish.wet() && CookingItems.checkSpace(maid, dish.result(), null, 0) != DONE) return FULL;
        String counter = pound ? "pounds" : "turns";
        int before = (int) read(block, counter);
        if (!Kitchen.use(maid, pos, dish.tool(), 1)) return NO_TOOL;
        if (!stack(block, getter).isEmpty()) return (int) read(block, counter) > before ? PROGRESS : ABORT;
        return !pound && !stack(block, "troughResult").isEmpty() ? PROGRESS : DONE;
    }
}
