package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.*;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.TeapotBlockEntity;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

import java.util.*;

public final class WorkActionProbe implements DedicatedServerModInitializer {
    private static final String K = "kaleidoscope_cookery:";
    private static final String TEA = "kaleidoscope_chinesefood:dianhong_tea";
    private static final BlockPos POT = new BlockPos(4, 80, 3);
    private static final BlockPos BARREL = POT.north(2);
    private static final BlockPos CROP = new BlockPos(12, 80, 3);
    private static final BlockPos LOG = new BlockPos(4, 80, 12);
    private static final BlockPos SPRING = new BlockPos(12, 79, 12);
    private static final AABB AREA = new AABB(0, 77, 0, 16, 86, 16);
    private final List<Long> servings = new ArrayList<>();
    private final List<Long> took = new ArrayList<>(), stowed = new ArrayList<>();
    private Witness farmer, cocoa, collector;
    private EntityMaid chef, guest, mainDrink, offDrink, fullDrink;
    private int pours;
    private boolean monitor;
    private boolean waitingForSpace;
    private int fullTicks;

    private static final class Witness extends EntityMaid {
        final List<Long> actions = new ArrayList<>();
        final List<String> used = new ArrayList<>();
        final Set<Direction> plantedFaces = EnumSet.noneOf(Direction.class);
        int invalidFaces;
        int planted;

        Witness(ServerLevel level) {
            super(level);
        }

        @Override
        public boolean placeItemBlock(InteractionHand hand, BlockPos pos, Direction direction, ItemStack stack) {
            check(hand == InteractionHand.MAIN_HAND && stack == getMainHandItem() && getItemInHand(hand) == stack
                    && getItemBySlot(EquipmentSlot.MAINHAND) == stack && stack.is(Items.WHEAT_SEEDS)
                    && equippedMainHand() == stack
                    && getTaskInv().copyToList().stream().anyMatch(s -> s.is(Items.IRON_HOE)), "actual seed and saved hoe");
            planted++;
            return getWorldInteractionManager().placeItemBlock(hand, pos, direction, stack);
        }

