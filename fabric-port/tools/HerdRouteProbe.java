package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFeedAnimalTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidMilkTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidShearTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation.MaidPathNavigation;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.sun.management.ThreadMXBean;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** A drop separates the worker from a whole herd. Only one, more distant animal is on her platform. */
public final class HerdRouteProbe implements DedicatedServerModInitializer {
    private static final ThreadMXBean METRICS = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final BlockPos BASE = new BlockPos(32, 85, 32);
    private static final int TRIALS = 12;

    private static final class Counter extends MaidPathNavigation {
        int searches;

        Counter(EntityMaid maid, ServerLevel world) {
            super(maid, world);
        }

        @Override
        protected Path createPath(Set<BlockPos> targets, int gap, boolean offset, int accuracy, float range) {
            searches++;
            return super.createPath(targets, gap, offset, accuracy, range);
        }
    }

    private static LivingEntity mob(ServerLevel level, int kind, BlockPos pos) {
        var animal = (kind == 1 ? EntityTypes.SHEEP : EntityTypes.COW).create(level, EntitySpawnReason.COMMAND);
        animal.snapTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0);
        animal.setOnGround(true);
        return animal;
    }

    private static boolean sample(ServerLevel level, int kind, boolean connected, boolean crowded) {
        var maid = new EntityMaid(level);
        maid.snapTo(32.5, 85, 32.5, 0, 0);
        maid.setHomeModeEnable(true);
        maid.setHomeTo(BASE, 16);
        maid.setOnGround(true);
        var nav = new Counter(maid, level);
        maid.setNavigation(nav);
        var tool = List.of(Items.BUCKET, Items.SHEARS, Items.WHEAT).get(kind);
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, new ItemStack(tool));
        var animals = new ArrayList<LivingEntity>();
        if (crowded) {
            for (int x = 6; x < 12; x++) {
                for (int z = -3; z < 3; z++) animals.add(mob(level, kind, BASE.offset(x, 0, z)));
            }
        }
        animals.sort(Comparator.comparingDouble(maid::distanceToSqr));
        var reachable = mob(level, kind, BASE.west(13));
        if (connected) animals.add(reachable);
        if (!nav.createPath(reachable, 0).canReach()) throw new AssertionError("bad bridge");
        if (crowded && maid.canPathReach(animals.getFirst())) throw new AssertionError("gap can be crossed");
        var brain = maid.getBrain();
        var nearby = new NearestVisibleLivingEntities(level, maid, animals);
        brain.setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES, nearby);
        for (var target : animals) if (!nearby.contains(target)) throw new AssertionError("hidden " + target.position());
        int max = 0;
        long cpu = 0, bytes = 0, tid = Thread.currentThread().threadId();
        for (int i = -4; i < TRIALS; i++) {
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            brain.eraseMemory(MemoryModuleType.LOOK_TARGET);
            nav.searches = 0;
            var task = switch (kind) {
                case 0 -> new MaidMilkTask(.6f);
                case 1 -> new MaidShearTask(.6f);
                case 2 -> new MaidFeedAnimalTask(.6f, 64);
                default -> throw new AssertionError(kind);
            };
            long start = METRICS.getCurrentThreadCpuTime();
            long before = METRICS.getThreadAllocatedBytes(tid);
            task.tryStart(level, maid, level.getGameTime());
            if (i >= 0) {
                bytes += METRICS.getThreadAllocatedBytes(tid) - before;
                cpu += METRICS.getCurrentThreadCpuTime() - start;
            }
            var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
            if (connected ? walk == null || !(walk.getTarget() instanceof EntityTracker tracker)
                    || tracker.getEntity() != reachable : walk != null) throw new AssertionError("wrong animal " + kind);
            if (!ItemStack.matches(maid.getMaidInv().copyToList().getFirst(), new ItemStack(tool)))
                throw new AssertionError("used inventory too soon");
            max = Math.max(max, nav.searches);
        }
        System.out.printf(Locale.ROOT, "TLM_METRIC herd mode=%d blocked=%d reachable=%b paths=%d n=%d cpuUs=%.2f bytes=%.1f%n",
                kind, crowded ? 36 : 0, connected, max, TRIALS, cpu / (1e3 * TRIALS), bytes / (double) TRIALS);
        return max <= (crowded ? 2 : 1);
    }

    private static void run(ServerLevel level) {
        int chunks = level.getChunkSource().getLoadedChunksCount();
        for (var pos : BlockPos.betweenClosed(BASE.offset(-14, -1, -2), BASE.offset(2, -1, 2)))
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        for (var pos : BlockPos.betweenClosed(BASE.offset(6, -1, -3), BASE.offset(11, -1, 2)))
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        boolean bounded = true;
        for (int i = 0; i < 3; i++) {
            bounded &= sample(level, i, true, false);
            bounded &= sample(level, i, false, true);
            bounded &= sample(level, i, true, true);
        }
        if (chunks != level.getChunkSource().getLoadedChunksCount()) throw new AssertionError("chunk delta");
        if (!bounded) throw new AssertionError("per-animal searches");
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_herd").requires(src -> src.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS herd");
                    } catch (Throwable problem) {
                        problem.printStackTrace();
                        System.out.println("TLM_PROBE FAIL herd " + problem);
                    }
                    return 1;
                })));
    }
}
