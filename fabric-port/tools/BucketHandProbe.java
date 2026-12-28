package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.EmptyBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Exercises real equipment across world ticks, conflicting edits, menu open, carrier round trips and server restart. */
public final class BucketHandProbe implements DedicatedServerModInitializer {
    private static final BlockPos BASIN = new BlockPos(9, 80, 8);
    private static final AABB AREA = new AABB(0, 74, 0, 16, 89, 16);
    private static final List<String> CASES = List.of("empty_change", "empty_menu", "empty_standby", "empty_wall",
            "empty_filter", "empty_source", "empty_removed", "empty_overwrite", "empty_move", "empty_full",
            "filled_menu", "filled_change", "filled_standby", "filled_removed", "filled_overwrite", "filled_full",
            "stack", "offhand", "main", "jam", "empty_photo", "filled_photo", "empty_slab", "filled_slab",
            "empty_grave", "filled_grave", "restart_empty", "restart_full");
    private EntityMaid maid;
    private int index;
    private int elapsed;
    private int edited;
    private String failure;
    private boolean running;
    private boolean lava;
    private boolean seen;
    private FakePlayer walker;
    private boolean movingOwner;
    private boolean far;
    private double distanceAtDraw;
    private boolean startedDraw;
    private int stepsBeforeDraw;

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static ItemStack compass() {
        var stack = new ItemStack(Items.COMPASS);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Reserved compass"));
        return stack;
    }

