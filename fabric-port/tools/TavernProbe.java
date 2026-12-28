package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.ysbbbbbb.kaleidoscopetavern.block.brew.BarrelBlock;
import com.github.ysbbbbbb.kaleidoscopetavern.block.brew.TapBlock;
import com.github.ysbbbbbb.kaleidoscopetavern.blockentity.brew.BarrelBlockEntity;
import com.github.ysbbbbbb.kaleidoscopetavern.blockentity.brew.PressingTubBlockEntity;
import com.github.ysbbbbbb.kaleidoscopetavern.item.BottleBlockItem;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidConstants;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Kind.*;
import net.minecraft.world.phys.Vec3;

public final class TavernProbe implements DedicatedServerModInitializer {
    private static final String T = "kaleidoscope_tavern:";
    private static final String GLOW = T + "pressing_tub/glow_berries_bucket";
    private static final AABB AREA = new AABB(0, 78, 0, 64, 88, 64);
    private static final int TOTAL = 10;
    private static final int[] pressed = new int[TOTAL + 1];
    private static final int[] last = new int[TOTAL + 1];
    private static final boolean[] airborne = new boolean[TOTAL + 1];
    private static final Set<Integer> fruit = new HashSet<>(), staged = new HashSet<>();
    private static final Map<Integer, EntityMaid> workers = new TreeMap<>();
    private static final Map<Integer, String> info = new HashMap<>();
    private static String failure = "";
    private static boolean interventions, raisedBefore, raisedAfter, handoff;
    private static long pressResume;
    private static boolean tanks, basic;
    private static final int[] amounts = new int[7], fills = new int[7], gaps = new int[7];

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (workers.isEmpty() || !failure.isEmpty()) return;
            try {
                for (var entry : workers.entrySet()) observe(server.overworld(), entry.getKey(), entry.getValue());
            } catch (Throwable problem) {
                failure = problem.toString();
                problem.printStackTrace();
            }
        });
        for (var mode : List.of("basic", "tanks", "start", "edges", "pause", "trace", "check", "resume", "continue", "return", "finish")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_tavern_" + mode).requires(source -> source.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            if (mode.equals("basic")) {
                                basic = true;
                                System.out.println("TLM_PROBE PASS tavern basic");
                                return 1;
                            }
                            if (mode.equals("tanks")) {
                                tanks = true;
                                ServerConfig.TANK_INTERVAL.set(1);
                                System.out.println("TLM_PROBE PASS tavern tanks");
                                return 1;
                            }
                            if (mode.equals("pause") || mode.equals("return")) handoff = true;
                            if (mode.equals("edges") || mode.equals("pause")) interventions = true;
                            if (mode.equals("start") || mode.equals("edges") || mode.equals("pause")) setup(level);
                            else if (mode.equals("continue") || mode.equals("return")) {
                                interventions = raisedBefore = raisedAfter = true;
                                inspect(level, "resume");
                                if (handoff) {
                                    for (int n : List.of(4, 5)) {
                                        parked(level, n);
                                        workers.get(n).setTask(new TaskCooking());
                                    }
                                    System.out.println("TLM_PROBE resumed both real bottles after task changes and a restart");
                                }
                            } else inspect(level, mode);
                            System.out.println("TLM_PROBE PASS tavern " + mode);
                        } catch (Throwable problem) {
                            problem.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + problem);
                        }
                        return 1;
                    })));
        }
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static BlockPos origin(int n) {
        return new BlockPos(9 + (n - 1) % 4 * 15, 80, 10 + (n - 1) / 4 * 20);
    }

    private static Direction facing(int n) {
        return Direction.from2DDataValue(n % 4);
    }

    private static BlockPos tap(int n) {
        return origin(n).relative(facing(n), 2).above();
    }

    private static String recipe(int n) {
        if (basic && n <= 6) return T + (n == 2 ? "barrel/wine" : "barrel/whiskey");
        return switch (n) {
            case 2 -> "kaleidoscope_orchard:barrel/grape_wine";
            case 3 -> "kaleidoscope_world_liquor:barrel/absolut_vodka";
            default -> n > 6 ? GLOW : T + "barrel/whiskey";
        };
    }

    private static ItemStack pack(Item kind, List<ItemStack> stacks) {
        var carrier = new ItemStack(kind);
        if (kind instanceof BundleItem) {
            var bundle = new BundleContents.Mutable(BundleContents.EMPTY);
            for (var stack : stacks) check(bundle.tryInsert(stack) > 0 && stack.isEmpty(), "bundle capacity");
            carrier.set(DataComponents.BUNDLE_CONTENTS, bundle.toImmutable());
        } else carrier.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(stacks));
        return carrier;
    }

    private static void setup(ServerLevel level) {
        var book = Cookbook.get(level);
        System.out.println("TLM_PROBE recipes " + book.dishes(TAVERN_BARREL).size() + " barrels " + book.dishes(PRESS).size() + " tubs");
        // Orchard adds the same grape-juice inputs. Without it, Tavern's base wine should be usable again.
        check((book.find(Identifier.parse(T + "barrel/wine")) != null) == basic,
                basic ? "base wine missing" : "shadowed wine listed");
        for (int n = 1; n <= TOTAL; n++) {
            var dish = book.find(Identifier.parse(recipe(n)));
            check(dish != null, "missing " + recipe(n));
            var pos = origin(n);
            var box = new ArrayList<ItemStack>();
            var pouch = new ArrayList<ItemStack>();
            var maid = new EntityMaid(level);
            var start = pos.relative(facing(n), n == 7 ? 5 : 3);
            maid.snapTo(start.getX() + 0.5, 80, start.getZ() + 0.5, 0, 0);
            maid.setCustomName(Component.literal("cook" + n));
            maid.setOwnerReference(EntityReference.of(new UUID(0, 738)));
            maid.setInvulnerable(true);
            maid.setSchedule(MaidSchedule.ALL);
            maid.getSchedulePos().changeHomeMode(maid, true);
            maid.setTask(new TaskCooking());
            maid.setPickup(false);
            maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
            check(ItemChefHat.brewLevel(hat) == 6, "default grade");
            if (n <= 6) {
                var barrel = (BarrelBlock) BuiltInRegistries.BLOCK.getValue(TAVERN_BARREL.block);
                var state = barrel.defaultBlockState().setValue(BarrelBlock.FACING, facing(n));
                level.setBlockAndUpdate(pos, state);
                barrel.setPlacedBy(level, pos, state, null, new ItemStack(barrel));
                for (var part : BlockPos.betweenClosed(pos.offset(-1, 0, -1), pos.offset(1, 2, 1)))
                    check(Kitchen.Kind.station(level, part).equals(pos), "barrel part " + part);
                var tap = BuiltInRegistries.BLOCK.getValue(Identifier.parse(T + "tap"));
                level.setBlockAndUpdate(tap(n), tap.defaultBlockState().setValue(TapBlock.FACING, facing(n)));
                check(level.getBlockState(tap(n)).is(tap), "tap " + n);
                if (n < 6) ItemChefHat.setBrewLevel(hat, interventions && n >= 3 ? 1 : n);
                if (interventions && n == 1) level.setBlockAndUpdate(tap(n), Blocks.AIR.defaultBlockState());
                if (interventions && n == 3) level.setBlockAndUpdate(tap(n).below(), Blocks.GOLD_BLOCK.defaultBlockState());
                for (int i = 0; i < dish.ingredients().size(); i++) {
                    var ingredient = dish.ingredients().get(i).items().findFirst().orElseThrow().value();
                    if (i < 4 && tanks && n <= 4) {
                        if (i != 0) continue;
                        var fluid = BuiltInRegistries.FLUID.stream()
                                .filter(f -> f.getBucket() == ingredient && f.defaultFluidState().isSource()).findFirst().orElseThrow();
                        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
                        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 2, new ItemStack(InitItems.IBUKI_GOURD));
                        var rule = maid.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK);
                        rule.enabled = true;
                        rule.reserve = n == 4 ? 1 : 0;
                        box.add(new ItemStack(n == 4 ? ingredient : Items.BUCKET));
                        amounts[n] = n == 4 ? 3000 : 4000;
                        var tank = maid.getBackpackManager().getTankData();
                        tank.loadFluidTag(TankBackpackData.fluidTag(level.registryAccess(),
                                FluidVariant.of(fluid), amounts[n] / 1000 * FluidConstants.BUCKET));
                        System.out.println("TLM_PROBE tank " + n + " " + ingredient + " " + maid.getBackpackManager().automation().workSupply());
                    } else if (i < 4) box.add(new ItemStack(ingredient));
                    else {
                        box.add(new ItemStack(ingredient, 11));
                        pouch.add(new ItemStack(ingredient, 5));
                    }
                }
                box.add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(T + "empty_bottle")), 16));
            } else {
                level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.getValue(PRESS.block).defaultBlockState());
                if (n == 8) level.setBlockAndUpdate(pos.above(2), Blocks.STONE.defaultBlockState());
                if (n == 9) level.setBlockAndUpdate(pos, level.getBlockState(pos)
                        .setValue(com.github.ysbbbbbb.kaleidoscopetavern.block.brew.PressingTubBlock.TILT, true));
                box.add(new ItemStack(Items.BUCKET));
                pouch.add(new ItemStack(Items.GLOW_BERRIES, 8));
            }
            ItemChefHat.select(hat, dish);
            ItemChefHat.bind(hat, level, pos);
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, hat);
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 3, new ItemStack(InitItems.INVENTORY_ASTROLABE));
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, pack(Items.SHULKER_BOX, box));
            if (!pouch.isEmpty()) ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, pack(Items.BUNDLE, pouch));
            check(level.addFreshEntity(maid), "spawn");
            workers.put(n, maid);
        }
    }

    private static void raise(EntityMaid maid, int grade) {
        var hat = ItemUtil.getStack(maid.getMaidBauble(), 0).copy();
        check(ItemChefHat.brewLevel(hat) == 1, "initial grade " + grade);
        ItemChefHat.setBrewLevel(hat, grade);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, hat);
        System.out.println("TLM_PROBE raised target to " + grade);
    }

    private static void parked(ServerLevel level, int n) {
        var maid = workers.get(n);
        var dish = Cookbook.get(level).find(Identifier.parse(recipe(n)));
        var bottle = level.getBlockState(tap(n).below()).getBlock().asItem();
        check(maid.getTask() == TaskManager.getIdleTask(), "cook resumed on its own " + n);
        check(!maid.getItemManager().holdingWorkItem() && maid.equippedMainHand().is(Items.IRON_SWORD), "wrong hand " + n);
        check(n == 4 ? dish.carrier().test(bottle.getDefaultInstance()) : dish.result().is(bottle), "bottle altered " + n);
        check(count(stock(maid), dish.result().getItem()) == 0, "took a bottle while idle " + n);
    }

    private static void observe(ServerLevel level, int n, EntityMaid maid) {
        var pos = origin(n);
        var work = maid.getTaskManager().cooking();
        var main = maid.equippedMainHand();
        if (n <= 6) {
            if (level.getGameTime() > 2000 && level.getGameTime() % 20 != 0) return;
            var barrel = (BarrelBlockEntity) level.getBlockEntity(pos);
            int grade = barrel.getBrewLevel();
            if (tanks && n <= 4 && amounts[n] > 0) {
                var amount = maid.getBackpackManager().getTankData().getDataAccess().get(0);
                if (main.is(Items.BUCKET)) gaps[n]++;
                if (amount != amounts[n]) {
                    var liquid = Cookbook.get(level).find(Identifier.parse(recipe(n))).ingredients().getFirst();
                    System.out.println("TLM_PROBE poured " + n + " -> " + amount + " after " + gaps[n] + " empty ticks, " + main);
                    check(amount == amounts[n] - 1000 && barrel.isOpen() && liquid.test(main) && gaps[n] >= 5, "bad draw " + n);
                    amounts[n] = amount;
                    fills[n]++;
                    gaps[n] = 0;
                }
            }
            if (interventions && grade == 1 && (n == 4 || n == 5)) {
                var tapState = level.getBlockState(tap(n));
                boolean open = tapState.getValue(TapBlock.OPEN);
                if (n == 4 && !raisedBefore && !level.isEmptyBlock(tap(n).below())) {
                    check(!open, "no chance to change grade before opening tap");
                    raise(maid, n);
                    if (handoff) maid.setTask(TaskManager.getIdleTask());
                    raisedBefore = true;
                }
                if (n == 5 && !raisedAfter && open) {
                    raise(maid, n);
                    if (handoff) maid.setTask(TaskManager.getIdleTask());
                    raisedAfter = true;
                }
            }
            if (grade > 0 && grade < n) {
                if (!interventions || n == 2 || n == 6) check(level.isEmptyBlock(tap(n).below()), "early bottling " + n);
                else check(barrel.getOutput().getStackInSlot(0).getCount() >= (n == 5 ? 15 : 16), "early pour " + n);
            }
            if (main.is(Items.WHEAT) && main.getCount() == 16) staged.add(n);
            if ((n == 1 || n == 2 || n == 6) && (barrel.getBrewLevel() != 0 || !work.status(0).startsWith("need_"))) {
                String detail = work.status(0) + " " + main
                        + " volume=" + barrel.getFluid().getFluidAmountMb() + " grain=" + barrel.getIngredient().getStackInSlot(0)
                        + " recipe=" + barrel.getRecipeId() + " open=" + barrel.isOpen() + " grade=" + grade + " bottles=" + barrel.getOutput().getStackInSlot(0)
                        + " below=" + level.getBlockState(tap(n).below()).getBlock();
                if (!detail.equals(info.put(n, detail))) System.out.println("TLM_PROBE distill " + n + " " + level.getGameTime() + " " + detail);
            }
            return;
        }
        var tub = (PressingTubBlockEntity) level.getBlockEntity(pos);
        if (!tub.isEmpty() && fruit.add(n)) check(tub.getItem(0).getCount() == 8 && tub.getFluidAmount() == 0, "instant juice " + n);
        if (!maid.onGround() && maid.getY() > 81.15) airborne[n] = true;
        int amount = tub.getFluidAmount();
        if (amount > last[n]) {
            System.out.println("TLM_PROBE press " + n + " t=" + level.getGameTime() + " liquid=" + amount + " airborne=" + airborne[n]);
            check(airborne[n] && amount - last[n] == 125, "non-physical press " + n);
            airborne[n] = false;
            pressed[n]++;
        }
        if (handoff && n == 7 && (pressed[n] == 3 || pressResume > 0)) {
            if (pressResume > 0) {
                check(maid.getTask() == TaskManager.getIdleTask() && work.status(0).equals("paused"), "tub job still active");
                check(maid.getY() <= pos.getY() + 0.51, "spurious jump leaving tub at " + level.getGameTime());
                check(amount == 375 && tub.getItem(0).getCount() == 5, "tub changed while idle");
            }
            if (pressResume == 0) {
                maid.setTask(TaskManager.getIdleTask());
                pressResume = level.getGameTime() + 40;
                // Give the new task a real path out of the tub. Its rim is only a quarter block high.
                maid.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(pos.east(4), .24F, 0));
            } else if (pressResume > 0 && level.getGameTime() >= pressResume) {
                check(maid.distanceToSqr(Vec3.atCenterOf(pos)) > 1.0, "idle task never left the tub");
                maid.setTask(new TaskCooking());
                pressResume = -1;
                System.out.println("TLM_PROBE walked out without jumping, resumed after 40 ticks with 5 berries and 375 mB");
            }
        }
        last[n] = amount;
    }

    private static List<ItemStack> stock(EntityMaid maid) {
        var result = new ArrayList<ItemStack>();
        InventoryAstrolabe.preview(maid, result);
        var inv = maid.getAvailableInv(false);
        for (int slot = 0; slot < inv.size(); slot++) {
            var stack = ItemUtil.getStack(inv, slot);
            if (!stack.isEmpty() && !stack.is(Items.SHULKER_BOX) && !stack.is(Items.BUNDLE)) result.add(stack);
        }
        return result;
    }

    private static int count(List<ItemStack> stock, Item item) {
        return stock.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static void inspect(ServerLevel level, String mode) {
        if (mode.equals("resume")) {
            for (var maid : level.getEntitiesOfClass(EntityMaid.class, AREA))
                workers.put(Integer.parseInt(maid.getName().getString().substring(4)), maid);
        }
        check(workers.size() == TOTAL, "workers " + workers.size());
        for (int n = 1; n <= TOTAL; n++) {
            var maid = workers.get(n);
            System.out.println("TLM_PROBE summary " + n + " " + maid.getTaskManager().cooking().status(0) + " "
                    + maid.blockPosition().toShortString() + " " + stock(maid));
        }
        check(failure.isEmpty(), failure);
        if (mode.equals("trace")) {
            if (interventions) {
                check(raisedBefore && raisedAfter, "missed mid-bottle edits " + raisedBefore + "/" + raisedAfter);
                check(workers.get(1).getTaskManager().cooking().status(0).equals("need_tap"), "missing tap not recognized");
                check(workers.get(3).getTaskManager().cooking().status(0).equals("bottle_space")
                        && level.getBlockState(tap(3).below()).is(Blocks.GOLD_BLOCK), "took over occupied spot");
                var tap = BuiltInRegistries.BLOCK.getValue(Identifier.parse(T + "tap"));
                var outlet = tap(1);
                workers.get(1).snapTo(outlet.getX() + 0.5, outlet.getY() - 1, outlet.getZ() + 0.5, 0, 0);
                level.setBlockAndUpdate(outlet, tap.defaultBlockState().setValue(TapBlock.FACING, facing(1)));
                raise(workers.get(3), 3);
                level.setBlockAndUpdate(tap(3).below(), Blocks.AIR.defaultBlockState());
                System.out.println("TLM_PROBE replaced missing tap and cleared blocked bottle position");
            }
            // Add an independent order only after sealing. A single bound hat must not consume unrelated stock.
            var cook = workers.get(6);
            var barrel = (BarrelBlockEntity) level.getBlockEntity(origin(6));
            check(!barrel.isOpen() && barrel.getBrewLevel() == 1, "barrel not sealed yet");
            var oven = origin(6).relative(facing(6), 3).relative(facing(6).getClockWise(), 2);
            level.setBlockAndUpdate(oven, Blocks.FURNACE.defaultBlockState());
            var side = new ItemStack(InitItems.SCARLET_CHEF_HAT);
            ItemChefHat.select(side, Cookbook.get(level).find(Identifier.parse("minecraft:baked_potato")));
            ItemChefHat.bind(side, level, oven);
            ItemsUtil.setStackInSlot(cook.getMaidInv(), 2, new ItemStack(Items.POTATO));
            ItemsUtil.setStackInSlot(cook.getMaidInv(), 3, new ItemStack(Items.COAL));
            ItemsUtil.setStackInSlot(cook.getMaidBauble(), 1, side);
            return;
        }
        if (mode.equals("resume")) return;
        if (handoff && mode.equals("check")) {
            check(pressResume == -1, "missed task change in tub");
            parked(level, 4);
            parked(level, 5);
        }
        var dinner = stock(workers.get(6));
        check(count(dinner, Items.BAKED_POTATO) == 1 && count(dinner, Items.POTATO) == 0, "side order " + dinner);
        System.out.println("TLM_PROBE order completed alongside aging, potato=1 phase=" + mode);
        for (int n = 1; n <= TOTAL; n++) {
            var maid = workers.get(n);
            var stock = stock(maid);
            var dish = Cookbook.get(level).find(Identifier.parse(recipe(n)));
            if (n > 6) {
                if (n == 8 || n == 9) {
                    check(count(stock, Items.GLOW_BERRIES) == 8 && count(stock, Items.BUCKET) == 1, "obstructed tub " + n);
                } else {
                    if (mode.equals("check")) check(pressed[n] == 8, "real landings " + n + " " + pressed[n]);
                    check(count(stock, dish.result().getItem()) == 1 && count(stock, Items.GLOW_BERRIES) == 0, "tub output " + n);
                }
            } else {
                var barrel = (BarrelBlockEntity) level.getBlockEntity(origin(n));
                if (tanks && n <= 4) {
                    check(maid.getBackpackManager().getTankData().getDataAccess().get(0) == 0, "residual fluid " + n);
                    if (mode.equals("check")) check(fills[n] == (n == 4 ? 3 : 4), "draw count " + n);
                }
                check(count(stock, Items.BUCKET) == (tanks && n <= 4 ? 1 : 4), "returned buckets " + n);
                if (n == 1 || mode.equals("finish")) {
                    check(count(stock, dish.result().getItem()) == 16, "bottles " + n);
                    int first = 0;
                    for (var stack : stock) if (stack.is(dish.result().getItem())) {
                        int actual = BottleBlockItem.getBrewLevel(stack);
                        if (interventions && n == 5 && actual == 1) first += stack.getCount();
                        else check(actual == n, "grade " + n + " got " + actual);
                    }
                    if (interventions && n == 5) check(first == 1, "lost bottle already tapped " + first);
                    System.out.println("TLM_PROBE output " + n + " correct=" + (16 - first) + " in-flight=" + first);
                    check(barrel.getBrewLevel() == 0 && level.isEmptyBlock(tap(n).below()), "unfinished " + n);
                } else {
                    check(barrel.getBrewLevel() == 1 && dish.id().equals(barrel.getRecipeId()), "recipe " + n + " " + barrel.getRecipeId());
                    int early = interventions && n == 5 ? 1 : 0;
                    check(barrel.getOutput().getStackInSlot(0).getCount() == 16 - early
                            && count(stock, dish.result().getItem()) == (handoff ? 0 : early), "stock " + n);
                }
                if (mode.equals("check") && n == 6) check(staged.contains(n), "staged wheat");
            }
            check(maid.equippedMainHand().is(Items.IRON_SWORD) && count(stock, Items.IRON_SWORD) == 1, "original hand " + n);
        }
    }
}
