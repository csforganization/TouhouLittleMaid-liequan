package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFeedOwnerTask;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFeedOwner;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidConstants;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;

import java.util.*;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;


/** Real Fabric fluid transfer, hands, interrupted work and independent kitchen inventories. */
public final class KitchenTankProbe implements DedicatedServerModInitializer {
    private static final String K = "kaleidoscope_cookery:";
    private static final String C = "kaleidoscope_chinesefood:";
    private static final String RICE = K + "stockpot/rice_1";
    private static final String TEA = C + "teapot/dianhong_tea";
    private static final String LID = K + "stockpot_lid";
    private static final AABB AREA = new AABB(0, 76, 0, 64, 88, 64);
    private static final long MB = FluidConstants.BUCKET / 1000;
    private static final Map<Integer, EntityMaid> live = new TreeMap<>();
    private static final int[] empty = new int[16], full = new int[16], last = new int[16], transfers = new int[16];
    private static final Set<Integer> changed = new HashSet<>();
    private static int chunks;
    private static Throwable failed;
    private static boolean edges;
    private static final GameProfile USER = new GameProfile(UUID.fromString("53f83c10-826b-44f6-8a74-baf20090c9c3"), "TankTester");

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (failed != null || !server.tickRateManager().runsNormally()) return;
            try {
                for (var entry : live.entrySet()) observe(entry.getKey(), entry.getValue());
            } catch (Throwable t) {
                t.printStackTrace();
                failed = t;
            }
        });
        for (var stage : List.of("start", "check", "reload", "edges", "inspect", "milk", "containers",
                "first", "second", "progress", "save", "settle")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_kitchen_tank_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            if (failed != null) throw new AssertionError(failed);
                            switch (stage) {
                                case "start" -> start(level);
                                case "milk" -> milk(level);
                                case "containers" -> containers(level);
                                case "first" -> restartCook(level, 0);
                                case "second" -> restartCook(level, 1);
                                case "progress", "save", "settle" -> restartState(level, stage);
                                case "edges" -> edges(level);
                                case "inspect" -> inspect(level);
                                case "check" -> finish(level, false);
                                case "reload" -> finish(level, true);
                            }
                            System.out.println("TLM_PROBE PASS kitchen_tank " + stage);
                        } catch (Throwable ex) {
                            ex.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + ex);
                        }
                        return 1;
                    })));
        }
    }

    private static void check(boolean test, String cause) {
        if (!test) throw new AssertionError(cause);
    }

    private static BlockPos home(int number) {
        return new BlockPos((number % 4) * 16 + 8, 80, (number / 4) * 16 + 8);
    }

    private static ItemStack stack(String name, int n) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse(name)).orElseThrow(), n);
    }

    private static void station(ServerLevel level, BlockPos pos, Kitchen.Kind kind) {
        level.setBlockAndUpdate(pos.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.getValue(kind.block).defaultBlockState());
        check(kind.matches(level.getBlockEntity(pos)), "missing " + kind + " at " + pos);
    }

    private static EntityMaid cook(ServerLevel level, int index, String name, ItemStack... supplies) {
        var center = home(index);
        var maid = new EntityMaid(level);
        maid.snapTo(center.getX() + 0.5, 80, center.getZ() + 0.5, 0, 0);
        maid.setInvulnerable(true);
        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.MAID_BACKPACK_BIG)).orElseThrow());
        maid.setCustomName(Component.literal(name));
        maid.setOwnerReference(EntityReference.of(new UUID(0, 83083)));
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(new TaskCooking());
        maid.setHomeTo(center, 7);
        maid.setPickup(false);
        for (int i = 0; i < supplies.length; i++) ItemsUtil.setStackInSlot(maid.getMaidInv(), i, supplies[i]);
        check(level.addFreshEntity(maid), "spawn " + name);
        return maid;
    }

    private static void bind(ServerLevel level, EntityMaid maid, int slot, BlockPos pos, String dish) {
        var recipe = Cookbook.get(level).find(Identifier.parse(dish));
        check(recipe != null, "recipe " + dish);
        station(level, pos, recipe.kind());
        var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
        ItemChefHat.select(hat, recipe);
        ItemChefHat.bind(hat, level, pos);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), slot, hat);
    }

    private static List<ItemStack> inventory(EntityMaid maid) {
        var stacks = new ArrayList<>(maid.getMaidInv().copyToList());
        InventoryAstrolabe.preview(maid, stacks);
        return stacks;
    }

    private static void expect(EntityMaid maid, String name, int count) {
        var item = stack(name, 1).getItem();
        int seen = inventory(maid).stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
        check(count == seen, maid.getName().getString() + " " + name + " expected " + count + " got " + seen);
    }

    private static void fill(EntityMaid maid, boolean lava, int amount) {
        var fluid = FluidVariant.of(lava ? Fluids.LAVA : Fluids.WATER);
        maid.getBackpackManager().getTankData().loadFluidTag(
                TankBackpackData.fluidTag(maid.registryAccess(), fluid, MB * amount));
    }

    private static int level(EntityMaid maid) {
        return maid.getBackpackManager().getTankData().getDataAccess().get(0);
    }

    private static void start(ServerLevel level) {
        chunks = level.getChunkSource().getLoadedChunksCount();
        System.out.println("TLM_PROBE milk fluids " + BuiltInRegistries.FLUID.stream().filter(f -> f.getBucket() == Items.MILK_BUCKET)
                .map(BuiltInRegistries.FLUID::getKey).toList());
        ServerConfig.TANK_INTERVAL.set(1);
        for (int i = 0; i < 16; i++) {
            var name = "test-" + i;
            EntityMaid chef;
            if (i == 0) {
                chef = cook(level, i, name, stack("bucket", 3), stack(K + "rice", 1), stack(LID, 1), stack("bowl", 1));
                bind(level, chef, 0, home(i).west(), RICE);
            } else if (i == 1) {
                var box = stack("blue_shulker_box", 1);
                box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(stack("diamond", 2),
                        stack(C + "dianhong_tea_bag", 1), stack(K + "empty_cup", 12))));
                var bundle = new ItemStack(Items.BUNDLE);
                var contents = new BundleContents.Mutable(BundleContents.EMPTY);
                check(contents.tryInsert(stack("bucket", 1)) == 1, "bucket into bundle");
                bundle.set(DataComponents.BUNDLE_CONTENTS, contents.toImmutable());
                chef = cook(level, i, name, box, bundle, named(Items.BUCKET));
                ItemsUtil.setStackInSlot(chef.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                bind(level, chef, 0, home(i).west(), TEA);
            } else {
                chef = cook(level, i, name, i == 2 ? ItemStack.EMPTY : stack(i == 13 ? "water_bucket" : "bucket", 1),
                        stack(K + "empty_cup", 12), i == 14 ? ItemStack.EMPTY : stack(C + "dianhong_tea_bag", 1));
                bind(level, chef, 0, home(i).west(), TEA);
            }
            if (i != 3) chef.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
            if (i != 4) ItemsUtil.setStackInSlot(chef.getMaidBauble(), 2, new ItemStack(InitItems.IBUKI_GOURD));
            var automation = chef.getBackpackManager().automation();
            var rule = automation.rule(MaidAutomation.Mode.TANK);
            rule.enabled = i != 5;
            if (i == 6) rule.filter.add("minecraft:lava_bucket");
            if (i == 1) rule.filter.add("minecraft:water_bucket");
            if (i == 13) rule.reserve = 1;
            last[i] = i == 8 ? 999 : i == 15 ? 1000 : 2571;
            fill(chef, i == 7, last[i]);
            if (i == 0) {
                var supply = automation.workSupply();
                check(supply != null && supply.bucket().getItem() == Items.WATER_BUCKET && supply.units() == 2, "preview " + supply);
                var before = chef.getBackpackManager().getTankData().fluidTag();
                chef.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
                check(!automation.fillWorkBucket(ItemVariant.of(Items.LAVA_BUCKET)), "unexpected output accepted");
                check(before.equals(chef.getBackpackManager().getTankData().fluidTag())
                        && chef.equippedMainHand().is(Items.BUCKET), "failed transfer changed inventory");
            }
            chef.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            chef.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            live.put(i, chef);
        }
    }

    private static void water(ServerLevel level, BlockPos pos, int height) {
        level.setBlockAndUpdate(pos, height == 0 ? Blocks.CAULDRON.defaultBlockState()
                : Blocks.WATER_CAULDRON.defaultBlockState().setValue(BlockStateProperties.LEVEL_CAULDRON, height));
    }

    private static BlockPos placeTap(ServerLevel level, BlockPos pos, Direction facing, int height) {
        var from = pos.above().relative(facing.getOpposite());
        water(level, from, height);
        var state = BuiltInRegistries.BLOCK.getOptional(Identifier.parse("kaleidoscope_tavern:tap"))
                .orElseThrow().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
        level.setBlockAndUpdate(pos.above(), state);
        check(level.getBlockEntity(pos.above()) != null && state.canSurvive(level, pos.above()), "placement " + pos);
        return from;
    }

    private static void use(ServerLevel level, BlockPos pos, ItemStack held) {
        var player = FakePlayer.get(level, USER);
        player.snapTo(pos.getX() + 0.5, 80, pos.getZ() + 1.5, 0, 0);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        level.getBlockState(pos).useItemOn(held, level, player, InteractionHand.MAIN_HAND, hit);
    }

    private static void restartCook(ServerLevel level, int i) {
        ServerConfig.COOKING_ACTION_INTERVAL.set(60);
        ServerConfig.COOKING_ACTION_RANDOM.set(0);
        ServerConfig.TANK_INTERVAL.set(1);
        var chef = cook(level, i, "saved" + i, stack("bucket", 1), stack(K + "rice", 1), stack(LID, 1), stack("bowl", 1));
        chef.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
        ItemsUtil.setStackInSlot(chef.getMaidBauble(), 2, new ItemStack(InitItems.IBUKI_GOURD));
        chef.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK).enabled = true;
        fill(chef, false, 2345);
        bind(level, chef, 0, home(i).west(), RICE);
        chef.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        chef.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
    }

    private static void restartState(ServerLevel world, String stage) {
        var group = world.getEntitiesOfClass(EntityMaid.class, AREA);
        if (!stage.equals("progress")) check(group.size() == 2, "missing saved maids");
        boolean full = false, empty = false;
        for (var chef : group) {
            var hand = chef.equippedMainHand();
            if (stage.equals("settle")) {
                check(level(chef) == 1345 && hand.is(Items.IRON_SWORD) && chef.getOffhandItem().is(Items.SHIELD)
                        && chef.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty),
                        "reload balance " + chef.getName().getString() + " " + level(chef) + " " + hand);
                expect(chef, K + "cooked_rice", 1);
                expect(chef, K + "rice", 0);
                expect(chef, "bucket", 1);
                expect(chef, "water_bucket", 0);
                expect(chef, LID, 1);
            } else {
                if (chef.getName().getString().equals("saved0")) full = hand.is(Items.WATER_BUCKET) && level(chef) == 1345;
                if (chef.getName().getString().equals("saved1")) empty = hand.is(Items.BUCKET) && level(chef) == 2345;
            }
            if (!stage.equals("progress")) System.out.println("TLM_PROBE restart " + stage + " " + chef.getName().getString()
                    + " hand=" + hand + " tank=" + level(chef));
        }
        System.out.println("TLM_PROBE timing full=" + full + " empty=" + empty);
        if (stage.equals("save")) check(full && empty, "missed concurrent hands");
        check(world.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "dropped while saving");
    }

    private static ItemStack named(Item item) {
        var stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Reserved utensil"));
        return stack;
    }

    private static void containers(ServerLevel level) {
        var maid = new EntityMaid(level);
        maid.snapTo(6.5, 80, 6.5, 0, 0);
        maid.setSchedule(MaidSchedule.ALL);
        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.IBUKI_GOURD));
        var tank = maid.getBackpackManager().getTankData();
        var automation = maid.getBackpackManager().automation();
        var rule = automation.rule(MaidAutomation.Mode.TANK);
        rule.enabled = true;
        tank.setItem(0, new ItemStack(Items.MILK_BUCKET));
        var milk = automation.workSupply();
        System.out.println("TLM_PROBE manual milk input=" + level(maid) + " fluid=" + tank.fluidTag()
                + " output=" + milk + " remainder=" + tank.getItem(0));
        if (level(maid) > 0) {
            check(tank.getItem(0).isEmpty() && level(maid) == 1000, "partial milk transfer");
            expect(maid, "bucket", 1);
        } else check(tank.getItem(0).is(Items.MILK_BUCKET), "lost incompatible milk");
        tank.removeItemNoUpdate(0);
        fill(maid, false, 2500);
        var before = tank.fluidTag();
        var water = ItemVariant.of(Items.WATER_BUCKET);
        maid.setItemInHand(InteractionHand.MAIN_HAND, named(Items.BUCKET));
        boolean changed = automation.fillWorkBucket(water);
        System.out.println("TLM_PROBE custom bucket accepted=" + changed + " name="
                + maid.equippedMainHand().getHoverName().getString() + " remaining=" + level(maid));
        check(!changed && before.equals(tank.fluidTag()) && ItemStack.matches(maid.equippedMainHand(), named(Items.BUCKET)),
                "custom bucket modified");
        maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET, 2));
        check(!automation.fillWorkBucket(water) && before.equals(tank.fluidTag())
                && maid.equippedMainHand().getCount() == 2, "changed stacked buckets");
        maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
        for (int i = 0; i < 60; i++) {
            check(automation.workSupply().bucket().equals(water) && automation.workSupply().units() == 2, "bad preview");
            check(!automation.fillWorkBucket(ItemVariant.of(Items.LAVA_BUCKET)), "wrong target");
        }
        check(before.equals(tank.fluidTag()) && maid.equippedMainHand().is(Items.BUCKET), "failed transfer");
        check(automation.fillWorkBucket(water) && level(maid) == 1500 && maid.equippedMainHand().is(Items.WATER_BUCKET),
                "wrong output");
        check(!automation.fillWorkBucket(water) && level(maid) == 1500, "double fill");
        maid.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, named(Items.WATER_BUCKET));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 2, new ItemStack(Items.WATER_BUCKET));
        ServerConfig.TANK_INTERVAL.set(1);
        for (int i = 0; i < 30; i++) {
            maid.tickCount++;
            automation.tick(level);
        }
        System.out.println("TLM_PROBE poured regular and named water tank=" + level(maid) + " inventory="
                + inventory(maid).stream().filter(s -> !s.isEmpty()).map(s -> s + " " + s.getHoverName().getString()).toList());
        check(level(maid) == 2500 && inventory(maid).stream().anyMatch(s -> ItemStack.matches(s, named(Items.WATER_BUCKET))),
                "custom filled bucket emptied");
        fill(maid, false, 0);
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 3, new ItemStack(Items.MILK_BUCKET));
        rule.filter.add("minecraft:milk_bucket");
        rule.reserve = 1;
        automation.tick(level);
        check(level(maid) == 0, "milk reserve");
        rule.reserve = 0;
        automation.tick(level);
        check(level(maid) == (milk == null ? 0 : 1000), "automatic milk transfer");
        expect(maid, "milk_bucket", milk == null ? 1 : 0);
        if (milk != null) {
            var output = automation.workSupply();
            check(milk.equals(output) && output.bucket().getItem() == Items.MILK_BUCKET, "milk round trip");
            maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            check(automation.fillWorkBucket(output.bucket()) && level(maid) == 0
                    && maid.equippedMainHand().is(Items.MILK_BUCKET), "milk output");
        }
        wake(level);
        System.out.println("TLM_PROBE pass 60 wrong-liquid rollbacks, components, one bucket at a time, allowed plain bucket, milk="
                + (milk != null));
    }

    private static void wake(ServerLevel level) {
        var maid = new EntityMaid(level);
        maid.snapTo(6.5, 80, 6.5, 0, 0);
        maid.setSchedule(MaidSchedule.ALL);
        maid.setTask(new TaskCooking());
        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.IBUKI_GOURD));
        var automation = maid.getBackpackManager().automation();
        var rule = automation.rule(MaidAutomation.Mode.TANK);
        rule.enabled = true;
        // One scheduled pass per change. A stale negative result must not block the next valid input.
        maid.tickCount = 1;
        automation.tick(level);
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, new ItemStack(Items.WATER_BUCKET));
        maid.tickCount++;
        automation.tick(level);
        check(level(maid) == 1000, "backpack did not wake");
        maid.tickCount++;
        automation.tick(level);
        maid.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.WATER_BUCKET));
        maid.tickCount++;
        automation.tick(level);
        check(level(maid) == 2000 && maid.getOffhandItem().isEmpty(), "offhand did not wake");
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, new ItemStack(Items.LAVA_BUCKET));
        for (int i = 0; i < 10; i++) {
            maid.tickCount++;
            automation.tick(level);
        }
        check(level(maid) == 2000, "mixed input");
        for (int i = 0; i < 2; i++) {
            maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            check(automation.fillWorkBucket(ItemVariant.of(Items.WATER_BUCKET)), "expected water");
            maid.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        maid.tickCount++;
        automation.tick(level);
        check(level(maid) == 1000 && automation.workSupply().bucket().getItem() == Items.LAVA_BUCKET, "gauge did not wake");
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.LAVA_BUCKET))));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 2, box);
        maid.tickCount++;
        automation.tick(level);
        check(level(maid) == 1000, "inactive storage");
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        maid.tickCount++;
        automation.tick(level);
        check(level(maid) == 2000, "storage did not wake");
        rule.filter.add("minecraft:water_bucket");
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 3, new ItemStack(Items.LAVA_BUCKET));
        maid.tickCount++;
        automation.tick(level);
        check(level(maid) == 2000, "filter failed");
        rule.filter.clear();
        maid.tickCount++;
        automation.tick(level);
        check(level(maid) == 3000, "filter did not wake");
        System.out.println("TLM_PROBE next interval after backpack, offhand, emptying tank, equipping astrolabe and changing allow list");
    }

    private static void milk(ServerLevel level) {
        var fluid = BuiltInRegistries.FLUID.getOptional(Identifier.parse(K + "milk")).orElseThrow();
        for (int i = 0; i < 12; i++) {
            var maid = new EntityMaid(level);
            maid.snapTo(6.5, 80, 9.5, 0, 0);
            var owner = FakePlayer.get(level, new GameProfile(new UUID(4712, i + 10), "Milk" + i));
            owner.snapTo(7.5, 80, 9.5, 0, 0);
            owner.getFoodData().setFoodLevel(20);
            owner.getInventory().clearContent();
            owner.removeAllEffects();
            owner.addEffect(new MobEffectInstance(i == 2 ? MobEffects.SPEED : MobEffects.POISON, i == 3 ? 40 : 800));
            maid.setTame(true, false);
            maid.setOwner(owner);
            maid.setOnGround(true);
            maid.setHomeModeEnable(true);
            maid.setHomeTo(maid.blockPosition(), 5);
            maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 2, new ItemStack(InitItems.IBUKI_GOURD));
            var automation = maid.getBackpackManager().automation();
            var rule = automation.rule(MaidAutomation.Mode.TANK);
            rule.enabled = true;
            if (i == 4) rule.filter.add("minecraft:water_bucket");
            var tank = maid.getBackpackManager().getTankData();
            tank.loadFluidTag(TankBackpackData.fluidTag(level.registryAccess(), FluidVariant.of(fluid), FluidConstants.BUCKET * 2));
            maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            maid.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            if (i != 5) {
                var box = new ItemStack(Items.SHULKER_BOX);
                box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.BUCKET))));
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
                ItemsUtil.setStackInSlot(maid.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
            }
            if (i == 1) ItemsUtil.setStackInSlot(maid.getMaidInv(), 2, new ItemStack(Items.MILK_BUCKET));
            var task = new TaskFeedOwner();
            maid.setTask(task);
            var work = new MaidFeedOwnerTask(task, 2, .6f);
            var now = level.getGameTime();
            maid.tickCount = 100;
            boolean ran = work.tryStart(level, maid, now);
            int emptyTicks = 0, milkTicks = 0;
            for (int t = 0; ran && t <= 24 && work.getStatus() == Behavior.Status.RUNNING; t++) {
                var held = maid.equippedMainHand();
                if (held.is(Items.BUCKET)) {
                    if (++emptyTicks == 2) {
                        switch (i) {
                            case 6 -> owner.removeAllEffects();
                            case 7 -> owner.snapTo(14.5, 80, 9.5, 0, 0);
                            case 8 -> rule.enabled = false;
                            case 9 -> ItemsUtil.setStackInSlot(maid.getMaidInv(), 2, new ItemStack(Items.MILK_BUCKET));
                        }
                    }
                } else if (held.is(Items.MILK_BUCKET) && ++milkTicks == 2) {
                    if (i == 10) owner.snapTo(14.5, 80, 9.5, 0, 0);
                    if (i == 11) {
                        maid.guiOpening = true;
                        maid.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                        maid.guiOpening = false;
                        maid.getItemManager().menuClosed();
                    }
                }
                maid.tickCount = 100 + t;
                work.tickOrStop(level, maid, now + t);
            }
            System.out.println("TLM_PROBE treatment " + i + " empty=" + emptyTicks + " milk=" + milkTicks + " tank=" + level(maid)
                    + " hand=" + maid.equippedMainHand() + " poison=" + owner.hasEffect(MobEffects.POISON));
            check(level(maid) == (i == 0 || i >= 10 ? 1000 : 2000), "milk balance " + i);
            check(owner.hasEffect(MobEffects.POISON) == (i >= 3 && i != 6), "treatment " + i);
            if (i == 0) check(emptyTicks >= 5 && milkTicks >= 5, "instant milk");
            if (i >= 6) check(emptyTicks >= 2, "missed interruption " + i);
            if (i >= 10) check(milkTicks >= 2, "missed milk interruption " + i);
            check(maid.equippedMainHand().is(Items.IRON_SWORD) && maid.getOffhandItem().is(Items.SHIELD)
                    && !maid.getItemManager().holdingWorkItem(), "unreleased hand " + i);
            expect(maid, "bucket", i == 1 ? 2 : i == 5 || i >= 10 ? 0 : 1);
            expect(maid, "milk_bucket", i == 9 || i == 10 ? 1 : 0);
        }
    }

    private static void edges(ServerLevel level) {
        edges = true;
        chunks = level.getChunkSource().getLoadedChunksCount();
        ServerConfig.TANK_INTERVAL.set(1);
        for (int i = 0; i < 16; i++) {
            var name = "edge-" + i;
            var pos = home(i).west();
            EntityMaid chef;
            if (i <= 4 || i == 15) {
                int count = i == 1 || i == 4 ? 2 : 1;
                chef = cook(level, i, name, stack("bucket", 1), stack(K + "rice", count), stack(LID, count), stack("bowl", count));
                if (i == 2) station(level, pos, Kitchen.Kind.SOUP);
                else bind(level, chef, 0, pos, RICE);
                if (count == 2) bind(level, chef, 1, home(i).east(), RICE);
                if (i == 0) use(level, pos, new ItemStack(Items.WATER_BUCKET));
                if (i == 3) placeTap(level, pos, Direction.EAST, 3);
            } else if (i == 5) {
                chef = cook(level, i, name, stack("bucket", 1), stack(K + "dried_tea_leaves", 8),
                        stack("redstone", 1), stack(K + "empty_cup", 12));
                level.setBlockAndUpdate(home(i).east(), Blocks.CRAFTING_TABLE.defaultBlockState());
                bind(level, chef, 0, pos, TEA);
            } else {
                chef = cook(level, i, name, stack("bucket", 1), stack(K + "empty_cup", 12), stack(C + "dianhong_tea_bag", 1));
                bind(level, chef, 0, pos, TEA);
            }
            chef.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
            ItemsUtil.setStackInSlot(chef.getMaidBauble(), 2, new ItemStack(InitItems.IBUKI_GOURD));
            var automation = chef.getBackpackManager().automation();
            var rule = automation.rule(MaidAutomation.Mode.TANK);
            rule.enabled = true;
            rule.reserve = 1;
            last[i] = i == 4 ? 1000 : 2000;
            if (i == 0) {
                for (var fluid : BuiltInRegistries.FLUID) {
                    if (fluid.getBucket() != Items.MILK_BUCKET || !fluid.defaultFluidState().isSource()) continue;
                    var tank = chef.getBackpackManager().getTankData();
                    tank.loadFluidTag(TankBackpackData.fluidTag(chef.registryAccess(), FluidVariant.of(fluid), 1000 * MB));
                    var supply = automation.workSupply();
                    System.out.println("TLM_PROBE milk " + BuiltInRegistries.FLUID.getKey(fluid) + " " + supply);
                    check(level(chef) == 1000, "milk preview changed tank");
                    if (supply == null) continue;
                    chef.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
                    check(automation.fillWorkBucket(supply.bucket()) && level(chef) == 0
                            && chef.equippedMainHand().is(Items.MILK_BUCKET), "milk transfer " + fluid);
                }
            }
            fill(chef, false, last[i]);
            chef.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            chef.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            live.put(i, chef);
        }
    }

    private static void interrupt(int i, EntityMaid chef) {
        var level = (ServerLevel) chef.level();
        var pos = home(i).west();
        switch (i) {
            case 6 -> ItemsUtil.setStackInSlot(chef.getMaidBauble(), 2, ItemStack.EMPTY);
            case 7 -> chef.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK).filter.add("minecraft:lava_bucket");
            case 8 -> ItemsUtil.setStackInSlot(chef.getMaidInv(), 4, new ItemStack(Items.WATER_BUCKET));
            case 9 -> {
                // Remove the actual recipe ingredient after preparation has started.
                ItemsUtil.setStackInSlot(chef.getMaidInv(), 2, ItemStack.EMPTY);
            }
            case 10 -> level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            case 11 -> {
                chef.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK).reserve = 0;
                chef.setTask(TaskManager.getIdleTask());
            }
            case 12 -> {
                chef.guiOpening = true;
                chef.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                chef.guiOpening = false;
                chef.getItemManager().menuClosed();
            }
            case 13 -> {
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            }
            case 14 -> {
                fill(chef, false, 975);
                last[i] = 975;
            }
            case 15 -> use(level, pos, new ItemStack(Items.WATER_BUCKET));
        }
    }

    private static void inspect(ServerLevel world) {
        check(live.size() == 16, "missing chefs");
        for (var entry : live.entrySet()) {
            int i = entry.getKey();
            var chef = entry.getValue();
            System.out.println("TLM_PROBE edge " + i + " " + chef.getTaskManager().cooking().status(0)
                    + " draws=" + transfers[i] + " tank=" + level(chef) + " hand=" + chef.equippedMainHand()
                    + " items=" + inventory(chef).stream().filter(s -> !s.isEmpty()).toList());
        }
        for (var entry : live.entrySet()) {
            int i = entry.getKey();
            var chef = entry.getValue();
            int served = i == 1 ? 2 : i <= 5 || i == 8 || i == 15 ? 1 : 0;
            if (i >= 6) check(changed.contains(i), "missed edit " + i);
            int expected = switch (i) {
                case 1 -> 0;
                case 2, 5, 12 -> 1000;
                case 4 -> 0;
                case 14 -> 975;
                default -> 2000;
            };
            check(level(chef) == expected, "wrong amount " + i + " expected " + expected + " saw " + level(chef));
            check(chef.equippedMainHand().is(Items.IRON_SWORD) && chef.getOffhandItem().is(Items.SHIELD)
                    && chef.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty), "hand work " + i);
            expect(chef, "bucket", i == 8 ? 2 : i == 12 ? 0 : 1);
            expect(chef, "water_bucket", 0);
            if (i <= 4 || i == 15) {
                expect(chef, K + "cooked_rice", served);
                expect(chef, LID, i == 1 || i == 4 ? 2 : 1);
                expect(chef, K + "rice", i == 4 ? 1 : 0);
            } else {
                expect(chef, C + "dianhong_tea", 12 * served);
                expect(chef, K + "empty_cup", 12 * (1 - served));
                expect(chef, C + "dianhong_tea_bag", i == 9 || served == 1 ? 0 : 1);
            }
        }
        check(world.getChunkSource().getLoadedChunksCount() <= chunks, "additional chunks");
        check(world.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "unexpected items");
        live.clear();
    }

    private static void observe(int i, EntityMaid chef) {
        var main = chef.equippedMainHand();
        check(main == chef.getMainHandItem(), "wrong hand " + i);
        if (main.is(Items.BUCKET)) {
            check(main.getCount() == 1, "more than one bucket in hand");
            empty[i]++;
            if (edges && i >= 6 && i != 11 && i != 12 && changed.add(i)) interrupt(i, chef);
            if (!edges && i >= 9 && i <= 12 && changed.add(i)) {
                switch (i) {
                    case 9 -> chef.setTask(TaskManager.getIdleTask());
                    case 10 -> {
                        chef.guiOpening = true;
                        chef.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                        chef.guiOpening = false;
                        chef.getItemManager().menuClosed();
                    }
                    case 11 -> fill(chef, true, last[i]);
                    case 12 -> chef.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK).enabled = false;
                }
            }
        }
        if (main.is(Items.WATER_BUCKET)) full[i]++;
        int amount = level(chef);
        if (amount != last[i]) {
            System.out.println("TLM_PROBE fill " + i + " " + last[i] + " -> " + amount + " hand=" + main
                    + " after " + empty[i] + " ticks");
            if (edges && i == 11 && amount == 2000) {
                check(last[i] == 1000 && changed.contains(i), "unearned refill");
                last[i] = amount;
                return;
            }
            check(last[i] - amount == 1000 && main.is(Items.WATER_BUCKET), "unexpected transfer " + i);
            check(empty[i] >= 5 && (edges || empty[i] <= 11), "empty bucket preparation " + i);
            last[i] = amount;
            transfers[i]++;
            if (edges && (i == 11 || i == 12) && changed.add(i)) interrupt(i, chef);
        }
    }

    private static void finish(ServerLevel world, boolean restart) {
        if (restart) {
            for (var m : world.getEntitiesOfClass(EntityMaid.class, AREA)) {
                live.put(Integer.parseInt(m.getName().getString().substring(5)), m);
            }
        }
        check(live.size() == 16, "missing chefs " + live.size());
        for (var entry : live.entrySet()) {
            int i = entry.getKey();
            var chef = entry.getValue();
            boolean drawn = i == 0 || i == 1 || i == 15;
            boolean done = drawn || i == 13;
            int expected = (i == 8 ? 999 : i == 15 ? 1000 : i == 3 && restart ? 0 : 2571) - (drawn ? 1000 : 0);
            System.out.println("TLM_PROBE finished " + i + " " + chef.getTaskManager().cooking().status(0) + " hand="
                    + chef.equippedMainHand() + " empty=" + empty[i] + " full=" + full[i] + " tank=" + level(chef)
                    + " inventory=" + inventory(chef).stream().filter(s -> !s.isEmpty()).toList());
            check(level(chef) == expected, "tank " + i + " expected " + expected);
            check(chef.equippedMainHand().is(Items.IRON_SWORD) && chef.getOffhandItem().is(Items.SHIELD), "hands " + i);
            check(chef.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty), "task slot " + i);
            if (!restart) {
                check(transfers[i] == (drawn ? 1 : 0), "transfers " + i);
                if (drawn) check(full[i] >= 5, "missing full bucket " + i);
                if (i >= 9 && i <= 12) check(changed.contains(i), "interruption missed " + i);
            }
            expect(chef, "bucket", i == 0 ? 3 : i == 1 ? 2 : i == 2 || i == 10 ? 0 : 1);
            if (i == 1) check(inventory(chef).stream().anyMatch(s -> ItemStack.matches(s, named(Items.BUCKET))),
                    "consumed custom bucket instead of stored one");
            expect(chef, "water_bucket", 0);
            expect(chef, "lava_bucket", 0);
            if (i == 0) {
                expect(chef, K + "cooked_rice", 1);
                expect(chef, LID, 1);
            } else {
                expect(chef, C + "dianhong_tea", done ? 12 : 0);
                expect(chef, K + "empty_cup", done ? 0 : 12);
                expect(chef, C + "dianhong_tea_bag", done || i == 14 ? 0 : 1);
                if (i == 1) expect(chef, "diamond", 2);
            }
        }
        if (!restart) check(world.getChunkSource().getLoadedChunksCount() <= chunks, "additional chunks");
        check(world.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "unexpected items");
        live.clear();
    }
}