    private static ItemStack box(int count) {
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.BUCKET, count),
                new ItemStack(Items.AMETHYST_SHARD, 17))));
        return box;
    }

    private static List<ItemStack> stored(EntityMaid m) {
        var inventory = new ArrayList<ItemStack>();
        InventoryAstrolabe.preview(m, inventory);
        return inventory;
    }

    private static int count(List<ItemStack> stacks, Item item) {
        return stacks.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static List<ItemStack> all(EntityMaid m) {
        var inv = stored(m);
        inv.addAll(m.getMaidInv().copyToList());
        inv.addAll(m.getTaskInv().copyToList());
        inv.add(m.equippedMainHand());
        inv.add(m.getOffhandItem());
        return inv;
    }

    private static void verify(EntityMaid m, int empty, int water, int compasses) {
        var inv = all(m);
        check(count(inv, Items.BUCKET) == empty && count(inv, Items.WATER_BUCKET) == water
                && count(inv, Items.LAVA_BUCKET) == 0 && count(inv, Items.COMPASS) == compasses
                && count(inv, Items.SHULKER_BOX) == 1 && count(inv, Items.AMETHYST_SHARD) == 17
                && count(inv, Items.DIAMOND) == 3 && m.getTaskInv().getAmountAsInt(0) == 3, "conservation " + inv);
        if (compasses == 1) check(inv.stream().anyMatch(s -> ItemStack.matches(s, compass())), "lost name");
        check(!m.getItemManager().holdingBucket(), "busy after interruption");
        check(m.getTaskInv().copyToList().stream().skip(1).allMatch(ItemStack::isEmpty), "hidden item " + inv);
    }

    private static EntityMaid spawn(ServerLevel level, BlockPos p, int uid, boolean viewer, boolean lava) {
        var m = new EntityMaid(level);
        if (viewer) m.setUUID(new UUID(0, uid));
        else m.setCustomName(Component.literal("Bucket" + uid));
        m.snapTo(p.getX() - .5, 80, p.getZ() + .5, -90, 0);
        m.setYBodyRot(-90);
        m.setYHeadRot(-90);
        var owner = viewer ? level.getServer().getPlayerList().getPlayerByName("TlmTest").getUUID() : new UUID(174, 219);
        m.setOwnerReference(EntityReference.of(owner));
        m.setTame(true, false);
        m.setInvulnerable(true);
        m.setPickup(false);
        m.setSchedule(MaidSchedule.ALL);
        m.getSchedulePos().changeHomeMode(m, true);
        m.setTask(new TaskCollectLiquid());
        m.setHomeTo(m.blockPosition(), 3);
        m.setNoAi(viewer);
        ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        ItemsUtil.setStackInSlot(m.getMaidInv(), 0, box(1));
        ItemsUtil.setStackInSlot(m.getTaskInv(), 0, new ItemStack(Items.DIAMOND, 3));
        m.setItemInHand(InteractionHand.MAIN_HAND, compass());
        if (!viewer) m.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        level.setBlockAndUpdate(p, lava ? Blocks.LAVA_CAULDRON.defaultBlockState()
                : Blocks.WATER_CAULDRON.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LEVEL_CAULDRON, 3));
        check(level.addFreshEntity(m), "spawn " + uid);
        return m;
    }

    private static void roundTrip(ServerLevel level, EntityMaid source, boolean water) {
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        source.saveWithoutId(out);
        var copy = new EntityMaid(level);
        copy.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), out.buildResult()));
        verify(copy, water ? 0 : 1, water ? 1 : 0, 1);
        check(ItemStack.matches(copy.equippedMainHand(), compass()) && count(stored(copy), water
                ? Items.WATER_BUCKET : Items.BUCKET) == 1, "incomplete return after load");
        check(source.getItemManager().holdingBucket(), "saving interrupted action");
    }

    private void start(ServerLevel level) {
        String test = CASES.get(index);
        elapsed = edited = 0;
        seen = false;
        var pos = test.equals("restart_full") ? new BlockPos(3, 80, 3) : BASIN;
        level.setBlockAndUpdate(BASIN.above(), Blocks.AIR.defaultBlockState());
        maid = spawn(level, pos, index, false, false);
        if (test.equals("stack") || test.equals("main") || test.equals("offhand")) {
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box(0));
            maid.setItemInHand(test.equals("offhand") ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND,
                    new ItemStack(Items.BUCKET, test.equals("stack") ? 4 : 1));
        }
        if (test.equals("jam")) {
            for (int i = 1; i < maid.getTaskInv().size(); i++) {
                ItemsUtil.setStackInSlot(maid.getTaskInv(), i, new ItemStack(Items.GOLD_INGOT, i));
            }
        }
    }

    private static void crowd(EntityMaid m) {
        var box = new ItemStack(Items.SHULKER_BOX);
        var items = new ArrayList<ItemStack>();
        items.add(new ItemStack(Items.AMETHYST_SHARD, 17));
        while (items.size() < 27) items.add(new ItemStack(Items.STONE, 64));
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
        ItemsUtil.setStackInSlot(m.getMaidInv(), 0, box);
        for (int n = 1; n < m.getAvailableBackpackInv().size(); n++) {
            ItemsUtil.setStackInSlot(m.getMaidInv(), n, new ItemStack(Items.STONE, 64));
        }
    }

    private void interrupt(ServerLevel level, String action) {
        switch (action) {
            case "change" -> maid.setTask(TaskManager.getIdleTask());
            case "standby" -> maid.setStandby(true);
            case "wall" -> level.setBlockAndUpdate(BASIN.above(), Blocks.STONE.defaultBlockState());
            case "source" -> level.setBlockAndUpdate(BASIN, Blocks.LAVA_CAULDRON.defaultBlockState());
            case "filter" -> maid.getBackpackManager().automation().rule(MaidAutomation.Mode.COLLECT).filter.add("minecraft:lava_bucket");
            case "removed" -> maid.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            case "overwrite" -> maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GOLD_INGOT, 9));
            case "move" -> maid.snapTo(2, 80, 2, 45, 0);
            case "full" -> crowd(maid);
            case "menu" -> {
                var owner = FakePlayer.get(level, new GameProfile(new UUID(174, 219), "BucketOwner"));
                owner.snapTo(7, 80, 7, 0, 0);
                var menu = new EmptyBackpackContainer(1, owner.getInventory(), maid.getId());
                check(maid.guiOpening && maid.equippedMainHand().is(CASES.get(index).startsWith("filled") ? Items.WATER_BUCKET : Items.BUCKET)
                        && ItemStack.matches(menu.getSlot(40).getItem(), maid.equippedMainHand()), "menu did not show bucket");
                menu.removed(owner);
                check(!maid.guiOpening, "menu remained open");
            }
            default -> throw new AssertionError(action);
        }
    }

    private void carrier(ServerLevel level, boolean filled, boolean slab) {
        var stack = new ItemStack(slab ? InitItems.SMART_SLAB_HAS_MAID : InitItems.PHOTO);
        MaidItemStorageHelper.saveMaid(stack, maid, tag -> {});
        maid.discard();
        var restored = new EntityMaid(level);
        MaidItemStorageHelper.loadMaid(stack, restored, stack.get(InitDataComponent.MAID_INFO).copyTag());
        verify(restored, filled ? 0 : 1, filled ? 1 : 0, 1);
        check(restored.getUUID().equals(maid.getUUID()) && ItemStack.matches(restored.equippedMainHand(), compass())
                && count(stored(restored), filled ? Items.WATER_BUCKET : Items.BUCKET) == 1, "carrier load " + stack.getItem());
    }

    private void grave(ServerLevel level, boolean filled) {
        maid.setInvulnerable(false);
        maid.hurtServer(level, level.damageSources().genericKill(), 1000);
        var graves = level.getEntitiesOfClass(EntityTombstone.class, AREA);
        check(maid.isDeadOrDying() && graves.size() == 1, "tomb count " + graves.size());
        var grave = graves.getFirst();
        var drops = grave.getItems().copyToList();
        var complete = new ArrayList<>(drops);
        for (var drop : drops) {
            if (drop.is(Items.SHULKER_BOX)) {
                for (var stack : drop.get(DataComponents.CONTAINER).nonEmptyItems()) complete.add(stack.create());
            }
        }
        check(count(complete, Items.BUCKET) == (filled ? 0 : 1) && count(complete, Items.WATER_BUCKET) == (filled ? 1 : 0)
                && count(complete, Items.COMPASS) == 1 && count(complete, Items.SHIELD) == 1 && count(complete, Items.DIAMOND) == 3
                && count(complete, Items.SHULKER_BOX) == 1 && count(complete, Items.AMETHYST_SHARD) == 17
                && count(complete, InitItems.INVENTORY_ASTROLABE) == 1 && count(complete, InitItems.FILM) == 1, "tomb " + complete);
        var film = drops.stream().filter(s -> s.is(InitItems.FILM)).findFirst().orElseThrow();
        var restored = new EntityMaid(level);
        MaidItemStorageHelper.loadMaid(film, restored, film.get(InitDataComponent.MAID_INFO).copyTag());
        check(all(restored).stream().allMatch(ItemStack::isEmpty) && !restored.getItemManager().holdingBucket(), "extra film contents");
        grave.discard();
    }

    private void observe(ServerLevel level) {
        if (movingOwner) {
            ownerMovement(level);
            return;
        }
        if (!running) return;
        String test = CASES.get(index);
        check(++elapsed < 180 && maid.isAlive(), "timeout " + test + " " + maid.equippedMainHand());
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "unexpected drop");
        var held = maid.equippedMainHand();
        boolean busy = maid.getItemManager().holdingBucket();
        if (test.equals("jam")) {
            check(!busy && level.getBlockState(BASIN).is(Blocks.WATER_CAULDRON)
                    && count(all(maid), Items.GOLD_INGOT) == 36 && count(stored(maid), Items.BUCKET) == 1, "jam");
            if (elapsed < 70) return;
        } else if (test.startsWith("restart_")) {
            boolean filled = test.endsWith("_full");
            if (!busy || !held.is(filled ? Items.WATER_BUCKET : Items.BUCKET)) return;
            roundTrip(level, maid, filled);
            maid.setNoAi(true);
            // Both entities will be saved paused, one before drawing and the other with a full bucket.
            if (filled) {
                running = false;
                System.out.println("TLM_PROBE frozen two real bucket phases for restart");
                return;
            }
            index++;
            start(level);
            return;
        } else if (test.endsWith("_photo") || test.endsWith("_slab") || test.endsWith("_grave")) {
            boolean filled = test.startsWith("filled");
            if (!busy || !held.is(filled ? Items.WATER_BUCKET : Items.BUCKET)) return;
            if (test.endsWith("_grave")) grave(level, filled);
            else carrier(level, filled, test.endsWith("_slab"));
        } else if (!test.contains("_")) {
            if (busy) {
                if (held.is(Items.WATER_BUCKET)) seen = true;
                return;
            }
            if (!seen) return;
            verify(maid, test.equals("stack") ? 3 : 0, 1, test.equals("offhand") ? 1 : 0);
            if (test.equals("stack")) check(held.is(Items.BUCKET) && held.getCount() == 3, "lost remaining stack");
            if (test.equals("offhand")) check(ItemStack.matches(held, compass()) && maid.getOffhandItem().isEmpty(), "offhand");
            check(count(stored(maid), Items.WATER_BUCKET) == 1, "filled bucket in wrong place");
        } else {
            boolean filled = test.startsWith("filled");
            String action = test.split("_")[1];
            if (edited == 0) {
                if (!busy || !held.is(filled ? Items.WATER_BUCKET : Items.BUCKET)) return;
                check(held == maid.getMainHandItem() && held.getCount() == 1
                        && count(stored(maid), Items.BUCKET) + count(stored(maid), Items.WATER_BUCKET) == 0,
                        "not really holding " + test);
                roundTrip(level, maid, filled);
                interrupt(level, action);
                edited = elapsed;
                return;
            }
            if (busy) return;
            if (action.equals("full")) {
                if (!seen) {
                    seen = true;
                    check(held.is(filled ? Items.WATER_BUCKET : Items.BUCKET) && count(all(maid), Items.COMPASS) == 1,
                            "lost when out of space");
                    maid.setTask(TaskManager.getIdleTask());
                    ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, ItemStack.EMPTY);
                    return;
                }
                if (elapsed - edited < 76) return;
                check(ItemStack.matches(held, compass()), "did not re-equip after freeing space");
            }
            boolean taken = action.equals("removed") || action.equals("overwrite");
            verify(maid, filled || taken ? 0 : 1, filled && !taken ? 1 : 0, 1);
            if (action.equals("overwrite")) {
                check(held.is(Items.GOLD_INGOT) && held.getCount() == 9, "overwrote new equipment");
            } else if (!action.equals("full")) {
                check(ItemStack.matches(held, compass()) && maid.getOffhandItem().is(Items.SHIELD), "did not restore");
            }
            check(level.getBlockState(BASIN).is(filled ? Blocks.CAULDRON
                    : action.equals("source") ? Blocks.LAVA_CAULDRON : Blocks.WATER_CAULDRON), "wrong world state " + test);
        }
        System.out.println("TLM_PROBE bucket " + test + " verified " + elapsed);
        if (!maid.isRemoved()) maid.discard();
        index++;
        start(level);
    }

    private void restart(ServerLevel level) {
        var list = level.getEntitiesOfClass(EntityMaid.class, AREA);
        check(list.size() == 2, "workers after restart " + list);
        for (var m : list) {
            boolean water = m.getName().getString().equals("Bucket" + CASES.indexOf("restart_full"));
            verify(m, water ? 0 : 1, water ? 1 : 0, 1);
            check(ItemStack.matches(m.equippedMainHand(), compass()) && m.getOffhandItem().is(Items.SHIELD), "wrong hands");
            check(count(stored(m), water ? Items.WATER_BUCKET : Items.BUCKET) == 1, "not in shulker after restart");
            if (!water) {
                m.setNoAi(false);
                maid = m;
            }
        }
        check(maid != null && level.getBlockState(BASIN).is(Blocks.WATER_CAULDRON)
                && level.getBlockState(new BlockPos(3, 80, 3)).is(Blocks.CAULDRON), "restart changed world");
    }

    private void race(ServerLevel level) {
        verify(maid, 0, 1, 1);
        check(level.getBlockState(BASIN).is(Blocks.CAULDRON), "did not resume");
        for (var m : level.getEntitiesOfClass(EntityMaid.class, AREA)) m.discard();
        maid = spawn(level, BASIN, 330, false, false);
        var other = spawn(level, BASIN, 331, false, false);
        other.snapTo(10.5, 80, 8.5, 90, 0);
        maid.getBackpackManager().automation().rule(MaidAutomation.Mode.COLLECT).filter.add("minecraft:water_bucket");
        other.getBackpackManager().automation().rule(MaidAutomation.Mode.COLLECT).filter.add("minecraft:water_bucket");
    }

    private void winner(ServerLevel level) {
        var list = level.getEntitiesOfClass(EntityMaid.class, AREA);
        check(list.size() == 2 && level.getBlockState(BASIN).is(Blocks.CAULDRON), "contest");
        int total = 0;
        for (var m : list) {
            int water = count(stored(m), Items.WATER_BUCKET);
            verify(m, 1 - water, water, 1);
            total += water;
        }
        check(total == 1 && level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "duplicated shared water");
    }

    private void follow(ServerLevel level, boolean tooFar) {
        for (var m : level.getEntitiesOfClass(EntityMaid.class, AREA)) m.discard();
        level.setBlockAndUpdate(BASIN, Blocks.AIR.defaultBlockState());
        maid = spawn(level, BASIN.east(2), 400, false, false);
        maid.snapTo(8.5, 80, 8.5, -90, 0);
        // EntityReference compares by UUID. Use a different owner to replace the original offline reference.
        walker = FakePlayer.get(level, new GameProfile(new UUID(174, 220), "BucketWalker"));
        walker.snapTo(8.5, 80, 6.5, 0, 0);
        maid.setOwner(walker);
        check(maid.getOwner() == walker, "fake owner must be resolvable");
        maid.getSchedulePos().changeHomeMode(maid, false);
        check(!maid.hasHome() && maid.getHomeRadius() == 8, "follow settings " + maid.getHomeRadius());
        far = tooFar;
        movingOwner = true;
        startedDraw = seen = false;
        stepsBeforeDraw = 0;
        distanceAtDraw = -1;
    }

    private void ownerMovement(ServerLevel level) {
        if (!startedDraw && maid.equippedMainHand().is(Items.BUCKET)) {
            startedDraw = true;
            walker.snapTo(far ? 1.5 : 8.5, 80, 1.5, 0, 0);
            check(maid.closerThan(walker, 8) != far, "owner movement");
            return;
        }
        if (!startedDraw || seen) return;
        var hand = maid.equippedMainHand();
        if (hand.is(Items.WATER_BUCKET)) {
            distanceAtDraw = maid.distanceTo(walker);
            seen = true;
        } else if (hand.is(Items.BUCKET) && maid.getBrain().hasMemoryValue(
                net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET)) stepsBeforeDraw++;
    }

    private void followed(ServerLevel level) {
        movingOwner = false;
        System.out.println("TLM_PROBE follow owner far=" + far + " held=" + startedDraw + " result=" + seen
                + " before=" + stepsBeforeDraw + " distance=" + distanceAtDraw + " position=" + maid.position() + " fail=" + failure
                + " currentOwner=" + (maid.getOwner() == walker) + " activity=" + maid.getScheduleDetail());
        check(failure == null && startedDraw && seen != far && (far || stepsBeforeDraw == 0) && maid.closerThan(walker, 5)
                && level.getBlockState(BASIN.east(2)).is(far ? Blocks.WATER_CAULDRON : Blocks.CAULDRON), "owner follow");
        verify(maid, far ? 1 : 0, far ? 0 : 1, 1);
    }

    private void view(ServerLevel level, String command) {
        if (command.equals("status")) {
            var held = maid.equippedMainHand();
            var stock = stored(maid);
            check(maid.getMainHandItem() == held && count(stock, Items.AMETHYST_SHARD) == 17, "viewer");
            int empty = count(stock, Items.BUCKET);
            int full = count(stock, lava ? Items.LAVA_BUCKET : Items.WATER_BUCKET);
            check(empty + full + (held.is(Items.COMPASS) ? 0 : 1) == 1, "viewer shulker balance");
            System.out.println("TLM_PROBE actual " + BuiltInRegistries.ITEM.getKey(held.getItem()).getPath()
                    + " empty=" + empty + " full=" + full + " tick=" + maid.tickCount);
        } else if (command.equals("begin")) {
            maid.setNoAi(false);
        } else {
            if (maid != null) maid.discard();
            lava = command.endsWith("lava");
            int id = (command.startsWith("native") ? 17963 : 17961) + (lava ? 1 : 0);
            maid = spawn(level, BASIN, id, true, lava);
        }
    }

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            try {
                observe(server.overworld());
            } catch (Throwable error) {
                error.printStackTrace();
                movingOwner = false;
                failure = CASES.get(index) + " " + error;
                running = false;
            }
        });
        for (String command : List.of("start", "verify", "restart", "race", "winner", "native_water", "ysm_water",
                "native_lava", "ysm_lava", "begin", "status", "near", "far", "followed")) {
            CommandRegistrationCallback.EVENT.register((d, ctx, mode) -> d.register(Commands.literal("tlm_bucket_" + command)
                    .requires(s -> s.getEntity() == null).executes(c -> {
                        try {
                            var level = c.getSource().getLevel();
                            switch (command) {
                                case "start" -> {
                                    start(level);
                                    running = true;
                                }
                                case "verify" -> check(failure == null && !running && index == CASES.size() - 1,
                                        "incomplete " + failure + " " + index);
                                case "restart" -> restart(level);
                                case "race" -> race(level);
                                case "winner" -> winner(level);
                                case "near", "far" -> follow(level, command.equals("far"));
                                case "followed" -> followed(level);
                                default -> view(level, command);
                            }
                            System.out.println("TLM_PROBE PASS bucket " + command);
                            return 1;
                        } catch (Throwable error) {
                            error.printStackTrace();
                            System.out.println("TLM_PROBE FAIL bucket " + command + " " + error);
                            return 0;
                        }
                    })));
        }
    }
}
