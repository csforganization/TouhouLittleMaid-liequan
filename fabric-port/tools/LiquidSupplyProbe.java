package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Real brain, tank transfer, cauldron interactions, empty hands, delayed tavern valves and restart. */
public final class LiquidSupplyProbe implements DedicatedServerModInitializer {
    private static final Identifier TAP = Identifier.parse("kaleidoscope_tavern:tap");
    private static final AABB AREA = new AABB(0, 72, 0, 96, 96, 96);
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private final EntityMaid[] workers = new EntityMaid[17];
    private final int[] starts = new int[16];
    private final long[] last = new long[16];
    private final List<Long> durations = new ArrayList<>();
    private boolean monitor;
    private long closed, reopened;
    private int wet;

    @Override
    public void onInitializeServer() {
        for (String phase : List.of("vanilla", "ready", "supply", "verify", "restore", "run", "flow", "persist",
                "disabled", "denied", "row", "choice", "reopen", "switch", "switched", "terrain")) {
            CommandRegistrationCallback.EVENT.register((d, ctx, mode) -> d.register(Commands.literal("tlm_supply_" + phase)
                    .requires(s -> s.getEntity() == null).executes(c -> {
                        try {
                            var level = c.getSource().getLevel();
                            switch (phase) {
                                case "vanilla" -> setup(level, false);
                                case "ready" -> verify(level, false);
                                case "supply" -> setup(level, true);
                                case "verify" -> verify(level, true);
                                case "restore" -> restore(level);
                                case "run" -> restart(level);
                                case "flow" -> inspectFlow(level);
                                case "persist" -> persist(level);
                                case "terrain" -> terrain(level);
                                case "switch" -> switching(level);
                                case "switched" -> switched(level);
                                case "row" -> row(level);
                                case "choice" -> choice(level);
                                case "reopen" -> reopen(level);
                                case "disabled" -> disabled(level);
                                case "denied" -> denied(level);
                            }
                            System.out.println("TLM_PROBE PASS supply " + phase);
                        } catch (Throwable ex) {
                            ex.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + ex);
                        }
                        return 1;
                    })));
        }
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!monitor) return;
            var level = server.overworld();
            for (var worker : workers) {
                if (worker != null && (worker.isInWater() || worker.isInLava())) wet++;
            }
            for (int n = 4; n < 16; n++) {
                var outlet = basin(n).above();
                long now = level.getGameTime();
                if (opened(level, n)) {
                    if (last[n] != 0) continue;
                    last[n] = now;
                    starts[n]++;
                    if (n == 4 && starts[n] == 1) {
                        workers[n].setPickup(true);
                        var target = home(n).east(6);
                        var bait = new ItemEntity(level, target.getX() + 0.5, 80, target.getZ() + 0.5,
                                new ItemStack(Items.DIAMOND));
                        bait.setDeltaMovement(0, 0, 0);
                        bait.setNoPickUpDelay();
                        check(level.addFreshEntity(bait), "drop during filling");
                    }
                    if (n == 13 && starts[n] == 1) water(level, back(n), 0);
                    if (n == 14) {
                        if (starts[n] == 1) {
                            closed = now;
                            MaidInteraction.use(workers[n], outlet, ItemStack.EMPTY, false);
                            check(!opened(level, n), "manual closing");
                            last[n] = 0;
                        } else if (starts[n] == 2) reopened = now;
                    }
                    if (n == 15) filter(workers[n], "lava_bucket");
                } else if (last[n] != 0) {
                    if (n == 4 && starts[n] == 1) {
                        check(basin(n).closerToCenterThan(workers[n].position(), 3.5)
                                && count(workers[n], Items.DIAMOND) == 0, "left the tap before it filled");
                        System.out.println("TLM_PROBE stayed beside tap despite visible pick-up");
                    }
                    if (n != 13 && n != 11) durations.add(now - last[n]);
                    last[n] = 0;
                }
            }
        });
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static BlockPos home(int n) {
        return new BlockPos(7 + n % 4 * 24, 80, 10 + n / 4 * 24);
    }

    private static BlockPos basin(int n) {
        return home(n).east(n >= 11 && n != 12 ? 2 : 6);
    }

    private static BlockPos back(int n) {
        return basin(n).above().relative(SIDES[n % 4].getOpposite());
    }

    private static void water(ServerLevel level, BlockPos pos, int height) {
        var state = height == -1 ? Blocks.LAVA_CAULDRON.defaultBlockState() : height == 0 ? Blocks.CAULDRON.defaultBlockState()
                : Blocks.WATER_CAULDRON.defaultBlockState().setValue(BlockStateProperties.LEVEL_CAULDRON, height);
        level.setBlockAndUpdate(pos, state);
    }

    private static int height(ServerLevel level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        if (s.is(Blocks.LAVA_CAULDRON)) return -1;
        if (s.is(Blocks.CAULDRON)) return 0;
        return s.getValueOrElse(BlockStateProperties.LEVEL_CAULDRON, -2);
    }

    private static boolean opened(ServerLevel level, int n) {
        return level.getBlockState(basin(n).above()).getValueOrElse(BlockStateProperties.OPEN, false);
    }

    private static void place(ServerLevel level, int n, int source, int destination) {
        water(level, basin(n), destination);
        water(level, back(n), source);
        var tap = BuiltInRegistries.BLOCK.getOptional(TAP).orElseThrow().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, SIDES[n % 4]);
        level.setBlockAndUpdate(basin(n).above(), tap);
        check(level.getBlockEntity(basin(n).above()) != null && tap.canSurvive(level, basin(n).above()), "tap " + n);
    }

    private static void filter(EntityMaid maid, String item) {
        var set = maid.getBackpackManager().automation().rule(MaidAutomation.Mode.COLLECT).filter;
        set.clear();
        if (!item.isEmpty()) set.add("minecraft:" + item);
    }

    private static ItemStack carrier(int n, int count) {
        var stack = new ItemStack(Items.BUCKET, count);
        if (n == 5 || n == 10) {
            var box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(stack)));
            return box;
        }
        if (n == 16) {
            var pouch = new ItemStack(Items.BUNDLE);
            var contents = new BundleContents.Mutable(BundleContents.EMPTY);
            check(contents.tryInsert(stack) == 1, "bundle");
            pouch.set(DataComponents.BUNDLE_CONTENTS, contents.toImmutable());
            return pouch;
        }
        return stack;
    }

    private EntityMaid spawn(ServerLevel level, int n, int count) {
        var p = n == 16 ? home(9).south(2) : home(n);
        var maid = new EntityMaid(level);
        maid.snapTo(p.getX() + .5, 80, p.getZ() + .5, 0, 0);
        maid.setCustomName(Component.literal("Supply" + n));
        maid.setOwnerReference(EntityReference.of(new UUID(175, n + 1)));
        if (n == 4) {
            var owner = FakePlayer.get(level, new GameProfile(new UUID(176, 74), "TapOwner"));
            owner.snapTo(p.getX() + 1.5, 80, p.getZ() + 1.5, 0, 0);
            maid.setOwner(owner);
        }
        maid.setInvulnerable(true);
        maid.setTame(true, false);
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, n != 4);
        maid.setPickup(false);
        maid.setTask(new TaskCollectLiquid());
        filter(maid, n == 1 || n == 6 || n == 7 ? "lava_bucket" : n == 5 ? "" : "water_bucket");
        if (n == 10) {
            maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.IBUKI_GOURD));
            maid.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK).enabled = true;
        }
        if (n == 5 || n == 10 || n == 16) {
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        }
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, carrier(n, count));
        if (n == 3 || n == 5 || n == 8 || n == 10 || n == 16) {
            for (int k = 1; k < maid.getAvailableBackpackInv().size(); k++)
                ItemsUtil.setStackInSlot(maid.getMaidInv(), k, new ItemStack(Items.STONE, 64));
            for (var hand : InteractionHand.values()) maid.setItemInHand(hand, new ItemStack(Items.STONE, 64));
        }
        check(level.addFreshEntity(maid), "spawn " + n);
        maid.getRandom().setSeed(17500 + n);
        workers[n] = maid;
        return maid;
    }

    private static int count(EntityMaid maid, Item type) {
        var stacks = new ArrayList<>(maid.getMaidInv().copyToList());
        InventoryAstrolabe.preview(maid, stacks);
        stacks.add(maid.getMainHandItem());
        stacks.add(maid.getOffhandItem());
        return stacks.stream().filter(s -> s.is(type)).mapToInt(ItemStack::getCount).sum();
    }

    private static void buckets(EntityMaid maid, int empty, int water, int lava) {
        int e = count(maid, Items.BUCKET), w = count(maid, Items.WATER_BUCKET), l = count(maid, Items.LAVA_BUCKET);
        check(e == empty && w == water && l == lava, maid.getName().getString() + " buckets " + e + "/" + w + "/" + l
                + " expected " + empty + "/" + water + "/" + lava + " " + maid.blockPosition());
    }

    private void setup(ServerLevel level, boolean taps) {
        check(BuiltInRegistries.BLOCK.getOptional(TAP).isPresent() == taps, "wrong tavern fixture");
        MaidConfig.MAID_WORK_RANGE.set(12);
        for (int n = 0; n < 4; n++) {
            water(level, basin(n), n == 1 ? -1 : n == 2 ? 2 : 3);
            water(level, home(n).east(), n == 1 ? 3 : 1);
            level.setBlockAndUpdate(home(n).north(2), Blocks.POWDER_SNOW_CAULDRON.defaultBlockState()
                    .setValue(BlockStateProperties.LEVEL_CAULDRON, 3));
            spawn(level, n, n == 3 ? 2 : 1);
        }
        if (!taps) return;
        for (int n = 4; n < 16; n++) {
            place(level, n, n == 6 ? -1 : n == 4 ? 1 : n == 10 ? 2 : 3, n == 5 ? 2 : 0);
            spawn(level, n, n == 4 ? 3 : n == 5 || n == 6 || n == 8 ? 2 : 1);
        }
        spawn(level, 16, 1);
        // A working tap has priority over a closer natural source. A sealed one must not strand the maid.
        level.setBlockAndUpdate(home(4).south(2).below(), Blocks.WATER.defaultBlockState());
        level.setBlockAndUpdate(home(12).north(2).below(), Blocks.WATER.defaultBlockState());
        for (var side : SIDES) {
            for (int y = 0; y < 3; y++) {
                var pos = basin(12).relative(side).above(y);
                if (!pos.equals(back(12))) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            }
        }
        level.setBlockAndUpdate(basin(12).above(2), Blocks.STONE.defaultBlockState());
        MaidInteraction.use(workers[11], basin(11).above(), ItemStack.EMPTY, false);
        check(opened(level, 11), "already open");
        monitor = true;
    }

    private void verify(ServerLevel level, boolean taps) {
        monitor = false;
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "drop");
        for (int n = 0; n < 4; n++) {
            buckets(workers[n], n < 2 ? 0 : n == 3 ? 2 : 1, n == 0 ? 1 : 0, n == 1 ? 1 : 0);
            check(height(level, basin(n)) == (n < 2 ? 0 : n == 2 ? 2 : 3), "standalone " + n);
            check(height(level, home(n).east()) == (n == 1 ? 3 : 1), "filter " + n);
            check(level.getBlockState(home(n).north(2)).is(Blocks.POWDER_SNOW_CAULDRON), "snow " + n);
        }
        if (!taps) return;
        int stored = workers[10].getBackpackManager().getTankData().getDataAccess().get(0);
        System.out.println("TLM_PROBE taps starts=" + Arrays.toString(starts) + " durations=" + durations
                + " closed=" + closed + " reopened=" + reopened + " tank=" + stored + " wet=" + wet);
        for (int n = 4; n < 16; n++) {
            System.out.println("TLM_PROBE tap " + n + " source=" + height(level, back(n)) + " lower=" + height(level, basin(n))
                    + " empty=" + count(workers[n], Items.BUCKET) + " water=" + count(workers[n], Items.WATER_BUCKET)
                    + " lava=" + count(workers[n], Items.LAVA_BUCKET) + " feet=" + workers[n].blockPosition());
        }
        for (int n = 4; n < 16; n++) {
            check(height(level, back(n)) == (n == 6 ? -1 : n == 4 ? 1 : n == 10 ? 2 : n == 13 ? 0 : 3), "source changed " + n);
            check(height(level, basin(n)) == (n == 15 ? 3 : 0), "receiver " + n);
            check(!opened(level, n), "stuck open " + n);
        }
        check(wet == 0 && workers[4].getOwner() != null && !workers[4].hasHome(), "follow/shore");
        check(level.getFluidState(home(4).south(2).below()).isSource(), "tap vs natural");
        check(level.getFluidState(home(12).north(2).below()).isEmpty(), "no fallback");
        buckets(workers[4], 0, 3, 0);
        check(count(workers[4], Items.DIAMOND) == 1, "pickup did not resume");
        buckets(workers[5], 0, 2, 0);
        buckets(workers[6], 0, 0, 2);
        buckets(workers[7], 1, 0, 0);
        buckets(workers[8], 2, 0, 0);
        for (int n : List.of(9, 11, 12, 14, 16)) buckets(workers[n], 0, 1, 0);
        buckets(workers[13], 1, 0, 0);
        buckets(workers[15], 1, 0, 0);
        check(starts[7] == 0 && starts[8] == 0 && starts[9] == 2 && starts[11] == 1 && starts[12] == 0, "unsafe opening");
        check(closed > 0 && reopened - closed >= 90 && starts[14] == 2, "immediate reopening");
        check(durations.size() >= 11 && durations.stream().allMatch(n -> n == 30), "valve duration");
        int full = count(workers[10], Items.WATER_BUCKET);
        check(stored >= 3000 && stored % 1000 == 0 && starts[10] * 1000 == stored + full * 1000, "tank mismatch");
        buckets(workers[10], 1 - full, full, 0);
        water(level, back(13), 1);
        filter(workers[15], "water_bucket");
    }

    private void restore(ServerLevel level) {
        for (int n : List.of(13, 15)) {
            buckets(workers[n], 0, 1, 0);
            check(height(level, basin(n)) == 0, "recovery " + n);
        }
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "drop on recovery");
        for (var m : workers) m.discard();
    }

    private void restart(ServerLevel level) {
        var m = spawn(level, 15, 1);
        check(m.isEffectiveAi() && height(level, basin(15)) == 0, "restart setup");
    }

    private void inspectFlow(ServerLevel level) {
        check(height(level, back(15)) == 3 && height(level, basin(15)) == 0 && opened(level, 15), "not filling");
        buckets(workers[15], 1, 0, 0);
    }

    private static void persist(ServerLevel level) {
        var ms = level.getEntitiesOfClass(EntityMaid.class, AREA);
        check(ms.size() == 1 && ms.getFirst().getName().getString().equals("Supply15"), "restart workers");
        buckets(ms.getFirst(), 0, 1, 0);
        check(height(level, back(15)) == 3 && height(level, basin(15)) == 0 && !opened(level, 15), "flow lost");
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "restart drops");
    }

    private static List<BlockPos> sites(int n) {
        return List.of(home(n).east(4), home(n).west(5), home(n).south(8));
    }

    private static void enclose(ServerLevel level, BlockPos pos, boolean solid) {
        for (var point : BlockPos.betweenClosed(pos.offset(-1, 0, -1), pos.offset(1, 2, 1))) {
            if (point.equals(pos) || point.equals(pos.above()) || point.equals(pos.above().east())) continue;
            level.setBlock(point, (solid ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
        }
    }

    /** Use the real navigator as a reference, including paths that cross the top of a wall. */
    private void terrain(ServerLevel level) {
        MaidConfig.MAID_WORK_RANGE.set(16);
        var worker = spawn(level, 0, 1);
        var start = home(0);
        var goal = start.east(8);
        var sites = Set.of(goal);
        int reachable = 0, rejected = 0, raised = 0, count = 0;
        var air = Blocks.AIR.defaultBlockState();
        var stone = Blocks.STONE.defaultBlockState();
        int chunks = level.getChunkSource().getLoadedChunksCount();
        for (int h = 1; h <= 4; h++) {
            for (int variant = 0; variant < 16; variant++) {
                for (var pos : BlockPos.betweenClosed(start.offset(-1, 0, -3), goal.offset(3, 4, 3))) {
                    if (!level.isEmptyBlock(pos)) level.setBlock(pos, air, 2);
                }
                boolean roof = variant > 0 && variant < 10;
                for (var cell : BlockPos.betweenClosed(goal.offset(-2, 0, -2), goal.offset(2, h - 1, 2))) {
                    if (Math.abs(cell.getX() - goal.getX()) == 2 || Math.abs(cell.getZ() - goal.getZ()) == 2)
                        level.setBlock(cell, stone, 2);
                }
                if (roof) {
                    for (var cell : BlockPos.betweenClosed(goal.offset(-2, Math.max(2, h), -2), goal.offset(2, Math.max(2, h), 2))) {
                        level.setBlock(cell, stone, 2);
                    }
                }
                if (variant >= 2 && variant <= 13) {
                    var side = SIDES[(variant - 2) % 4];
                    var door = goal.relative(side, 2).relative(side.getClockWise(), (variant - 2) / 4 - 1);
                    level.setBlock(door, air, 2);
                    level.setBlock(door.above(), air, 2);
                }
                if (variant == 14) {
                    for (int step = 1; step < h; step++) {
                        level.setBlock(goal.west(2 + step).above(h - step - 1), stone, 2);
                    }
                }
                int height = variant == 15 ? h : 0;
                if (height > 0) {
                    for (int step = 0; step <= 5; step++) level.setBlock(start.east(step).above(h - 1), stone, 2);
                }
                worker.snapTo(start.getX() + .5, start.getY() + height, start.getZ() + .5, 0, 0);
                worker.setOnGround(true);
                var navigation = worker.getNavigation();
                navigation.stop();
                boolean allowed = MaidPathFindingBFS.mayApproach(level, worker, sites);
                var path = navigation.createPath(sites, 0);
                boolean canReach = path != null && path.canReach() && path.getTarget().equals(goal);
                check(allowed || !canReach, "working route rejected: height=" + h + " variant=" + variant);
                if (canReach) {
                    reachable++;
                    if (h >= 2 && variant >= 14) raised++;
                }
                if (!allowed) rejected++;
                count++;
            }
        }
        int added = level.getChunkSource().getLoadedChunksCount() - chunks;
        System.out.println("TLM_PROBE terrain count=" + count + " reachable=" + reachable + " elevated=" + raised
                + " rejected=" + rejected + " chunkDelta=" + added);
        check(count == 64 && reachable >= 40 && raised >= 2 && rejected >= 4 && added == 0, "weak terrain coverage");
    }

    private void switching(ServerLevel level) {
        MaidConfig.MAID_WORK_RANGE.set(12);
        for (int i = 0; i < 4; i++) {
            place(level, i, 2, 0);
            var maid = spawn(level, i, 1);
            filter(maid, "");
            maid.setTask(new TaskNormalFarm());
            if (i < 2) {
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, ItemStack.EMPTY);
                maid.setItemInHand(i == 0 ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND, new ItemStack(Items.BUCKET));
            }
            buckets(maid, 1, 0, 0);
            if (i == 0 || i == 2) {
                maid.addTag("switch_" + i);
            } else if (i == 1) {
                maid.setTask(new TaskCollectLiquid());
            } else {
                var old = ((AttachmentTarget) maid).getAttachedOrCreate(InitDataAttachment.TASK);
                var brain = maid.getBrain();
                ((AttachmentTarget) maid).setAttached(InitDataAttachment.TASK, old.withRestrictRadius(11));
                check(maid.getBrain() == brain, "rebuilt brain after radius-only change");
                ((AttachmentTarget) maid).setAttached(InitDataAttachment.TASK, old.withTaskId(TaskCollectLiquid.UID.toString()));
            }
        }
    }

    private void switched(ServerLevel level) {
        for (int i : List.of(1, 0, 2, 3)) {
            var maid = workers[i];
            check(maid.getTask() instanceof TaskCollectLiquid, "unchanged task " + i);
            buckets(maid, 0, 1, 0);
            check(height(level, basin(i)) == 0 && height(level, back(i)) == 2, "switch took source " + i);
        }
        var maid = workers[3];
        var current = ((AttachmentTarget) maid).getAttachedOrCreate(InitDataAttachment.TASK);
        var brain = maid.getBrain();
        ((AttachmentTarget) maid).setAttached(InitDataAttachment.TASK, current.withSchedule(MaidSchedule.NIGHT));
        check(maid.getBrain() != brain && maid.getSchedule() == MaidSchedule.NIGHT, "stale shift");
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "switch drops");
    }

    private void row(ServerLevel level) {
        MaidConfig.MAID_WORK_RANGE.set(12);
        for (int n = 0; n <= 1; n++) {
            var sites = sites(n);
            for (var pos : sites) {
                water(level, pos, 0);
                water(level, pos.above().east(), 3);
                var tap = BuiltInRegistries.BLOCK.getOptional(TAP).orElseThrow().defaultBlockState()
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST);
                level.setBlockAndUpdate(pos.above(), tap);
                if (n == 1 || !pos.equals(sites.getLast())) enclose(level, pos, true);
            }
            // Use the unfiltered carrier on both rows.
            var worker = spawn(level, n, 1);
            filter(worker, "");
        }
        // Two sealed rooms with real standing space. One has a tap and the other a full cauldron.
        // Only a single block wide doorway will be opened, on the side away from the worker.
        for (int n = 2; n <= 3; n++) {
            var pos = basin(n);
            for (var wall : BlockPos.betweenClosed(pos.offset(-2, 0, -2), pos.offset(2, 3, 2))) {
                if (Math.abs(wall.getX() - pos.getX()) == 2 || Math.abs(wall.getZ() - pos.getZ()) == 2
                        || wall.getY() == pos.getY() + 3) level.setBlock(wall, Blocks.STONE.defaultBlockState(), 2);
            }
            if (n == 2) place(level, n, 2, 0);
            else water(level, pos, 3);
            spawn(level, n, 1);
        }
    }

    private void choice(ServerLevel level) {
        for (int n = 0; n <= 1; n++) {
            for (var pos : sites(n)) {
                check(height(level, pos.above().east()) == 3 && height(level, pos) == 0, "changed supply or unreachable basin " + pos);
            }
        }
        buckets(workers[0], 0, 1, 0);
        buckets(workers[1], 1, 0, 0);
        enclose(level, sites(1).getFirst(), false);
        check(height(level, basin(2)) == 0 && height(level, basin(3)) == 3, "through a sealed room");
        for (int n = 2; n <= 3; n++) {
            buckets(workers[n], 1, 0, 0);
            var door = basin(n).east(2);
            level.setBlockAndUpdate(door, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(door.above(), Blocks.AIR.defaultBlockState());
        }
    }

    private void reopen(ServerLevel level) {
        buckets(workers[0], 0, 1, 0);
        buckets(workers[1], 0, 1, 0);
        for (int n = 2; n <= 3; n++) {
            buckets(workers[n], 0, 1, 0);
            check(height(level, basin(n)) == 0, "bucket missing from room " + n);
        }
        check(height(level, back(2)) == 2, "tap source in room");
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "row drops");
        for (var pos : sites(1)) check(height(level, pos.above().east()) == 3 && height(level, pos) == 0, "reopened " + pos);
    }

    private void disabled(ServerLevel level) {
        place(level, 6, -1, 0);
        spawn(level, 6, 1);
        place(level, 5, 3, 0);
        spawn(level, 5, 1);
        monitor = true;
    }

    private void denied(ServerLevel level) {
        monitor = false;
        System.out.println("TLM_PROBE disabled lava opens=" + starts[6] + " open=" + opened(level, 6) + " water=" + starts[5]);
        check(starts[6] == 0 && !opened(level, 6) && starts[5] == 1, "disabled lava tap was operated");
        buckets(workers[6], 1, 0, 0);
        buckets(workers[5], 0, 1, 0);
        check(height(level, back(6)) == -1 && height(level, basin(6)) == 0 && height(level, back(5)) == 3,
                "ignored tavern configuration");
    }
}
