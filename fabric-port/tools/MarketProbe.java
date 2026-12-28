package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFeedOwnerTask;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagItem;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFeedOwner;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.DefaultMaidWorkMeal;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MealItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.food.Foods;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.Consumables;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Register content under a namespace unknown to the release. No game test classes are shipped. */
public final class MarketProbe implements ModInitializer {
    private static final BlockPos FARM = new BlockPos(4, 80, 6), BUSH = FARM.east(), TABLE = new BlockPos(11, 80, 8);
    private static final TaskNormalFarm TASK = new TaskNormalFarm();
    private static final Identifier PIE = id("pie");
    private static final BlockPos SAND = new BlockPos(6, 80, 4);
    private CropBlock crop, desert;
    private Item desertSeed;
    private Item seed, fruit, pie, drink, herb, extract;
    private EntityMaid cook, farmer;
    private long start;
    private String waiting;

    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath("summer_market", name);
    }

    private static Item.Properties settings(String name) {
        return new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id(name)));
    }

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (waiting == null || farmer == null) return;
            var level = server.overworld();
            var state = level.getBlockState(FARM);
            if (state.is(crop) && crop.getAge(state) == 0) {
                System.out.println("TLM_METRIC market " + waiting + " responseTicks=" + (level.getGameTime() - start));
                waiting = null;
            }
        });
        crop = new CropBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.WHEAT)
                .setId(ResourceKey.create(Registries.BLOCK, id("vine")))) {};
        Registry.register(BuiltInRegistries.BLOCK, id("vine"), crop);
        seed = Registry.register(BuiltInRegistries.ITEM, id("kernel"), new BlockItem(crop, settings("kernel")));
        desert = new CropBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.WHEAT)
                .setId(ResourceKey.create(Registries.BLOCK, id("desert_vine")))) {
            @Override
            protected boolean mayPlaceOn(BlockState state, BlockGetter level, BlockPos pos) {
                return state.is(Blocks.SAND);
            }
        };
        Registry.register(BuiltInRegistries.BLOCK, id("desert_vine"), desert);
        desertSeed = Registry.register(BuiltInRegistries.ITEM, id("desert_seed"), new BlockItem(desert, settings("desert_seed")));
        fruit = Registry.register(BuiltInRegistries.ITEM, id("fruit"), new Item(settings("fruit").food(Foods.APPLE)));
        pie = Registry.register(BuiltInRegistries.ITEM, PIE, new Item(settings("pie").food(Foods.BREAD)));
        drink = Registry.register(BuiltInRegistries.ITEM, id("juice"), new Item(settings("juice").food(
                Foods.APPLE, Consumables.DEFAULT_DRINK).usingConvertsTo(Items.GLASS_BOTTLE)));
        herb = Registry.register(BuiltInRegistries.ITEM, id("herb"), new Item(settings("herb")));
        extract = Registry.register(BuiltInRegistries.ITEM, id("extract"), new Item(settings("extract")
                .component(DataComponents.CONSUMABLE, Consumables.DEFAULT_DRINK)));
        for (String phase : List.of("new", "planted", "exclude", "tagged", "picked", "reset", "harvest", "resumed")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, registry, selection) -> dispatcher.register(
                    Commands.literal("tlm_market_" + phase).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            run(ctx.getSource().getLevel(), phase);
                            System.out.println("TLM_PROBE PASS market=" + phase);
                        } catch (Throwable error) {
                            error.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + error);
                        }
                        return 1;
                    })));
        }
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static int count(EntityMaid maid, Item item) {
        var stock = new ArrayList<ItemStack>();
        InventoryAstrolabe.preview(maid, stock);
        stock.addAll(maid.getMaidInv().copyToList());
        return stock.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static void setup(EntityMaid maid, boolean kitchen, ItemStack... supplies) {
        maid.setNoAi(false);
        maid.setInvulnerable(true);
        maid.setOwnerReference(EntityReference.of(new UUID(0, 9853)));
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(kitchen ? new TaskCooking() : TASK);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 3, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        var bundle = new BundleContents.Mutable(BundleContents.EMPTY);
        check(bundle.tryInsert(supplies[0]) > 0, "bundle");
        var pouch = new ItemStack(Items.BUNDLE);
        pouch.set(DataComponents.BUNDLE_CONTENTS, bundle.toImmutable());
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(supplies[1], new ItemStack(Items.DIAMOND, 7))));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, pouch);
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, box);
        for (int i = 2; i < maid.getAvailableBackpackInv().size(); i++)
            ItemsUtil.setStackInSlot(maid.getMaidInv(), i, new ItemStack(Items.STONE, 64));
        maid.setPickup(false);
    }

    private static final class FeedCheck extends MaidFeedOwnerTask {
        FeedCheck(TaskFeedOwner task) {
            super(task, 2, .6f);
        }

        void serve(EntityMaid maid, ServerLevel level, long time) {
            maid.tickCount = Math.toIntExact(time);
            start(level, maid, time);
            long now = level.getGameTime();
            for (int step = 0; step <= 8 && canStillUse(level, maid, now + step); step++) {
                tick(level, maid, now + step);
            }
            stop(level, maid, now + 8);
        }

        boolean checkOwner(EntityMaid maid, ServerLevel level) {
            return checkExtraStartConditions(level, maid);
        }
    }

    private void serve(ServerLevel level, FakePlayer owner, ItemStack supply, boolean inBundle, boolean full) {
        var maid = new EntityMaid(level);
        maid.snapTo(7.5, 80, 9.5, 0, 0);
        owner.snapTo(7.5, 80, 10.5, 0, 0);
        owner.getFoodData().setFoodLevel(20);
        owner.setHealth(20);
        owner.removeAllEffects();
        var other = new ItemStack(Items.STICK);
        setup(maid, false, inBundle ? supply.copy() : other, inBundle ? other : supply.copy());
        var task = new TaskFeedOwner();
        maid.setTask(task);
        maid.setTame(true, false);
        maid.setOwner(owner);
        if (!full) ItemsUtil.setStackInSlot(maid.getMaidInv(), 2, ItemStack.EMPTY);
        var feed = new FeedCheck(task);
        check(!feed.checkOwner(maid, level) && !task.enableEating(maid), "idle owner or unreserved work meal");
        for (int n = 0; n < 200; n++) {
            maid.tickCount = n;
            maid.getBackpackManager().automation().tick(level);
        }
        check(maid.getMaidInv().copyToList().stream().noneMatch(s -> s.is(supply.getItem())), "premature supply");
        owner.getFoodData().setFoodLevel(8);
        check(new FeedCheck(task).checkOwner(maid, level), "hungry owner");
        feed.serve(maid, level, 200);
        check(count(maid, supply.getItem()) == 1 && owner.getFoodData().getFoodLevel() == 12, "first drink");
        check(count(maid, Items.GLASS_BOTTLE) == 1, "bottle lost");
        feed.serve(maid, level, 799);
        check(count(maid, supply.getItem()) == 1 && owner.getFoodData().getFoodLevel() == 12, "early drink");
        feed.serve(maid, level, 800);
        check(count(maid, supply.getItem()) == 0 && owner.getFoodData().getFoodLevel() == 16, "second drink");
        check(count(maid, Items.GLASS_BOTTLE) == 2 && count(maid, Items.DIAMOND) == 7, "stock changed");
        check(count(maid, Items.STONE) == (maid.getAvailableBackpackInv().size() - (full ? 2 : 3)) * 64, "overwritten slot");
        owner.getFoodData().setFoodLevel(20);
        owner.addEffect(new MobEffectInstance(MobEffects.POISON, 50));
        check(!new FeedCheck(task).checkOwner(maid, level), "hands still serving");
        maid.tickCount += 5;
        check(new FeedCheck(task).checkOwner(maid, level), "short poison needs honey");
        owner.removeAllEffects();
        owner.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 800));
        check(new FeedCheck(task).checkOwner(maid, level), "weakness needs milk");
        owner.removeAllEffects();
        owner.setHealth(5);
        check(new FeedCheck(task).checkOwner(maid, level), "low hp needs food");
        owner.setHealth(20);
    }

    private void meals(ServerLevel level, boolean tagged) {
        var feed = new TaskFeedOwner();
        var owner = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "NewFoodOwner"));
        for (var item : List.of(pie, fruit, drink)) {
            var stack = new ItemStack(item);
            check(DefaultMaidWorkMeal.isWorkMeal(stack) && feed.isFood(stack, owner), "not a meal " + stack);
            check(MealItems.isDrink(stack) == (item == drink), "drink " + item);
        }
        for (var item : List.of(herb, seed, Items.POTION, Items.STICK))
            check(!MealItems.isDrink(new ItemStack(item)) && !DefaultMaidWorkMeal.isWorkMeal(new ItemStack(item)), "false meal " + item);
        check(new ItemStack(fruit).is(TagItem.MAID_FARM_PRODUCTS) == tagged, "work meal produce tag");
        var tea = new ItemStack(extract);
        check(MealItems.isDrink(tea) == tagged && DefaultMaidWorkMeal.isWorkMeal(tea) == tagged, "drink tag");
        for (var item : List.of(drink, extract)) {
            var poison = new ItemStack(item);
            poison.set(DataComponents.CONSUMABLE, Consumables.defaultDrink().onConsume(
                    new ApplyStatusEffectsConsumeEffect(new MobEffectInstance(MobEffects.POISON, 1200))).build());
            check(!feed.isFood(poison, owner), "harmful drink " + item);
        }
        for (boolean full : List.of(true, false)) {
            serve(level, owner, new ItemStack(drink, 2), true, full);
            // A normally non-edible item becomes a drink via the actual stack patch.
            var custom = new ItemStack(herb, 2);
            custom.set(DataComponents.CONSUMABLE, Consumables.DEFAULT_DRINK);
            custom.set(DataComponents.FOOD, Foods.APPLE);
            custom.set(DataComponents.USE_REMAINDER, new ItemStack(drink).get(DataComponents.USE_REMAINDER));
            serve(level, owner, custom, false, full);
        }
        System.out.println("TLM_PROBE served boxed and bundled drinks, component overrides, 600 ticks, treatment, bottle return");
        var stripped = new ItemStack(drink);
        stripped.remove(DataComponents.FOOD);
        check(!MealItems.isDrink(stripped) && !feed.isFood(stripped, owner), "component removed");
        owner.getFoodData().setFoodLevel(12);
        check(feed.feed(new ItemStack(drink), owner).is(Items.GLASS_BOTTLE) && owner.getFoodData().getFoodLevel() > 12, "juice");
    }

    private EntityMaid find(ServerLevel level, String tag) {
        var maids = level.getEntitiesOfClass(EntityMaid.class, new AABB(0, 78, 0, 16, 87, 16), m -> m.entityTags().contains(tag));
        check(maids.size() == 1, "missing worker " + tag);
        return maids.getFirst();
    }

    private void run(ServerLevel level, String phase) {
        if (farmer != null) System.out.println("TLM_PROBE market " + phase + " " + farmer.blockPosition()
                + " " + level.getBlockState(FARM) + " on " + level.getBlockState(FARM.below())
                + " alive=" + farmer.isAlive() + " home=" + farmer.isWithinHome(FARM) + " seed=" + count(farmer, seed)
                + " crop=" + count(farmer, fruit) + " held=" + farmer.getMainHandItem() + " task=" + farmer.getTask().getUid());
        var book = Cookbook.get(level);
        var dish = book.find(PIE);
        check(dish != null && dish.kind() == Kitchen.Kind.TABLE && dish.result().is(pie), "custom table");
        check(book.find(id("roast")) != null && book.find(id("roast")).kind() == Kitchen.Kind.FURNACE, "custom hearth");
        switch (phase) {
            case "new" -> {
                waiting = "plant";
                start = level.getGameTime();
                meals(level, false);
                check(book.find(id("herb")) == null, "nonfood shown");
                check(TASK.isSeed(new ItemStack(seed)) && !TASK.isSeed(new ItemStack(Items.OAK_SAPLING)), "seed discovery");
                level.setBlockAndUpdate(FARM.below(), Blocks.FARMLAND.defaultBlockState());
                level.setBlockAndUpdate(BUSH.below(), Blocks.DIRT.defaultBlockState());
                level.setBlockAndUpdate(BUSH, Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(BlockStateProperties.AGE_3, 3));
                level.setBlockAndUpdate(TABLE, Blocks.CRAFTING_TABLE.defaultBlockState());
                farmer = new EntityMaid(level);
                farmer.snapTo(4.5, 80, 4.5, 0, 0);
                farmer.addTag("test_farmer");
                setup(farmer, false, new ItemStack(seed, 3), new ItemStack(desertSeed, 2));
                level.setBlockAndUpdate(SAND.below(), Blocks.SAND.defaultBlockState());
                check(level.addFreshEntity(farmer), "farmer spawn");
                cook = find(level, "tlm_test");
                setup(cook, true, new ItemStack(fruit, 2), new ItemStack(Items.SUGAR, 2));
                var hat = cook.getMaidBauble().copyToList().getFirst();
                check(PIE.equals(ItemChefHat.recipe(hat)), "lost dormant recipe");
                ItemChefHat.bind(hat, level, TABLE);
                ItemsUtil.setStackInSlot(cook.getMaidBauble(), 0, hat);
            }
            case "planted" -> {
                check(level.getBlockState(FARM).is(crop) && count(farmer, seed) == 2, "did not plant " + level.getBlockState(FARM));
                check(count(cook, pie) == 2 && count(cook, fruit) == 0 && count(cook, Items.SUGAR) == 0,
                        "table did not consume two pairs " + count(cook, pie) + " " + cook.getTaskManager().cooking().status(0));
                // Both recipes have the exact same ingredients. Switch to the unbound one and reload.
                var alternate = book.find(id("alternate"));
                check(alternate != null && alternate.result().is(Items.GOLDEN_CARROT), "missing alternate");
                var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
                ItemChefHat.select(hat, alternate);
                ItemsUtil.setStackInSlot(cook.getMaidBauble(), 0, hat);
                ItemsUtil.setStackInSlot(cook.getMaidInv(), 2, new ItemStack(fruit, 2));
                ItemsUtil.setStackInSlot(cook.getMaidInv(), 3, new ItemStack(Items.SUGAR, 2));
                check(!TASK.canHarvest(farmer, BUSH, level.getBlockState(BUSH)), "unlisted bush");
                check(level.getBlockState(SAND).isAir() && count(farmer, desertSeed) == 2, "unlisted sand soil");
                check(!TASK.canPlant(farmer, SAND.below(), level.getBlockState(SAND.below()), new ItemStack(desertSeed)), "untagged seed");
            }
            case "exclude" -> {
                meals(level, true);
                check(book.find(id("herb")) != null && book.find(id("herb")).result().is(herb), "ingredient tag");
                check(!TASK.isSeed(new ItemStack(seed)), "excluded seed");
                check(TASK.canPlant(farmer, SAND.below(), level.getBlockState(SAND.below()), new ItemStack(desertSeed)), "tagged sand seed");
                level.setBlockAndUpdate(FARM, crop.getStateForAge(crop.getMaxAge()));
                check(!TASK.canHarvest(farmer, FARM, level.getBlockState(FARM)), "excluded harvest");
            }
            case "tagged" -> {
                check(count(cook, Items.GOLDEN_CARROT) == 2 && count(cook, pie) == 2 && count(cook, fruit) == 0
                        && count(cook, Items.SUGAR) == 0, "conflicting recipe " + cook.getTaskManager().cooking().status(0));
                var hat = cook.getMaidBauble().copyToList().getFirst();
                ItemChefHat.select(hat, dish);
                ItemsUtil.setStackInSlot(cook.getMaidBauble(), 0, hat);
                check(crop.isMaxAge(level.getBlockState(FARM)) && count(farmer, fruit) == 0, "excluded harvest occurred");
                check(level.getBlockState(SAND).is(desert) && count(farmer, desertSeed) == 1, "desert planting");
                waiting = "unblocked";
                start = level.getGameTime();
                check(level.getBlockState(BUSH).getValue(BlockStateProperties.AGE_3) == 1
                        && count(farmer, Items.SWEET_BERRIES) >= 2, "hand-pick " + level.getBlockState(BUSH));
            }
            case "picked" -> {
                check(level.getBlockState(FARM).is(crop) && crop.getAge(level.getBlockState(FARM)) == 0, "no reset");
                check(count(farmer, fruit) == 1, "harvest count " + count(farmer, fruit));
                meals(level, false);
                check(book.find(id("herb")) == null, "ingredient tag persisted");
            }
            case "reset" -> {
                waiting = "hoe";
                start = level.getGameTime();
                farmer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_HOE));
                level.setBlockAndUpdate(FARM, crop.getStateForAge(crop.getMaxAge()));
            }
            case "harvest", "resumed" -> {
                farmer = find(level, "test_farmer");
                cook = find(level, "tlm_test");
                check(level.getBlockState(FARM).is(crop) && crop.getAge(level.getBlockState(FARM)) == 0, "hoe replant");
                check(count(farmer, fruit) == 2 && count(farmer, seed) == 1, "hoe stock " + count(farmer, fruit) + "/" + count(farmer, seed));
                check(count(cook, pie) == 2 && count(cook, Items.GOLDEN_CARROT) == 2 && count(cook, Items.DIAMOND) == 7
                        && count(farmer, Items.DIAMOND) == 7, "lost stock");
                if (phase.equals("resumed")) {
                    farmer.setNoAi(true);
                    cook.setNoAi(true);
                    level.setBlockAndUpdate(FARM, Blocks.AIR.defaultBlockState());
                    level.setBlockAndUpdate(SAND, Blocks.AIR.defaultBlockState());
                }
            }
        }
    }
}
