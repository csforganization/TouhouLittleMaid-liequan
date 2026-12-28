package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.ysbbbbbb.kaleidoscopecookery.item.TransmutationLunchBagItem;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFeedOwner;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskGrass;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.DefaultMaidWorkMeal;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.DefaultMaidHealSelfMeal;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.DefaultMaidHomeMeal;
import net.minecraft.world.InteractionHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MealItems;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class PackMealProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_sample").requires(source -> source.getEntity() == null).executes(ctx -> {
                    try {
                        test(ctx.getSource().getLevel());
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                })));
    }

    private static void test(ServerLevel level) {
        var failures = new ArrayList<String>();
        var maid = new EntityMaid(level);
        maid.snapTo(6, 80, 6, 0, 0);
        var owner = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "SampleOwner"));
        var feed = new TaskFeedOwner();
        for (String id : List.of("kaleidoscope_tavern:wine", "kaleidoscope_orchard:apple_wine",
                "kaleidoscope_world_liquor:bombay_sapphire_gin", "drinkbeer:beer_mug")) {
            var item = BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).orElseThrow();
            for (LivingEntity user : List.of(maid, owner)) {
                var stack = new ItemStack(item);
                owner.getFoodData().setFoodLevel(10);
                boolean valid = MealItems.isDrink(stack) && DefaultMaidWorkMeal.isWorkMeal(stack)
                        && feed.isFood(stack, owner) && stack.getUseDuration(user) > 0;
                ItemStack left = user == maid ? stack.finishUsingItem(level, maid) : feed.feed(stack, owner);
                System.out.println("Sample drink " + id + " " + (user == maid ? "maid" : "owner") + " -> " + left + " valid=" + valid);
                if (!valid || left.is(item)) failures.add(id);
            }
        }
        // Teacups use their own timed finish callback, including when there is no FOOD component.
        for (String id : List.of("kaleidoscope_cookery:flower_tea", "kaleidoscope_cookery:oolong",
                "kaleidoscope_cookery:barley_tea", "kaleidoscope_cookery:tieguanyin", "kaleidoscope_cookery:biluochun",
                "kaleidoscope_cookery:sakura_fubuki", "kaleidoscope_cookery:butter_tea", "kaleidoscope_cookery:clay_pot_milk_tea",
                "kaleidoscope_chinesefood:dianhong_tea", "kaleidoscope_chinesefood:hk_milk_tea",
                "kaleidoscope_end:chorus_flower_tea", "kaleidoscope_end:ender_mint_tea", "kaleidoscope_end:void_tea",
                "kaleidoscope_end:ender_dragon_tea", "kaleidoscope_orchard:mangosteen_tea", "kaleidoscope_orchard:lychee_cherry_tea",
                "kaleidoscope_cookery:mystery_tea", "kaleidoscope_world_liquor:cool_tea", "smc:ice_tea",
                "kaleidoscope_world_liquor:long_island_iced_tea", "ubesdelight:milk_tea_ube")) {
            var tea = BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).orElseThrow().getDefaultInstance();
            owner.getFoodData().setFoodLevel(10);
            boolean valid = MealItems.isDrink(tea) && DefaultMaidWorkMeal.isWorkMeal(tea) && DefaultMaidHomeMeal.isHomeMeal(tea)
                    && DefaultMaidHealSelfMeal.isHealMeal(tea) && feed.isFood(tea, owner) && tea.getUseDuration(maid) > 0;
            var drinker = new EntityMaid(level);
            drinker.snapTo(6, 80, 6, 0, 0);
            drinker.setItemInHand(InteractionHand.MAIN_HAND, tea.copy());
            new DefaultMaidWorkMeal().onMaidEat(drinker, drinker.getMainHandItem(), InteractionHand.MAIN_HAND);
            for (int i = 0; i <= tea.getUseDuration(drinker) && drinker.isUsingItem(); i++) drinker.tick();
            ItemStack returned = drinker.getMainHandItem();
            ItemStack fed = feed.feed(tea.copy(), owner);
            System.out.println("Sample tea " + id + " maid=" + returned + " owner=" + fed + " valid=" + valid);
            if (!valid || returned.is(tea.getItem()) || fed.is(tea.getItem()) || drinker.isUsingItem()
                    || !ItemStack.matches(returned, fed) || returned.getCount() > 1) failures.add(id);
            owner.removeAllEffects();
        }
        for (String id : List.of("kaleidoscope_cookery:empty_cup", "kaleidoscope_cookery:fresh_tea_leaves",
                "kaleidoscope_cookery:oolong_tea_bag", "kaleidoscope_cookery:teapot", "minecraft:potion")) {
            var ingredient = BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).orElseThrow().getDefaultInstance();
            if (MealItems.isDrink(ingredient) || feed.isFood(ingredient, owner) || DefaultMaidWorkMeal.isWorkMeal(ingredient)) failures.add(id);
        }
        var bag = BuiltInRegistries.ITEM.getOptional(Identifier.parse("kaleidoscope_cookery:transmutation_lunch_bag")).orElseThrow().getDefaultInstance();
        var food = TransmutationLunchBagItem.getItems(bag);
        food.setStackInSlot(0, new ItemStack(net.minecraft.world.item.Items.BREAD, 3));
        TransmutationLunchBagItem.setItems(bag, food);
        ServerConfig.ALLOW_LUNCH_BAG.set(false);
        if (DefaultMaidWorkMeal.isWorkMeal(bag) || feed.isFood(bag, owner)) failures.add("disabled bag");
        ServerConfig.ALLOW_LUNCH_BAG.set(true);
        maid.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, bag);
        maid.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
        int ticks = bag.getUseDuration(maid);
        for (int i = 0; i <= ticks && maid.isUsingItem(); i++) maid.tick();
        if (TransmutationLunchBagItem.getItems(maid.getMainHandItem()).getStackInSlot(0).getCount() != 2) {
            failures.add("lunch bag did not consume exactly one");
        }
        owner.getFoodData().setFoodLevel(14);
        if (!feed.isFood(bag, owner) || feed.feed(bag, owner).isEmpty() || owner.getFoodData().getFoodLevel() <= 14) {
            failures.add("owner bag");
        }
        maid.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        var farm = new TaskNormalFarm();
        var base = new BlockPos(6, 79, 6);
        for (String id : List.of("kaleidoscope_cookery:rice", "kaleidoscope_cookery:wild_rice", "farmersdelight:rice",
                "farmersdelight:tomato_seeds", "farmersdelight:onion", "kaleidoscope_cookery:lettuce_seed",
                "ubesdelight:ginger", "ubesdelight:ube", "ubesdelight:lemongrass_seeds",
                "kaleidoscope_grilling:canola_seeds", "kaleidoscope_tavern:grapevine")) {
            for (int i = 3; i > 0; i--) level.setBlockAndUpdate(base.above(i), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(base, Blocks.FARMLAND.defaultBlockState());
            if (id.endsWith("rice")) level.setBlockAndUpdate(base.above(), Blocks.WATER.defaultBlockState());
            if (id.endsWith("grapevine")) level.setBlockAndUpdate(base.above(), BuiltInRegistries.BLOCK
                    .getOptional(Identifier.parse("kaleidoscope_tavern:trellis")).orElseThrow().defaultBlockState());
            var seed = new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).orElseThrow(), 2);
            var before = level.getBlockState(base.above());
            var soil = level.getBlockState(base);
            boolean known = farm.isSeed(seed);
            boolean valid = known && farm.canPlant(maid, base, soil, seed);
            if (valid) seed = farm.plant(maid, base, soil, seed);
            System.out.println("Sample crop " + id + " " + seed.getItem().getClass().getSimpleName() + " " + known + "/" + valid
                    + " left=" + seed.getCount() + " " + level.getBlockState(base.above()));
            if (!valid || seed.getCount() != 1 || level.getBlockState(base.above()) == before) failures.add(id);
        }
        var grass = new TaskGrass();
        if (!grass.canHarvest(maid, base, Blocks.LEAF_LITTER.defaultBlockState())
                || grass.canHarvest(maid, base, Blocks.OAK_LEAVES.defaultBlockState())) failures.add("leaf litter");
        System.out.println("TLM_PROBE " + (failures.isEmpty() ? "PASS" : "FAIL " + failures));
    }
}
