package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.StockpotBlockEntity;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Kind.*;

/** Exercises real tap ticks, actual cauldron interactions and the maid's scheduled working brain. */
public final class KitchenWaterProbe implements DedicatedServerModInitializer {
    private static final String K = "kaleidoscope_cookery:";
    private static final String C = "kaleidoscope_chinesefood:";
    private static final String RICE = K + "stockpot/rice_1";
    private static final String TEA = C + "teapot/dianhong_tea";
    private static final String LID = K + "stockpot_lid";
    private static final AABB AREA = new AABB(0, 76, 0, 64, 88, 64);
    private static final GameProfile USER = new GameProfile(UUID.fromString("53f83c10-826b-44f6-8a74-baf20090c9c3"), "TapTester");
    private static final List<Long> intervals = new ArrayList<>();
    private static final List<Long> durations = new ArrayList<>();
    private static long ingredientAt;
    private static long openedAt;
    private static boolean tracing;
    private static boolean overlap;
    private static EntityMaid observed;
    private static EntityMaid teaCook;
    private static int emptyBucketTicks, fullBucketTicks, tapTicks;
    private static WalkTarget lastWalk;
    private static final Map<EntityMaid, Direction> byShelf = new HashMap<>();
    private static int shifted;
    private static int prematureStrolls;
    private static int idleStrolls;

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!byShelf.isEmpty()) {
                var level = server.overworld();
                byShelf.entrySet().removeIf(entry -> {
                    var d = entry.getValue();
                    var pos = home(d.get2DDataValue()).relative(d, 4);
                    if (!pot(level, pos).hasLid()) return false;
                    // Model a nudge against the edge of the shelf while the rice is cooking.
                    var maid = entry.getKey();
                    var from = Vec3.atBottomCenterOf(pos).relative(d, -1.81);
                    maid.snapTo(from.x(), from.y(), from.z(), 0, 0);
                    System.out.println("TLM_PROBE nudge " + d + " " + maid.getEyePosition() + " pot=" + pos);
                    shifted++;
                    return true;
                });
            }
            if (!tracing) return;
            if (teaCook != null) {
                var main = teaCook.equippedMainHand();
                if (main.is(Items.BUCKET)) emptyBucketTicks++;
                if (main.is(Items.WATER_BUCKET) && ++fullBucketTicks == 4) {
                    // Close a menu before reaching the kettle. The bucket is now in the bag, still reserved for tea.
                    teaCook.getItemManager().menuClosed();
                    check(teaCook.equippedMainHand().is(Items.IRON_SWORD), "could not put away water bucket");
                    expect(teaCook, "water_bucket", 1);
                    System.out.println("TLM_PROBE put away active water bucket, gourd checks every tick");
                }
                if (main.isEmpty() && teaCook.getItemManager().holdingWorkItem()) tapTicks++;
            }
            var world = server.overworld();
            var pos = home(0).east();
            var pot = pot(world, pos);
            long now = world.getGameTime();
            if (observed != null) {
                var walk = observed.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
                if (walk != null && walk != lastWalk && walk.getSpeedModifier() == 0.3f) {
                    var state = observed.getTaskManager().cooking().status(0);
                    if (intervals.size() >= (ServerConfig.COOKING_ACTION_RANDOM.get() == 0 ? 5 : 14)) {
                        idleStrolls++;
                    } else if (state.equals("idle") || state.equals("finished") || observed.getTaskManager().isCookingBusy()) {
                        if (++prematureStrolls <= 5) {
                            System.out.println("TLM_PROBE walk before serving " + now + " after " + intervals.size()
                                    + " state=" + state + " from " + observed.blockPosition() + " to "
                                    + walk.getTarget().currentBlockPosition());
                        }
                    }
                }
                lastWalk = walk;
            }
            if (opened(world, pos)) {
                if (openedAt == 0) openedAt = now;
            } else if (openedAt > 0) {
                durations.add(now - openedAt);
                openedAt = 0;
            }
            if (pot.getStatus() == 1 && !pot.isEmpty() && !pot.hasLid() && ingredientAt == 0) ingredientAt = now;
            if (pot.hasLid() && ingredientAt > 0) {
                intervals.add(now - ingredientAt);
                ingredientAt = 0;
            }
            if (opened(world, home(10).east()) && opened(world, home(10).west())) overlap = true;
        });
        for (var stage : List.of("manual", "interrupt", "resumed", "inspect", "fixed", "check", "reload", "vanilla", "slow",
                "start_flow", "supply_flow", "save_flow", "restart_flow", "finish_flow", "edge", "edge_check",
                "occupied", "refill", "served", "shelf", "shelf_check")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_water_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            switch (stage) {
                                case "vanilla" -> vanilla(level);
                                case "slow" -> slow(level);
                                case "manual" -> manual(level);
                                case "interrupt" -> interrupt(level);
                                case "resumed" -> resumed(level);
                                case "inspect" -> inspect(level);
                                case "fixed" -> fixed(level);
                                case "check" -> finish(level);
                                case "reload" -> reload(level);
                                case "start_flow" -> startFlow(level);
                                case "supply_flow" -> supplyFlow(level);
                                case "save_flow" -> saveFlow(level);
                                case "restart_flow" -> restartFlow(level, false);
                                case "finish_flow" -> restartFlow(level, true);
                                case "edge" -> edge(level);
                                case "edge_check" -> checkEdge(level);
                                case "occupied" -> occupied(level);
                                case "refill" -> checkCauldron(level, false);
                                case "served" -> checkCauldron(level, true);
                                case "shelf" -> shelf(level);
                                case "shelf_check" -> checkShelf(level);
                            }
                            System.out.println("TLM_PROBE PASS water " + stage);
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

    private static void water(ServerLevel level, BlockPos pos, int height) {
        level.setBlockAndUpdate(pos, height == 0 ? Blocks.CAULDRON.defaultBlockState()
                : Blocks.WATER_CAULDRON.defaultBlockState().setValue(BlockStateProperties.LEVEL_CAULDRON, height));
    }

    private static int height(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (state.is(Blocks.CAULDRON)) return 0;
        return state.is(Blocks.WATER_CAULDRON) ? state.getValue(BlockStateProperties.LEVEL_CAULDRON) : -1;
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

    private static boolean opened(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos.above()).getValueOrElse(BlockStateProperties.OPEN, false);
    }

    private static StockpotBlockEntity pot(ServerLevel level, BlockPos pos) {
        return (StockpotBlockEntity) Objects.requireNonNull(level.getBlockEntity(pos), "missing pot " + pos);
    }

    private static void use(ServerLevel level, BlockPos pos, ItemStack held) {
        var player = FakePlayer.get(level, USER);
        player.snapTo(pos.getX() + 0.5, 80, pos.getZ() + 1.5, 0, 0);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        level.getBlockState(pos).useItemOn(held, level, player, InteractionHand.MAIN_HAND, hit);
    }

    private static void manual(ServerLevel level) {
        int n = 0;
        for (var direction : Direction.Plane.HORIZONTAL) {
            var pos = home(12 + n);
            station(level, pos, SOUP);
            placeTap(level, pos, direction, 1 + n % 3);
            use(level, pos.above(), ItemStack.EMPTY);
            check(opened(level, pos) && pot(level, pos).getStatus() == 0, "immediate fill " + n);
            n++;
        }
        for (int i = 0; i <= 3; i++) {
            var pos = home(i);
            water(level, pos, i);
            placeTap(level, pos, Direction.WEST, 1);
            use(level, pos.above(), ItemStack.EMPTY);
        }
        for (int i = 4; i < 9; i++) {
            var pos = home(i);
            station(level, pos, SOUP);
            placeTap(level, pos, Direction.WEST, 2);
            use(level, pos.above(), ItemStack.EMPTY);
        }
    }

    private static void interrupt(ServerLevel level) {
        for (int n = 12; n < 16; n++) {
            check(opened(level, home(n)) && pot(level, home(n)).getStatus() == 0, "did not wait for tap " + n);
        }
        water(level, home(4).east().above(), 0);
        level.setBlockAndUpdate(home(5), Blocks.STONE.defaultBlockState());
        use(level, home(6).above(), ItemStack.EMPTY);
        use(level, home(7), stack(LID, 1));
        check(pot(level, home(7)).hasLid(), "could not add lid");
        use(level, home(8), new ItemStack(Items.MILK_BUCKET));
        check(pot(level, home(8)).getStatus() == 1, "could not add milk");
        FakePlayer.get(level, USER).getInventory().clearContent();
    }

    private static void resumed(ServerLevel level) {
        int n = 0;
        for (var direction : Direction.Plane.HORIZONTAL) {
            var pos = home(12 + n);
            check(height(level, pos.above().relative(direction.getOpposite())) == 1 + n % 3, "source decreased " + n);
            check(!opened(level, pos) && pot(level, pos).getStatus() == 1 && pot(level, pos).isEmpty()
                    && pot(level, pos).getSoupBaseId().equals(Identifier.withDefaultNamespace("water")), "bad stockpot " + n);
            check(height(level, home(n)) == 3 && height(level, home(n).east().above()) == 1, "cauldron " + n);
            n++;
        }
        check(pot(level, home(4)).getStatus() == 0 && height(level, home(4).east().above()) == 0, "lost supply");
        check(level.getBlockState(home(5)).is(Blocks.STONE), "replacement overwritten");
        check(pot(level, home(6)).getStatus() == 0, "closed tap filled");
        check(pot(level, home(7)).getStatus() == 0 && pot(level, home(7)).hasLid(), "locked pot");
        check(pot(level, home(8)).getSoupBaseId().getPath().equals("milk"), "replaced milk");
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).stream().noneMatch(d -> d.getItem().is(Items.BUCKET)), "tap leaked empty bucket");
        var user = FakePlayer.get(level, USER);
        use(level, home(12), new ItemStack(Items.BUCKET));
        check(user.getMainHandItem().is(Items.WATER_BUCKET) && pot(level, home(12)).getStatus() == 0, "scoop from tap-filled pot");
        user.getInventory().clearContent();
        System.out.println("TLM_PROBE four facings, source heights 1..3, all receivers 0..3, restart, missing source, stone, closed, lid and milk passed");
        for (int i = 0; i < 16; i++) {
            var p = home(i);
            for (var block : BlockPos.betweenClosed(p.offset(-1, 0, -1), p.offset(1, 1, 1))) {
                level.setBlockAndUpdate(block, Blocks.AIR.defaultBlockState());
            }
            level.setBlockAndUpdate(p.below(), Blocks.STONE.defaultBlockState());
        }
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, AREA)) drop.discard();
        workers(level);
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

    private static void sink(ServerLevel level, int index, int distance, int start) {
        var pos = home(index).east(distance);
        water(level, pos, start);
        placeTap(level, pos, Direction.WEST, 2);
    }

    private static void vanilla(ServerLevel level) {
        check(BuiltInRegistries.BLOCK.getOptional(Identifier.parse("kaleidoscope_tavern:tap")).isEmpty(), "tavern present");
        ServerConfig.COOKING_ACTION_INTERVAL.set(60);
        ServerConfig.COOKING_ACTION_RANDOM.set(60);
        MaidConfig.MAID_WORK_RANGE.set(7);
        for (int i = 0; i < 5; i++) {
            var worker = cook(level, i, "noTap" + i, stack(K + "rice", 1), stack(LID, 1), stack("bowl", 1));
            var pos = home(i).east();
            bind(level, worker, 0, pos, RICE);
            switch (i) {
                case 0 -> {
                    water(level, home(i).west(), 3);
                    ItemsUtil.setStackInSlot(worker.getMaidInv(), 3, new ItemStack(Items.BUCKET));
                }
                case 1 -> ItemsUtil.setStackInSlot(worker.getMaidInv(), 3, new ItemStack(Items.WATER_BUCKET));
                case 2 -> use(level, pos, new ItemStack(Items.WATER_BUCKET));
                case 3 -> {
                    use(level, pos, new ItemStack(Items.MILK_BUCKET));
                    ItemsUtil.setStackInSlot(worker.getMaidInv(), 3, new ItemStack(Items.WATER_BUCKET));
                }
                case 4 -> {
                    water(level, home(i).west(), 3);
                    ItemsUtil.setStackInSlot(worker.getMaidInv(), 3, new ItemStack(Items.BUCKET));
                    for (var block : BlockPos.betweenClosed(pos.offset(-1, 0, -1), pos.offset(1, 2, 1))) {
                        if (!block.equals(pos) && !block.equals(pos.above())) level.setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
                    }
                    worker.snapTo(home(i).south(3).getX() + 0.5, 80, home(i).getZ() + 3.5, 0, 0);
                }
            }
        }
        FakePlayer.get(level, USER).getInventory().clearContent();
        var wok = cook(level, 5, "maxWok", stack("cod", 2), stack(K + "oil", 2), stack(K + "kitchen_shovel", 1));
        bind(level, wok, 0, home(5).east(), K + "pot/cooked_cod");
        tracing = true;
    }

    private static void slow(ServerLevel level) {
        var workers = level.getEntitiesOfClass(EntityMaid.class, AREA);
        check(workers.size() == 6, "missing slow cook");
        for (var chef : workers) {
            if (chef.getName().getString().equals("maxWok")) {
                expect(chef, "cooked_cod", 2);
                expect(chef, K + "kitchen_shovel", 1);
                continue;
            }
            int i = Integer.parseInt(chef.getName().getString().substring(5));
            expect(chef, "bucket", i == 2 || i == 3 ? 0 : 1);
            expect(chef, "water_bucket", i == 3 ? 1 : 0);
            expect(chef, LID, 1);
            expect(chef, K + "cooked_rice", i < 3 ? 1 : 0);
            expect(chef, K + "rice", i < 3 ? 0 : 1);
            expect(chef, "bowl", i < 3 ? 0 : 1);
        }
        check(height(level, home(0).west()) == 0 && height(level, home(4).west()) == 3, "unreachable water use");
        check(pot(level, home(3).east()).getSoupBaseId().getPath().equals("milk"), "milk changed");
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "loose items");
        check(intervals.size() == 1 && intervals.getFirst() >= 60 && intervals.getFirst() <= 120, "slow timing " + intervals);
        System.out.println("TLM_PROBE complete without tavern, stocked, prefilled, milk, unreachable, two wok dishes, timed " + intervals);
        tracing = false;
    }

    private static void workers(ServerLevel level) {
        check(ServerConfig.COOKING_ACTION_INTERVAL.get() == 5 && ServerConfig.COOKING_ACTION_RANDOM.get() == 5, "defaults");
        MaidConfig.MAID_WORK_RANGE.set(7);
        var rice = cook(level, 0, "rice", stack(K + "rice", 14), stack(LID, 1), stack("bowl", 14));
        observed = rice;
        bind(level, rice, 0, home(0).east(), RICE);
        placeTap(level, home(0).east(), Direction.WEST, 1);
        var box = stack("blue_shulker_box", 1);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(stack("diamond", 2),
                stack(C + "dianhong_tea_bag", 1), stack(K + "empty_cup", 12))));
        var bundle = new ItemStack(Items.BUNDLE);
        var contents = new BundleContents.Mutable(BundleContents.EMPTY);
        check(contents.tryInsert(stack("bucket", 1)) == 1, "bucket into bundle");
        bundle.set(DataComponents.BUNDLE_CONTENTS, contents.toImmutable());
        var tea = cook(level, 1, "tea", box, bundle);
        ItemsUtil.setStackInSlot(tea.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        // The gourd must not take the water the cook has just drawn for tea, even if checked every tick.
        teaCook = tea;
        tea.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        tea.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
        ItemsUtil.setStackInSlot(tea.getMaidBauble(), 2, new ItemStack(InitItems.IBUKI_GOURD));
        tea.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK).enabled = true;
        ServerConfig.TANK_INTERVAL.set(1);
        bind(level, tea, 0, home(1).west(), TEA);
        sink(level, 1, 5, 1);
        var bucket = cook(level, 2, "bucket", stack("bucket", 1), stack(K + "rice", 1), stack(LID, 1), stack("bowl", 1));
        bind(level, bucket, 0, home(2).west(), RICE);
        water(level, home(2).east(2), 3);
        for (int i = 3; i <= 6; i++) {
            var chef = cook(level, i, "guard" + i, stack("bucket", 2), stack(K + "empty_cup", 12));
            if (i != 4) ItemsUtil.setStackInSlot(chef.getMaidInv(), 2, stack(C + "dianhong_tea_bag", 1));
            bind(level, chef, 0, home(i).west(), TEA);
            if (i == 3) {
                // A full source on a wall with no receiver must never be emptied with a bucket.
                placeTap(level, home(i).east(2), Direction.WEST, 3);
            } else if (i == 6) {
                water(level, home(i).east(2), 2);
            } else {
                sink(level, i, 2, 0);
                if (i == 5) {
                    var inv = chef.getAvailableInv(false);
                    for (int s = 0; s < inv.size(); s++) {
                        if (cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil.getStack(inv, s).isEmpty()) {
                            ItemsUtil.setStackInSlot(inv, s, new ItemStack(Items.COBBLESTONE, 64));
                        }
                    }
                }
            }
        }
        var two = cook(level, 7, "two", stack(K + "rice", 2), stack(LID, 1), stack("bowl", 2), stack("bucket", 1));
        bind(level, two, 0, home(7).west(), RICE);
        sink(level, 7, 2, 0);
        for (int i = 0; i < 2; i++) {
            var worker = cook(level, 8, "shared" + i, stack("bucket", 1), stack(K + "rice", 1), stack(LID, 1), stack("bowl", 1));
            worker.snapTo(home(8).getX() + 0.5, 80, home(8).getZ() + 0.5 + i * 2, 0, 0);
            bind(level, worker, 0, home(8).west().south(i * 2), RICE);
        }
        sink(level, 8, 2, 0);
        // Two cooks and an independent collector must cooperate through real valve and cauldron state.
        var collector = cook(level, 8, "collector", stack("bucket", 2));
        collector.snapTo(home(8).getX() + 2.5, 80, home(8).getZ() - 1.5, 0, 0);
        collector.setTask(new TaskCollectLiquid());
        var automatic = cook(level, 9, "automatic", stack(K + "rice", 1), stack(LID, 1), stack("bowl", 3));
        station(level, home(9).east(), SOUP);
        placeTap(level, home(9).east(), Direction.WEST, 3);
        var dual = cook(level, 10, "dual", stack(K + "rice", 2), stack(LID, 2), stack("bowl", 2));
        bind(level, dual, 0, home(10).east(), RICE);
        bind(level, dual, 1, home(10).west(), RICE);
        placeTap(level, home(10).east(), Direction.WEST, 1);
        placeTap(level, home(10).west(), Direction.EAST, 2);
        var first = cook(level, 11, "first", stack(K + "rice", 1), stack(LID, 1), stack("bucket", 1), stack("bowl", 1));
        bind(level, first, 0, home(11).west(), RICE);
        water(level, home(11).north(), 3);
        sink(level, 11, 2, 0);
        tracing = true;
    }

    private static Map<String, EntityMaid> inspect(ServerLevel level) {
        Map<String, EntityMaid> workers = new TreeMap<>();
        for (var maid : level.getEntitiesOfClass(EntityMaid.class, AREA)) {
            var name = maid.getName().getString();
            if (name.startsWith("restart") || name.equals("collector")) continue;
            var work = maid.getTaskManager().cooking();
            workers.put(name, maid);
            var stacks = inventory(maid).stream().filter(s -> !s.is(Items.COBBLESTONE) && !s.isEmpty()).toList();
            System.out.println("TLM_PROBE chef " + name + " " + work.status(0) + "/" + work.status(1) + " " + stacks + " at " + maid.blockPosition());
        }
        System.out.println("TLM_PROBE timing " + intervals + " taps " + durations + " overlap " + overlap
                + " prematureStrolls=" + prematureStrolls + " idleStrolls=" + idleStrolls);
        for (var item : level.getEntitiesOfClass(ItemEntity.class, AREA)) System.out.println("TLM_PROBE drop " + item.getItem());
        check(workers.size() == 13, "missing worker " + workers.keySet());
        return workers;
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

    private static void fixed(ServerLevel level) {
        var cooks = inspect(level);
        var collectors = level.getEntitiesOfClass(EntityMaid.class, AREA, m -> m.getName().getString().equals("collector"));
        check(collectors.size() == 1, "missing collector");
        expect(collectors.getFirst(), "water_bucket", 2);
        expect(collectors.getFirst(), "bucket", 0);
        check(height(level, home(8).east(3).above()) == 2, "shared source");
        System.out.println("TLM_PROBE shared collector 2 buckets and both cooks, source level 2");
        check(intervals.size() == 14 && intervals.stream().allMatch(t -> 5 <= t && t <= 10)
                && new HashSet<>(intervals).size() >= 3, "random timing " + intervals);
        check(durations.size() == 14 && durations.stream().allMatch(t -> t == 30), "water duration " + durations);
        check(overlap, "waiting time was not shared");
        expect(cooks.get("rice"), K + "cooked_rice", 14);
        expect(cooks.get("rice"), "bucket", 0);
        for (var name : List.of("bucket", "shared0", "shared1", "first", "two", "automatic", "dual")) {
            var maid = cooks.get(name);
            expect(maid, K + "cooked_rice", name.equals("two") || name.equals("dual") ? 2 : 1);
            expect(maid, LID, name.equals("dual") ? 2 : 1);
            expect(maid, "bucket", name.equals("automatic") || name.equals("dual") ? 0 : 1);
            expect(maid, "water_bucket", 0);
        }
        var tank = teaCook.getBackpackManager().getTankData().getDataAccess();
        System.out.println("TLM_PROBE kitchen tap emptyHand=" + tapTicks + " bucket=" + emptyBucketTicks
                + " waterBucket=" + fullBucketTicks + " tank=" + tank.get(0));
        check(tank.get(0) == 0, "gourd took water for tea " + tank.get(0));
        check(tapTicks >= 3 && emptyBucketTicks >= 4 && fullBucketTicks >= 4, "missing water preparation");
        check(teaCook.equippedMainHand().is(Items.IRON_SWORD), "tea cook lost original hand");
        expect(cooks.get("tea"), C + "dianhong_tea", 12);
        expect(cooks.get("tea"), "diamond", 2);
        expect(cooks.get("tea"), "bucket", 1);
        expect(cooks.get("tea"), "water_bucket", 0);
        int free = 0;
        while (free < teaCook.getAvailableBackpackInv().size() && teaCook.getMaidInv().getAmountAsInt(free) != 0) free++;
        check(free < teaCook.getAvailableBackpackInv().size(), "no spare water slot");
        ItemsUtil.setStackInSlot(teaCook.getMaidInv(), free, new ItemStack(Items.WATER_BUCKET));
        for (int i = 3; i <= 6; i++) {
            expect(cooks.get("guard" + i), "bucket", 2);
            expect(cooks.get("guard" + i), "water_bucket", 0);
            expect(cooks.get("guard" + i), K + "empty_cup", 12);
        }
        check(cooks.get("guard5").getTaskManager().cooking().status(0).equals("full"), "full inventory warning");
        check(height(level, home(0).east(2).above()) == 1 && height(level, home(1).east(6).above()) == 2
                && height(level, home(3).east(3).above()) == 3 && height(level, home(9).east(2).above()) == 3, "supply changed");
        for (int i : List.of(1, 2, 4, 5, 7, 8, 11)) {
            check(height(level, home(i).east(i == 1 ? 5 : 2)) == 0, "receiver " + i);
        }
        check(height(level, home(6).east(2)) == 2 && height(level, home(11).north()) == 3, "unrelated water taken");
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "unexpected dropped items");
        ServerConfig.COOKING_ACTION_INTERVAL.set(13);
        ServerConfig.COOKING_ACTION_RANDOM.set(0);
        intervals.clear();
        durations.clear();
        var rice = cooks.get("rice");
        int slot = 0;
        for (var stack : List.of(stack(K + "rice", 5), stack("bowl", 5))) {
            while (!rice.getMaidInv().copyToList().get(slot).isEmpty()) slot++;
            ItemsUtil.setStackInSlot(rice.getMaidInv(), slot++, stack);
        }
    }

    private static void finish(ServerLevel level) {
        var cooks = inspect(level);
        check(intervals.size() == 5 && intervals.stream().allMatch(t -> t == 13), "fixed timing " + intervals);
        check(durations.size() == 5 && durations.stream().allMatch(t -> t == 30), "fixed fluid delay");
        check(prematureStrolls == 0 && idleStrolls > 0, "strolls active=" + prematureStrolls + " idle=" + idleStrolls);
        observed = null;
        check(teaCook.getBackpackManager().getTankData().getDataAccess().get(0) == 1000, "idle gourd stopped");
        expect(teaCook, "bucket", 2);
        teaCook = null;
        ServerConfig.TANK_INTERVAL.set(10);
        expect(cooks.get("rice"), K + "cooked_rice", 19);
        expect(cooks.get("rice"), LID, 1);
        expect(cooks.get("rice"), "bucket", 0);
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "unexpected items");
        tracing = false;
    }

    private static void startFlow(ServerLevel level) {
        // Four independent kitchens. Save after actual maid interactions, before the first scheduled tap tick.
        for (int i = 12; i <= 15; i++) {
            var chef = cook(level, i, "restart" + i, stack(K + "rice", 1), stack(LID, 1), stack("bowl", 1), stack("diamond", i));
            bind(level, chef, 0, home(i).west(), RICE);
            if (i < 14) {
                ItemsUtil.setStackInSlot(chef.getMaidInv(), 0, ItemStack.EMPTY);
            } else {
                var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
                ItemChefHat.select(hat, Cookbook.get(level).find(Identifier.parse(TEA)));
                ItemChefHat.bind(hat, level, home(i).west());
                ItemsUtil.setStackInSlot(chef.getMaidBauble(), 0, hat);
            }
            if (i % 2 == 0) {
                placeTap(level, home(i).west(), Direction.EAST, 1);
            } else {
                sink(level, i, 2, 0);
                ItemsUtil.setStackInSlot(chef.getMaidInv(), 4, stack("bucket", 1));
            }
        }
    }

    private static EntityMaid restarted(ServerLevel level, int i) {
        return level.getEntitiesOfClass(EntityMaid.class, AREA, maid -> maid.getName().getString().equals("restart" + i))
                .getFirst();
    }

    private static void supplyFlow(ServerLevel level) {
        for (int i = 12; i <= 15; i++) {
            var chef = restarted(level, i);
            var work = chef.getTaskManager().cooking();
            var outlet = i % 2 == 0 ? home(i).west() : home(i).east(2);
            check(!opened(level, outlet) && !work.busy() && work.canStroll()
                    && !work.ready(chef, level.getGameTime()), "replanning too soon " + i + " " + work.status(0));
            if (i < 14) {
                ItemsUtil.setStackInSlot(chef.getMaidInv(), 0, stack(K + "rice", 1));
            } else {
                var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
                ItemChefHat.select(hat, Cookbook.get(level).find(Identifier.parse(RICE)));
                ItemChefHat.bind(hat, level, home(i).west());
                ItemsUtil.setStackInSlot(chef.getMaidBauble(), 0, hat);
            }
        }
    }

    private static void saveFlow(ServerLevel level) {
        for (int i = 12; i <= 15; i++) {
            var chef = restarted(level, i);
            var outlet = i % 2 == 0 ? home(i).west() : home(i).east(2);
            check(opened(level, outlet) && chef.getTaskManager().cooking().status(0).equals("filling"), "not filling " + i + " " + chef.getTaskManager().cooking().status(0) + " " + chef.blockPosition());
            var save = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            chef.saveWithoutId(save);
            check(!save.buildResult().contains("CookingJobs"), "saved simulated water " + i);
            expect(chef, "bucket", i % 2);
            expect(chef, "water_bucket", 0);
            expect(chef, K + "rice", 1);
            if (i == 14) water(level, home(i).west(2).above(), 0);
            if (i == 15) chef.setTask(TaskManager.getIdleTask());
        }
    }

    private static void restartFlow(ServerLevel level, boolean done) {
        for (int i = 12; i <= 15; i++) {
            var chef = restarted(level, i);
            int meals = done || i < 14 ? 1 : 0;
            expect(chef, "bucket", i % 2);
            expect(chef, "water_bucket", 0);
            expect(chef, "diamond", i);
            expect(chef, LID, 1);
            expect(chef, K + "rice", 1 - meals);
            expect(chef, "bowl", 1 - meals);
            expect(chef, K + "cooked_rice", meals);
            check(pot(level, home(i).west()).getStatus() == 0, "unexpected soup " + i);
            if (i % 2 == 0) {
                check(height(level, home(i).west(2).above()) == meals, "direct source " + i);
            } else {
                check(height(level, home(i).east(3).above()) == 2, "bucket source " + i);
                check(height(level, home(i).east(2)) == 3 * (1 - meals), "sink " + i);
            }
            if (!done && i == 14) water(level, home(i).west(2).above(), 1);
            if (!done && i == 15) chef.setTask(new TaskCooking());
        }
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "unexpected items after restart");
        System.out.println("TLM_PROBE water saved mid-flow, direct, bucket, drained source, paused cook; restored=" + done);
    }

    private static BlockPos edgePot(int i) {
        return i == 2 ? home(i).east(3) : home(i).offset(4, 4, 4);
    }

    private static void edge(ServerLevel level) {
        MaidConfig.MAID_WORK_RANGE.set(7);
        for (int i = 0; i < 3; i++) {
            var chef = cook(level, i, "edge" + i, stack(K + "rice", 1), stack(LID, 1), stack("bowl", 1));
            var pos = edgePot(i);
            if (i != 1) ItemsUtil.setStackInSlot(chef.getMaidInv(), 3, new ItemStack(Items.WATER_BUCKET));
            if (i == 2) {
                // Only the spout is sealed. The uncovered front of the lower pot is reachable.
                for (var cell : BlockPos.betweenClosed(pos.offset(-1, 1, -1), pos.offset(1, 2, 1))) {
                    level.setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
                }
            } else {
                for (var cell : BlockPos.betweenClosed(pos.offset(-3, -1, -3), pos.offset(1, -1, 1))) {
                    level.setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
                }
                var feet = pos.west().north();
                chef.snapTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0);
                check(chef.isWithinHome(pos) && !chef.isWithinHome(pos.above()), "range setup " + i);
            }
            bind(level, chef, 0, pos, RICE);
            placeTap(level, pos, Direction.WEST, 2);
        }
    }

    private static void checkEdge(ServerLevel level) {
        var chefs = level.getEntitiesOfClass(EntityMaid.class, AREA, m -> m.getName().getString().startsWith("edge"));
        check(chefs.size() == 3, "lost edge worker");
        for (var chef : chefs) {
            System.out.println("TLM_PROBE " + chef.getName().getString() + " " + chef.getTaskManager().cooking().status(0)
                    + " " + chef.blockPosition() + " " + inventory(chef).stream().filter(s -> !s.isEmpty()).toList());
        }
        for (var chef : chefs) {
            int i = Integer.parseInt(chef.getName().getString().substring(4));
            int meals = i == 1 ? 0 : 1;
            var pos = edgePot(i);
            expect(chef, K + "cooked_rice", meals);
            expect(chef, "bucket", meals);
            expect(chef, "water_bucket", 0);
            expect(chef, LID, 1);
            expect(chef, K + "rice", 1 - meals);
            expect(chef, "bowl", 1 - meals);
            check(!opened(level, pos) && pot(level, pos).getStatus() == 0 && height(level, pos.east().above()) == 2,
                    "touched inaccessible tap " + i);
        }
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "unexpected items near unreachable spout");
    }

    // The lower pot is visible from the side even when a low shelf hides its center.
    private static void shelf(ServerLevel level) {
        MaidConfig.MAID_WORK_RANGE.set(7);
        for (var direction : Direction.Plane.HORIZONTAL) {
            int i = direction.get2DDataValue();
            var pos = home(i).relative(direction, 4);
            for (var cell : BlockPos.betweenClosed(pos.offset(-1, 1, -1), pos.offset(1, 2, 1))) {
                level.setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
            }
            // Leave a one-block aisle to the front. Standing a third block back still reaches the pot.
            for (int along = -3; along <= 2; along++) {
                for (int side = -2; side <= 2; side++) {
                    if (side == 0 && along <= 0) continue;
                    var wall = pos.relative(direction, along).relative(direction.getClockWise(), side);
                    for (int dy = 0; dy < 3; dy++) level.setBlockAndUpdate(wall.above(dy), Blocks.STONE.defaultBlockState());
                }
            }
            var chef = cook(level, i, "shelf" + i, stack(K + "rice", 1), stack(LID, 1), stack("bowl", 1), stack("water_bucket", 1));
            bind(level, chef, 0, pos, RICE);
            placeTap(level, pos, direction.getOpposite(), 2);
            byShelf.put(chef, direction);
        }
    }

    private static void checkShelf(ServerLevel level) {
        var workers = level.getEntitiesOfClass(EntityMaid.class, AREA);
        check(workers.size() == 4, "missing shelf chefs");
        for (var chef : workers) {
            System.out.println("TLM_PROBE " + chef.getName().getString() + " " + chef.getTaskManager().cooking().status(0)
                    + " " + chef.position() + " " + inventory(chef).stream().filter(s -> !s.isEmpty()).toList());
        }
        check(shifted == 4, "not all shelf chefs got to close the lid " + shifted);
        for (var chef : workers) {
            int i = Integer.parseInt(chef.getName().getString().substring(5));
            var direction = Direction.from2DDataValue(i);
            var pos = home(i).relative(direction, 4);
            expect(chef, K + "cooked_rice", 1);
            expect(chef, "bucket", 1);
            expect(chef, "water_bucket", 0);
            expect(chef, LID, 1);
            check(!opened(level, pos) && height(level, pos.above().relative(direction)) == 2,
                    "reached a sealed tap " + i);
        }
    }

    private static int loadedChunks;

    private static void occupied(ServerLevel level) {
        var center = home(6);
        var target = center.east(2);
        var manager = level.getPoiManager();
        check(height(level, target) == 2 && manager.existsAtPosition(PoiTypes.LEATHERWORKER, target), "water POI missing");
        // Emulate the ticket held by a leatherworker. The chef must not take or release it.
        var claim = manager.take(type -> type.is(PoiTypes.LEATHERWORKER), (type, pos) -> pos.equals(target), target, 1);
        check(claim.isPresent() && claim.get().equals(target), "cannot reserve " + target);
        level.setBlockAndUpdate(center.south(3), Blocks.LAVA_CAULDRON.defaultBlockState());
        level.setBlockAndUpdate(center.north(3), Blocks.POWDER_SNOW_CAULDRON.defaultBlockState());
        water(level, center.north(), 1);
        water(level, center.south(), 0);
        loadedChunks = level.getChunkSource().getLoadedChunksCount();
    }

    private static void checkCauldron(ServerLevel level, boolean done) {
        var center = home(6);
        var target = center.east(2);
        var info = level.getPoiManager().getDebugPoiInfo(target);
        check(info != null && info.poiType().is(PoiTypes.LEATHERWORKER) && info.freeTicketCount() == 0, "changed ticket " + info);
        var chef = level.getEntitiesOfClass(EntityMaid.class, AREA, m -> m.getName().getString().equals("guard6")).getFirst();
        expect(chef, "bucket", 2);
        expect(chef, "water_bucket", 0);
        expect(chef, C + "dianhong_tea", done ? 12 : 0);
        expect(chef, C + "dianhong_tea_bag", done ? 0 : 1);
        expect(chef, K + "empty_cup", done ? 0 : 12);
        check(height(level, target) == (done ? 0 : 2), "wrong cauldron water " + target);
        check(height(level, center.north()) == 1 && height(level, center.south()) == 0, "decoy consumed");
        check(level.getBlockState(center.south(3)).is(Blocks.LAVA_CAULDRON)
                && level.getBlockState(center.north(3)).is(Blocks.POWDER_SNOW_CAULDRON), "non-water consumed");
        check(level.getChunkSource().getLoadedChunksCount() <= loadedChunks, "loaded additional chunks");
        if (!done) water(level, target, 3);
        else check(level.getPoiManager().release(target), "ticket was lost");
        System.out.println("TLM_PROBE occupied cauldron freeTickets=" + info.freeTicketCount() + " served=" + done
                + " chunkDelta=" + (level.getChunkSource().getLoadedChunksCount() - loadedChunks));
    }

    private static void reload(ServerLevel level) {
        MaidConfig.MAID_WORK_RANGE.set(7);
        var cooks = inspect(level);
        expect(cooks.get("rice"), K + "cooked_rice", 19);
        var tea = cooks.get("tea");
        check(tea.getBackpackManager().getTankData().getDataAccess().get(0) == 1000, "lost surplus water on reload");
        check(tea.equippedMainHand().is(Items.IRON_SWORD), "changed hand after restart");
        expect(tea, "bucket", 2);
        expect(tea, "diamond", 2);
        System.out.println("TLM_PROBE restarted tea cook tank=1000 buckets=2 original hand restored");
        expect(cooks.get("tea"), C + "dianhong_tea", 12);
        check(height(level, home(0).east(2).above()) == 1 && !opened(level, home(0).east()), "restart state");
    }
}
