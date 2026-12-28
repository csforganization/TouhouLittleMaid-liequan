package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.task.IRangedAttackTask;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidLiquidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.data.AttackListData;
import com.github.tartaricacid.touhoulittlemaid.entity.misc.MonsterType;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskDanmakuAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** Exercise moving targets and changes to previously empty or inaccessible areas in a live world. */
public final class MaidSearchProbe implements DedicatedServerModInitializer {
    private static final BlockPos SOURCE = new BlockPos(-17, 79, 32);
    private static final BlockPos WHEAT = new BlockPos(-17, 80, 4);
    private static final BlockPos FIELD = WHEAT.offset(0, 0, 3);
    private EntityMaid fallen, bridge, switched, farmer, collector;
    private ItemEntity floating, far, disabled;
    private int elapsed, bridgeWait, fallWait, chunks;
    private Throwable failure;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, selection) -> {
            for (boolean start : List.of(true, false)) {
                dispatcher.register(Commands.literal(start ? "tlm_search_start" : "tlm_search_check")
                        .requires(s -> s.getEntity() == null).executes(ctx -> {
                            try {
                                var level = ctx.getSource().getLevel();
                                if (start) setup(level);
                                else finish(level);
                                System.out.println("TLM_PROBE PASS " + (start ? "setup" : "search"));
                            } catch (Throwable err) {
                                err.printStackTrace();
                                System.out.println("TLM_PROBE FAIL " + err);
                            }
                            return 1;
                        }));
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (floating == null || failure != null || elapsed >= 560) return;
            try {
                step(server.overworld());
            } catch (Throwable err) {
                err.printStackTrace();
                failure = err;
            }
        });
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static EntityMaid maid(ServerLevel level, int x, int z) {
        var m = new EntityMaid(level);
        m.snapTo(x + 0.5, 80, z + 0.5, 0, 0);
        m.setTame(true, false);
        m.setOwnerReference(EntityReference.of(new UUID(171, 17)));
        m.setSchedule(MaidSchedule.ALL);
        m.getSchedulePos().changeHomeMode(m, true);
        m.setPickup(true);
        m.setTask(new TaskCollectLiquid());
        m.getRandom().setSeed(17100 + x + z);
        return m;
    }

    private static void checkLiquidRays(ServerLevel level) {
        var maid = maid(level, 12, 12);
        var source = new BlockPos(12, 83, 12);
        var random = new Random(172);
        int clipped = 0, open = 0, side = 0;
        try {
            var reach = MaidLiquidTask.class.getDeclaredMethod("canReach", ServerLevel.class, EntityMaid.class, BlockPos.class);
            reach.setAccessible(true);
            level.setBlock(source, Blocks.WATER.defaultBlockState(), 2);
            for (var roof : List.of(Blocks.STONE, Blocks.AIR, Blocks.OAK_SLAB, Blocks.OAK_STAIRS, Blocks.GLASS,
                    Blocks.POWDER_SNOW, Blocks.SCAFFOLDING, Blocks.OAK_TRAPDOOR, Blocks.FARMLAND)) {
                level.setBlock(source.above(), roof.defaultBlockState(), 2);
                for (int i = 0; i < 1024; i++) {
                    double dx = random.nextDouble() * 6 - 3;
                    double dz = random.nextDouble() * 6 - 3;
                    // Include the exact transition between a top hit and side access.
                    double y = i % 3 == 0 ? 0.9 + Math.max(Math.abs(dx), Math.abs(dz)) * 0.2
                            + (i % 7 - 3) * 0.00001 - maid.getEyeHeight() : random.nextDouble() * 5 - 2.5;
                    maid.snapTo(source.getX() + 0.5 + dx, source.getY() + y, source.getZ() + 0.5 + dz, 0, 0);
                    var hit = level.clip(new ClipContext(maid.getEyePosition(), Vec3.atCenterOf(source).add(0, 0.4, 0),
                            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, maid));
                    boolean expected = source.closerToCenterThan(maid.position(), 3.5)
                            && (hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(source));
                    check((boolean) reach.invoke(null, level, maid, source) == expected, "liquid reach " + roof + " " + maid.position());
                    if (expected) {
                        open++;
                        if (roof == Blocks.STONE) side++;
                    } else clipped++;
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        } finally {
            level.setBlock(source, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(source.above(), Blocks.AIR.defaultBlockState(), 2);
        }
        check(open > 500 && clipped > 500 && side > 10, "ray coverage");
        System.out.println("TLM_PROBE liquid rays=" + (open + clipped) + " reachable=" + open + " blocked=" + clipped + " side=" + side);
    }

    private static void stationarySight(ServerLevel level, EntityMaid maid, Mob target, BlockPos wall) {
        level.setBlock(wall, Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(wall.above(), Blocks.STONE.defaultBlockState(), 2);
        var mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long id = Thread.currentThread().threadId();
        for (int round = 0; round < 4; round++) {
            long start = mx.getCurrentThreadCpuTime(), bytes = mx.getThreadAllocatedBytes(id);
            int visible = 0;
            for (int i = 0; i < 65536; i++) if (maid.hasLineOfSight(target)) visible++;
            long spent = mx.getCurrentThreadCpuTime() - start;
            long allocated = mx.getThreadAllocatedBytes(id) - bytes;
            check(visible == 0, "stone wall");
            System.out.println("TLM_METRIC sight_wall round=" + round + " n=65536 cpuNs=" + spent + " allocated=" + allocated);
        }
        // The snow state stays the same, but leather boots change the collision context.
        level.setBlock(wall, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(wall.above(), Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(wall.above(3), Blocks.POWDER_SNOW.defaultBlockState(), 2);
        maid.snapTo(2.5, 85, 8.5, 0, 0);
        target.snapTo(13.5, 80, 8.5, 0, 0);
        for (boolean boots : List.of(false, true, true, true, false, true, false)) {
            maid.setItemSlot(EquipmentSlot.FEET, boots ? new ItemStack(Items.LEATHER_BOOTS) : ItemStack.EMPTY);
            boolean reference = maid.hasLineOfSight(target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target.getEyeY());
            check(reference != boots && maid.hasLineOfSight(target) == reference, "snow collision context " + boots + "/" + reference);
        }
        System.out.println("TLM_PROBE sight_snow=7 equipment=true");
        level.setBlock(wall.above(3), Blocks.AIR.defaultBlockState(), 2);
        maid.snapTo(2.5, 80, 8.5, 0, 0);
    }

    private static void slotsAndCombat(ServerLevel level) {
        var m = maid(level, 2, 8);
        int small = m.getAvailableBackpackInv().size();
        var pack = BackpackManager.findBackpack(new ItemStack(InitItems.MAID_BACKPACK_BIG)).orElseThrow();
        m.setMaidBackpackType(pack);
        int large = m.getAvailableBackpackInv().size();
        check(large > small, "expansion");
        var first = m.getAvailableInv(true);
        var last = m.getAvailableInv(false);
        check(first.size() == large + 2 && last.size() == large + 2, "hands");
        ItemsUtil.setStackInSlot(m.getMaidInv(), large - 1, new ItemStack(Items.DIAMOND));
        m.setItemSlot(EquipmentSlot.MAINHAND, InitItems.HAKUREI_GOHEI.getDefaultInstance());
        check(first.getResource(large + 1).toStack().is(Items.DIAMOND)
                && last.getResource(large - 1).toStack().is(Items.DIAMOND), "live contents");
        m.setMaidBackpackType(BackpackManager.getEmptyBackpack());
        check(m.getAvailableBackpackInv().size() == small && m.getAvailableInv(true).size() == small + 2
                && m.getAvailableInv(false).size() == small + 2 && !has(m, Items.DIAMOND), "shrink");
        m.setMaidBackpackType(pack);
        check(has(m, Items.DIAMOND), "restored slots");
        m.setTask(new TaskDanmakuAttack());
        var target = EntityTypes.CREEPER.create(level, EntitySpawnReason.COMMAND);
        target.snapTo(13.5, 80, 8.5, 0, 0);
        m.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(target));
        var door = new BlockPos(7, 80, 8);
        stationarySight(level, m, target, door);
        for (boolean open : List.of(false, false, true, false, true)) {
            var state = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST).setValue(DoorBlock.OPEN, open);
            level.setBlock(door, state, 2);
            level.setBlock(door.above(), state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
            m.getSensing().tick();
            check(m.hasLineOfSight(target) == open && IRangedAttackTask.findFirstCombatTarget(m).isPresent() == open, "door " + open);
        }
        var random = new Random(171);
        int hidden = 0;
        for (int i = 0; i < 512; i++) {
            var block = switch (i % 4) {
                case 0 -> Blocks.STONE;
                case 1 -> Blocks.OAK_FENCE;
                case 2 -> Blocks.STONE_SLAB;
                default -> Blocks.AIR;
            };
            level.setBlock(door, block.defaultBlockState(), 2);
            level.setBlock(door.above(), block.defaultBlockState(), 2);
            if (i % 5 == 0) m.snapTo(2.5, 80 + random.nextDouble(), 7 + random.nextDouble() * 3, 0, 0);
            if (i % 3 == 0) target.snapTo(13.5, 80 + random.nextDouble(), 7 + random.nextDouble() * 3, 0, 0);
            boolean expected = m.hasLineOfSight(target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target.getEyeY());
            if (!expected) hidden++;
            for (int pass = 0; pass < 4; pass++) {
                check(m.hasLineOfSight(target) == expected, "sight " + i + " pass " + pass);
            }
        }
        check(hidden > 20 && hidden < 490 && m.hasLineOfSight(target), "empty visibility coverage");
        m.getSensing().tick();
        check(m.canSee(target), "cleared wall");
        var old = MaidConfig.MAID_ATTACK_IGNORE.get();
        MaidConfig.MAID_ATTACK_IGNORE.set(List.of("minecraft:creeper"));
        check(!m.canSee(target), "ignore changed");
        MaidConfig.MAID_ATTACK_IGNORE.set(old);
        target.setCustomName(Component.literal("MaidNoAttack-test"));
        check(!m.canSee(target), "named");
        target.setCustomName(null);
        ((AttachmentTarget) m).setAttached(InitDataAttachment.ATTACK_LIST, new AttackListData(Map.of(Identifier.parse("creeper"), MonsterType.FRIENDLY)));
        check(!m.canSee(target), "protected list");
        ((AttachmentTarget) m).setAttached(InitDataAttachment.ATTACK_LIST, AttackListData.empty());
        check(m.canSee(target), "hostile again");
        var tasks = ServerConfig.DISABLED_TASKS.get();
        ServerConfig.DISABLED_TASKS.set(List.of(TaskDanmakuAttack.UID.toString()));
        check(!(m.getTask() instanceof TaskDanmakuAttack), "disabled cached task");
        ServerConfig.DISABLED_TASKS.set(tasks);
        check(m.getTask() instanceof TaskDanmakuAttack, "restored task");
        System.out.println("TLM_PROBE sight=2048 blockedPairs=" + hidden + " doors=5 liveRules=true slots=" + small + "/" + large);
    }

    private static boolean has(EntityMaid m, Item item) {
        return ItemsUtil.isStackIn(m.getAvailableInv(false), stack -> stack.is(item));
    }

    private static ItemEntity drop(ServerLevel level, double x, double y, double z) {
        var item = new ItemEntity(level, x, y, z, new ItemStack(Items.DIAMOND));
        item.setNoGravity(true);
        item.setDeltaMovement(Vec3.ZERO);
        check(level.addFreshEntity(item), "drop");
        return item;
    }

    private void setup(ServerLevel level) {
        chunks = level.getChunkSource().getLoadedChunksCount();
        checkLiquidRays(level);
        slotsAndCombat(level);
        for (int z = -12; z < 20; z++) {
            for (int x = 35; x <= 36; x++) {
                for (int y = 78; y <= 79; y++) level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
            }
        }
        fallen = maid(level, 8, 4);
        bridge = maid(level, 32, 4);
        switched = maid(level, 32, 32);
        farmer = maid(level, -10, 4);
        collector = maid(level, -12, 32);
        farmer.setTask(new TaskNormalFarm());
        farmer.setPickup(false);
        ItemsUtil.setStackInSlot(farmer.getMaidInv(), 0, new ItemStack(Items.WHEAT_SEEDS, 2));
        ItemsUtil.setStackInSlot(collector.getMaidInv(), 0, new ItemStack(Items.BUCKET, 2));
        collector.getBackpackManager().automation().rule(MaidAutomation.Mode.COLLECT).filter.add("minecraft:lava_bucket");
        switched.setPickup(false);
        for (var worker : List.of(fallen, bridge, switched, farmer, collector)) check(level.addFreshEntity(worker), "spawn");
        far = drop(level, 39.5, 80.1, 4.5);
        disabled = drop(level, 37.5, 80.1, 32.5);
        floating = drop(level, 14.5, 83.5, 4.5);
    }

    private void step(ServerLevel level) {
        elapsed++;
        if (elapsed == 60) {
            level.setBlockAndUpdate(SOURCE, Blocks.WATER.defaultBlockState());
            level.setBlockAndUpdate(WHEAT.below(), Blocks.FARMLAND.defaultBlockState());
            level.setBlockAndUpdate(WHEAT, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7));
            level.setBlockAndUpdate(FIELD.below(), Blocks.FARMLAND.defaultBlockState());
        }
        if (elapsed == 100) {
            check(level.getBlockState(SOURCE).is(Blocks.WATER) && !has(collector, Items.WATER_BUCKET), "filter");
            check(bridge.getBrain().hasMemoryValue(InitBrains.VISIBLE_PICKUP_ENTITIES)
                    && fallen.getBrain().hasMemoryValue(InitBrains.VISIBLE_PICKUP_ENTITIES), "sensing");
            check(disabled.isAlive() && !switched.getBrain().hasMemoryValue(InitBrains.VISIBLE_PICKUP_ENTITIES), "pickup off");
            check(floating.isAlive() && far.isAlive() && bridge.getX() < 35, "premature pickup");
            switched.setPickup(true);
            for (int x = 35; x <= 36; x++) level.setBlockAndUpdate(new BlockPos(x, 79, 4), Blocks.STONE.defaultBlockState());
            floating.snapTo(14.5, 80.1, 4.5, 0, 0);
            var filter = collector.getBackpackManager().automation().rule(MaidAutomation.Mode.COLLECT).filter;
            filter.clear();
            filter.add("minecraft:water_bucket");
        }
        if (elapsed > 100) {
            if (bridgeWait == 0 && bridge.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) bridgeWait = elapsed - 100;
            if (fallWait == 0 && fallen.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) fallWait = elapsed - 100;
        }
        if (elapsed == 260) {
            check(has(collector, Items.WATER_BUCKET) && level.getBlockState(SOURCE).isAir(), "first source");
            level.setBlockAndUpdate(SOURCE, Blocks.WATER.defaultBlockState());
        }
    }

    private void finish(ServerLevel level) throws Throwable {
        if (failure != null) throw failure;
        check(elapsed == 560, "ticks");
        int water = (int) collector.getMaidInv().copyToList().stream().filter(s -> s.is(Items.WATER_BUCKET)).count();
        System.out.printf("TLM_PROBE bridge=%d fall=%d water=%d crop=%s planted=%s chunks=%d%n", bridgeWait,
                fallWait, water, level.getBlockState(WHEAT), level.getBlockState(FIELD),
                level.getChunkSource().getLoadedChunksCount() - chunks);
        check(bridgeWait > 0 && bridgeWait <= 10 && fallWait > 0 && fallWait <= 2, "delayed path");
        check(!floating.isAlive() && !far.isAlive() && !disabled.isAlive(), "drops still present");
        check(has(fallen, Items.DIAMOND) && has(bridge, Items.DIAMOND) && has(switched, Items.DIAMOND), "missing drops");
        check(water == 2 && level.getBlockState(SOURCE).isAir(), "replaced water");
        check(has(farmer, Items.WHEAT) && level.getBlockState(FIELD).is(Blocks.WHEAT), "harvest or planting");
        check(level.getChunkSource().getLoadedChunksCount() == chunks, "new chunks");
    }
}