        @Override
        public void swing(InteractionHand hand) {
            if (getTask() instanceof TaskCocoa) {
                int before = plantedFaces.size();
                for (var face : Direction.Plane.HORIZONTAL) {
                    if (!level().getBlockState(LOG.relative(face)).is(Blocks.COCOA) || !plantedFaces.add(face)) continue;
                    double side = (getX() - LOG.getX() - 0.5) * face.getStepX() + (getZ() - LOG.getZ() - 0.5) * face.getStepZ();
                    if (side <= 0.5) invalidFaces++;
                    System.out.println("TLM_PROBE cocoa face=" + face + " projection=" + side + " at=" + position());
                }
                if (plantedFaces.size() != before + 1) invalidFaces++;
            }
            actions.add(level().getGameTime());
            used.add(BuiltInRegistries.ITEM.getKey(getItemInHand(hand).getItem()).getPath());
            super.swing(hand);
        }
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).orElseThrow();
    }

    private static void put(EntityMaid maid, int slot, ItemStack stack) {
        ItemsUtil.setStackInSlot(maid.getMaidInv(), slot, stack);
    }

    private static int count(EntityMaid maid, Item item) {
        var inventory = new ArrayList<>(maid.getMaidInv().copyToList());
        InventoryAstrolabe.preview(maid, inventory);
        inventory.add(maid.equippedMainHand());
        inventory.add(maid.getOffhandItem());
        return inventory.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static void equipment(EntityMaid maid, Item main) {
        check(maid.getMainHandItem() == maid.equippedMainHand() && maid.getMainHandItem().is(main)
                && maid.getOffhandItem().is(Items.SHIELD) && count(maid, main) == 1 && count(maid, Items.SHIELD) == 1,
                "hand leak " + maid.getName().getString() + " " + maid.getMainHandItem());
    }

    private static Witness worker(ServerLevel level, String name, BlockPos center, IMaidTask task, Item hand, ItemStack... supplies) {
        var maid = new Witness(level);
        maid.snapTo(center.getX() - 0.5, 80, center.getZ() + 0.5, -90, 0);
        maid.setInvulnerable(true);
        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.MAID_BACKPACK_BIG)).orElseThrow());
        maid.setCustomName(Component.literal(name));
        maid.setOwnerReference(EntityReference.of(new UUID(0, 3381)));
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(task);
        maid.setHomeTo(center, 3);
        maid.setPickup(false);
        maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(hand));
        maid.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        for (int i = 0; i < supplies.length; i++) put(maid, i, supplies[i]);
        check(level.addFreshEntity(maid), "spawn " + name);
        return maid;
    }

    private static ItemStack box(Item item, int n) {
        var crate = new ItemStack(Items.SHULKER_BOX);
        crate.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(item, n))));
        return crate;
    }

    private static void rollback(Witness worker) {
        var slots = worker.getAvailableInv(true);
        var abort = new IllegalStateException("interrupt");
        try (var tx = Transaction.openOuter()) {
            var held = WorkInventory.extract(worker, slots, s -> s.is(Items.BUCKET), 1, tx);
            check(held.is(Items.BUCKET), "borrowing");
            try (var hand = WorkHand.hold(worker, held)) {
                check(worker.getMainHandItem() == held && worker.getItemInHand(InteractionHand.MAIN_HAND) == held
                        && worker.getItemBySlot(EquipmentSlot.MAINHAND) == held, "tool identity");
                check(ItemUtil.getStack(slots, 0).is(Items.COMPASS), "duplicate carried tool");
                try (var nested = WorkHand.hold(worker, ItemStack.EMPTY)) {
                    check(worker.getMainHandItem().isEmpty() && worker.equippedMainHand().is(Items.COMPASS), "empty hand");
                }
                check(worker.getMainHandItem() == held, "nested hand");
                throw abort;
            }
        } catch (IllegalStateException failure) {
            if (failure != abort) throw failure;
        }
        equipment(worker, Items.COMPASS);
        check(count(worker, Items.BUCKET) == 12 && count(worker, Items.WATER_BUCKET) == 0, "rollback");
        System.out.println("TLM_PROBE actual held stack, nested empty hand, slot isolation and rollback PASS");
    }

    private void start(ServerLevel level) {
        level.setBlockAndUpdate(POT.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(POT, BuiltInRegistries.BLOCK.getValue(Kitchen.Kind.TEAPOT.block).defaultBlockState());
        level.setBlockAndUpdate(BARREL, Blocks.BARREL.defaultBlockState());
        chef = worker(level, "tea", POT, new TaskCooking(), Items.IRON_SWORD,
                new ItemStack(item(TEA + "_bag")), new ItemStack(Items.WATER_BUCKET), new ItemStack(item(K + "empty_cup"), 13));
        var recipe = Cookbook.get(level).find(Identifier.parse("kaleidoscope_chinesefood:teapot/dianhong_tea"));
        var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
        ItemChefHat.select(hat, Objects.requireNonNull(recipe));
        ItemChefHat.bind(hat, level, POT);
        ItemsUtil.setStackInSlot(chef.getMaidBauble(), 0, hat);

        level.setBlockAndUpdate(CROP.below(), Blocks.FARMLAND.defaultBlockState().setValue(BlockStateProperties.MOISTURE, 7));
        level.setBlockAndUpdate(CROP, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7));
        farmer = worker(level, "hoe", CROP, new TaskNormalFarm(), Items.IRON_HOE,
                new ItemStack(Items.CARROT), new ItemStack(Items.WHEAT_SEEDS, 2));
        level.setBlockAndUpdate(LOG, Blocks.JUNGLE_LOG.defaultBlockState());
        cocoa = worker(level, "cocoa", LOG, new TaskCocoa(), Items.IRON_AXE, box(Items.COCOA_BEANS, 4));
        ItemsUtil.setStackInSlot(cocoa.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        level.setBlockAndUpdate(SPRING.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(SPRING, Blocks.WATER.defaultBlockState());
        collector = worker(level, "water", SPRING.above(), new TaskCollectLiquid(), Items.COMPASS, box(Items.BUCKET, 12));
        ItemsUtil.setStackInSlot(collector.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        guest = worker(level, "guest", new BlockPos(8, 80, 8), TaskManager.getIdleTask(), Items.CLOCK,
                new ItemStack(item(TEA), 4));
        mainDrink = worker(level, "guest-main", new BlockPos(2, 80, 8), TaskManager.getIdleTask(), Items.CLOCK);
        mainDrink.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item(TEA), 4));
        offDrink = worker(level, "guest-off", new BlockPos(14, 80, 8), TaskManager.getIdleTask(), Items.CLOCK);
        offDrink.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(item(TEA), 4));
        fullDrink = worker(level, "guest-full", new BlockPos(8, 80, 14), TaskManager.getIdleTask(), Items.CLOCK);
        fullDrink.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(item(TEA), 4));
        for (int i = 0; i < fullDrink.getAvailableBackpackInv().size(); i++) {
            put(fullDrink, i, new ItemStack(Items.STONE, 64));
            if (i != 0) put(offDrink, i, new ItemStack(Items.STONE, 64));
        }
        rollback(collector);
        monitor = true;
    }

    private void observe(ServerLevel level) {
        if (waitingForSpace && !chef.isRemoved()) {
            check(chef.equippedMainHand().is(Items.IRON_SWORD), "equipped a cup without space");
            if (chef.getTaskManager().cooking().status(0).equals("full")) fullTicks++;
        }
        if (!monitor) return;
        var pot = (TeapotBlockEntity) level.getBlockEntity(POT);
        if (collector != null) {
            if (level.isEmptyBlock(SPRING) && collector.actions.size() < 12) {
                level.setBlockAndUpdate(SPRING, Blocks.WATER.defaultBlockState());
            }
            check(!collector.isInWater(), "collector submerged");
            var hand = collector.equippedMainHand();
            var parked = collector.getTaskInv().copyToList().stream().filter(s -> !s.isEmpty()).toList();
            check(collector.getMainHandItem() == hand && collector.getOffhandItem().is(Items.SHIELD), "real equipment");
            int draws = collector.actions.size();
            if (hand.is(Items.COMPASS)) {
                if (draws > stowed.size()) stowed.add(level.getGameTime());
                check(parked.isEmpty() && !collector.getItemManager().holdingBucket(), "left in task slot");
            } else {
                if (hand.is(Items.BUCKET) && took.size() == draws) took.add(level.getGameTime());
                check(hand.getCount() == 1 && hand.is(took.size() > draws ? Items.BUCKET : Items.WATER_BUCKET)
                        && collector.getItemManager().holdingBucket() && WorkHand.busy(collector), "no real bucket " + hand);
                check(parked.size() == 1 && parked.getFirst().is(Items.COMPASS), "missing initial compass " + parked);
            }
            var stocks = new ArrayList<ItemStack>();
            InventoryAstrolabe.preview(collector, stocks);
            check(stocks.stream().filter(s -> s.is(Items.BUCKET)).mapToInt(ItemStack::getCount).sum() == 12 - took.size()
                    && stocks.stream().filter(s -> s.is(Items.WATER_BUCKET)).mapToInt(ItemStack::getCount).sum() == stowed.size()
                    && count(collector, Items.BUCKET) == 12 - draws && count(collector, Items.WATER_BUCKET) == draws,
                    "shulker balance at " + level.getGameTime() + " held " + hand + " box " + stocks);
        }
        int served = pot.getStatus() == 2 ? 12 - pot.getResult().getCount()
                : pours == 11 && pot.getStatus() == 0 ? 12 : pours;
        if (served == pours) return;
        check(served == pours + 1, "more than one cup per action " + pours + " -> " + served);
        pours = served;
        servings.add(level.getGameTime());
        equipment(chef, Items.IRON_SWORD);
        check(count(chef, item(TEA)) == pours && count(chef, item(K + "empty_cup")) == 13 - pours, "tea balance " + pours);
        if (pours == 4) chef.setTask(TaskManager.getIdleTask());
        if (pours == 12) monitor = false;
    }

    private static void intervals(String title, List<Long> times, int n, int min, int max) {
        var gaps = new ArrayList<Long>();
        for (int i = 1; i < times.size(); i++) gaps.add(times.get(i) - times.get(i - 1));
        System.out.println("TLM_PROBE " + title + " actions=" + times.size() + " intervals=" + gaps);
        check(times.size() == n && gaps.stream().allMatch(d -> d >= min && d <= max), title + " " + times);
    }

    private void paused(ServerLevel level) {
        check(chef.getTask() == TaskManager.getIdleTask() && pours == 4, "not paused " + pours);
        intervals("tea before change", servings, 4, 5, 10);
        intervals("cut, draw seed and replant", farmer.actions, 2, 10, 17);
        intervals("cocoa", cocoa.actions, 4, 5, 100);
        check(cocoa.plantedFaces.size() == 4 && cocoa.invalidFaces == 0, "planted through log " + cocoa.plantedFaces);
        intervals("draw", collector.actions, 12, 20, 31);
        check(took.size() == 12 && stowed.size() == 12, "missing bucket phase");
        var before = new ArrayList<Long>();
        var after = new ArrayList<Long>();
        var pause = new ArrayList<Long>();
        for (int n = 0; n < 12; n++) {
            before.add(collector.actions.get(n) - took.get(n));
            after.add(stowed.get(n) - collector.actions.get(n));
            if (n > 0) pause.add(took.get(n) - stowed.get(n - 1));
        }
        System.out.println("TLM_PROBE real bucket empty=" + before + " full=" + after + " pause=" + pause);
        check(before.stream().allMatch(d -> d >= 7 && d <= 11)
                && after.stream().allMatch(d -> d >= 8 && d <= 12)
                && pause.stream().allMatch(d -> d >= 5 && d <= 8), "wrong bucket timing");
        check(farmer.planted == 1 && level.getBlockState(CROP).is(Blocks.WHEAT)
                && level.getBlockState(CROP).getValue(CropBlock.AGE) == 0
                && count(farmer, Items.WHEAT) == 1 && count(farmer, Items.CARROT) == 1, "replant same crop");
        for (var face : Direction.Plane.HORIZONTAL) check(level.getBlockState(LOG.relative(face)).is(Blocks.COCOA), "missing pod " + face);
        check(count(cocoa, Items.COCOA_BEANS) == 0 && count(cocoa, Items.SHULKER_BOX) == 1, "pods");
        check(count(collector, Items.WATER_BUCKET) == 12 && count(collector, Items.BUCKET) == 0
                && count(collector, Items.SHULKER_BOX) == 1 && collector.used.stream().allMatch("bucket"::equals), "buckets " + collector.used);
        equipment(farmer, Items.IRON_HOE);
        equipment(cocoa, Items.IRON_AXE);
        equipment(collector, Items.COMPASS);
        equipment(chef, Items.IRON_SWORD);
        check(count(chef, item(K + "empty_cup")) == 9 && count(chef, item(TEA)) == 4,
                "paused counts " + chef.getMaidInv().copyToList());
        equipment(guest, Items.CLOCK);
        check(count(guest, item(TEA)) == 3 && count(guest, item(K + "empty_cup")) == 1,
                "one drink and its returned cup " + guest.getMaidInv().copyToList());
        for (var drinker : List.of(mainDrink, offDrink)) {
            System.out.println("TLM_PROBE " + drinker.getName().getString() + " remaining=" + count(drinker, item(TEA))
                    + " empty=" + count(drinker, item(K + "empty_cup")) + " main=" + drinker.getMainHandItem()
                    + " off=" + drinker.getOffhandItem());
        }
        for (var drinker : List.of(mainDrink, offDrink)) {
            check(!drinker.isUsingItem() && count(drinker, item(TEA)) == 3 && count(drinker, item(K + "empty_cup")) == 1
                    && count(drinker, drinker == mainDrink ? Items.SHIELD : Items.CLOCK) == 1, "stacked tea " + drinker.getName().getString());
        }
        check(!fullDrink.isUsingItem() && fullDrink.getOffhandItem().getCount() == 4 && count(fullDrink, item(TEA)) == 4
                && count(fullDrink, item(K + "empty_cup")) == 0 && fullDrink.getMainHandItem().is(Items.CLOCK), "full tea stack");
        check(offDrink.getOffhandItem().is(item(K + "empty_cup")), "retain cup in offhand");
        System.out.println("TLM_PROBE paused cook kept 4 servings and 9 empty cups, 3 guests each drank one and returned the cup, full guest waited");
        var barrel = (Container) level.getBlockEntity(BARREL);
        barrel.setItem(0, WorkInventory.extract(chef, chef.getAvailableInv(false), s -> s.is(item(K + "empty_cup")), 9, null));
        check(barrel.getItem(0).getCount() == 9, "save empty cups");
        chef.setTask(new TaskCooking());
    }

    private void blocked(ServerLevel level, String phase) {
        var cooks = level.getEntitiesOfClass(EntityMaid.class, AREA, m -> m.getName().getString().equals("tea"));
        check(cooks.size() == 1, "missing tea worker");
        chef = cooks.getFirst();
        var barrel = (Container) level.getBlockEntity(BARREL);
        var pot = (TeapotBlockEntity) level.getBlockEntity(POT);
        check(pot.getStatus() == 2 && pot.getResult().getCount() == 8, "lost remaining servings");
        var state = chef.getTaskManager().cooking().status(0);
        check(state.equals(phase.equals("cups") ? "need_vessel" : "full"), phase + " actual " + state);
        System.out.println("TLM_PROBE " + phase + " " + state + " remaining=" + pot.getResult());
        equipment(chef, Items.IRON_SWORD);
        if (phase.equals("cups")) {
            var output = WorkInventory.extract(chef, chef.getAvailableInv(false), s -> s.is(item(TEA)), 4, null);
            check(output.getCount() == 4, "isolate first servings");
            barrel.setItem(1, output);
            WorkInventory.give(chef, barrel.removeItemNoUpdate(0));
            var bag = chef.getAvailableBackpackInv();
            for (int i = 0; i < bag.size(); i++) if (bag.getAmountAsInt(i) == 0) put(chef, i, new ItemStack(Items.STONE, 64));
            barrel.setChanged();
            waitingForSpace = true;
        } else {
            if (phase.equals("full")) {
                waitingForSpace = false;
                check(fullTicks >= 100, "unstable full state " + fullTicks);
                System.out.println("TLM_PROBE full serving held sword throughout, full state ticks=" + fullTicks);
            }
            check(count(chef, item(K + "empty_cup")) == 9 && count(chef, item(TEA)) == 0
                    && barrel.getItem(1).getCount() == 4, "inventory changed while blocked");
            if (!phase.equals("restart")) return;
            var bag = chef.getAvailableBackpackInv();
            for (int i = 0; i < bag.size(); i++) if (ItemUtil.getStack(bag, i).is(Items.STONE)) put(chef, i, ItemStack.EMPTY);
            WorkInventory.give(chef, barrel.removeItemNoUpdate(1));
            barrel.setChanged();
            pours = 4;
            monitor = true;
        }
    }

    private void finish(ServerLevel level) {
        intervals("tea after restart", servings, 8, 5, 10);
        check(!monitor && pours == 12 && ((TeapotBlockEntity) level.getBlockEntity(POT)).getStatus() == 0, "not finished");
        check(count(chef, item(TEA)) == 12 && count(chef, item(K + "empty_cup")) == 1 && count(chef, Items.BUCKET) == 1
                && count(chef, item(TEA + "_bag")) == 0 && count(chef, item(K + "teapot")) == 0, "final ledger");
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "unexpected drops");
        equipment(chef, Items.IRON_SWORD);
    }

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> observe(server.overworld()));
        for (String stage : List.of("start", "paused", "cups", "full", "restart", "finish")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_work_actions_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            switch (stage) {
                                case "start" -> start(level);
                                case "paused" -> paused(level);
                                case "finish" -> finish(level);
                                default -> blocked(level, stage);
                            }
                            System.out.println("TLM_PROBE PASS actions " + stage);
                        } catch (Throwable error) {
                            error.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + error);
                        }
                        return 1;
                    })));
        }
    }
}
