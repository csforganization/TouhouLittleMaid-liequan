package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskBoardGames;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskTorch;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskDanmakuAttack;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Isolate repeat searches with real moving brains. The large range cases use a temporary in-memory work radius. */
public final class MaidAiLoadProbe implements DedicatedServerModInitializer {
    private final List<EntityMaid> maids = new ArrayList<>();
    private final List<Mob> herd = new ArrayList<>();
    private final List<ItemEntity> drops = new ArrayList<>();
    private final ServerMetrics metrics = new ServerMetrics();
    private String mode;
    private long[] times;
    private long start;
    private int ticks, chunks, warm, sensed;
    private int collected;
    private boolean wet;
    private Latency latency;

    /** Optional test-only counters. Record in memory and print only after the timing window. */
    private static final class Latency {
        private final ThreadMXBean cpu = ManagementFactory.getThreadMXBean();
        private final GarbageCollectorMXBean[] collectors = ManagementFactory.getGarbageCollectorMXBeans()
                .toArray(GarbageCollectorMXBean[]::new);
        private final long[] busy = new long[2400];
        private final long[] counts = new long[2400];
        private final long[] pauses = new long[2400];
        private record Save(int index, int gameTick, long elapsedNanos, long cpuNanos) {}

        private final List<Save> saves = new ArrayList<>();
        private long count, gcMillis, cpuNanos, saveStart, saveCpu;

        private void startedSave() {
            saveStart = System.nanoTime();
            saveCpu = cpu.getCurrentThreadCpuTime();
        }

        private void endedSave(int index, int gameTick) {
            if (saveStart == 0) return;
            saves.add(new Save(index, gameTick, System.nanoTime() - saveStart, cpu.getCurrentThreadCpuTime() - saveCpu));
            saveStart = 0;
        }

        private Latency() {
            if (!cpu.isCurrentThreadCpuTimeSupported() || !cpu.isThreadCpuTimeEnabled() || collectors.length == 0) {
                throw new AssertionError("missing performance counters");
            }
            for (var collector : collectors) {
                if (collector.getCollectionCount() < 0 || collector.getCollectionTime() < 0) {
                    throw new AssertionError("missing collector counter");
                }
                System.out.println("TLM_METRIC collector " + collector.getName());
            }
        }

        private void start() {
            count = gcMillis = 0;
            for (var collector : collectors) {
                count += collector.getCollectionCount();
                gcMillis += collector.getCollectionTime();
            }
            cpuNanos = cpu.getCurrentThreadCpuTime();
        }

        private void stop(int index) {
            busy[index] = cpu.getCurrentThreadCpuTime() - cpuNanos;
            for (var collector : collectors) {
                count -= collector.getCollectionCount();
                gcMillis -= collector.getCollectionTime();
            }
            counts[index] = -count;
            pauses[index] = -gcMillis;
        }

        private void report(String phase, long[] elapsed) {
            for (var save : saves) {
                int i = save.index();
                System.out.printf(Locale.ROOT,
                        "TLM_METRIC save %s tick=%d gameTick=%d wallMs=%.4f cpuMs=%.4f saveWallMs=%.4f saveCpuMs=%.4f%n",
                        phase, i + 1, save.gameTick(), elapsed[i] / 1e6, busy[i] / 1e6,
                        save.elapsedNanos() / 1e6, save.cpuNanos() / 1e6);
            }
            saves.clear();
            int over = 0, overlaps = 0, longest = 0;
            long peakCpu = 0;
            for (int i = 0; i < elapsed.length; i++) {
                if (elapsed[i] > elapsed[longest]) longest = i;
                peakCpu = Math.max(peakCpu, busy[i]);
                if (elapsed[i] < 50_000_000) continue;
                over++;
                if (counts[i] > 0) overlaps++;
                System.out.printf(Locale.ROOT,
                        "TLM_METRIC slow %s tick=%d wallMs=%.4f cpuMs=%.4f gcCount=%d gcMs=%d%n",
                        phase, i + 1, elapsed[i] / 1e6, busy[i] / 1e6, counts[i], pauses[i]);
            }
            System.out.printf(Locale.ROOT,
                    "TLM_METRIC latency %s n=%d over50=%d overlaps=%d peakMs=%.4f peakCpuMs=%.4f cpuAtPeakMs=%.4f gcAtPeakMs=%d%n",
                    phase, elapsed.length, over, overlaps, elapsed[longest] / 1e6, peakCpu / 1e6, busy[longest] / 1e6, pauses[longest]);
        }
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, selection) -> {
            dispatcher.register(Commands.literal("tlm_ai_latency").requires(s -> s.getEntity() == null).executes(ctx -> {
                if (mode != null) throw new AssertionError("benchmark active");
                latency = new Latency();
                System.out.println("TLM_PROBE latency enabled");
                return 1;
            }));
            for (String phase : List.of("idle", "farm", "dry", "pickup", "guard", "gap", "widefarm", "widedry", "widepool", "widebank", "lights", "widelights", "widecrops",
                    "leisure", "wideleisure", "rest", "widerest", "board", "wideboard", "hall", "widehall")) {
                dispatcher.register(Commands.literal("tlm_ai_" + phase).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        begin(ctx.getSource().getLevel(), phase);
                        System.out.println("TLM_PROBE ready " + phase + " " + (warm + times.length));
                    } catch (Throwable problem) {
                        problem.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + problem);
                    }
                    return 1;
                }));
            }
        });
        ServerLifecycleEvents.BEFORE_SAVE.register((server, flush, force) -> {
            if (latency != null && mode != null && start != 0 && ticks >= warm) latency.startedSave();
        });
        ServerLifecycleEvents.AFTER_SAVE.register((server, flush, force) -> {
            if (latency != null && mode != null && start != 0 && ticks >= warm) {
                latency.endedSave(ticks - warm, server.getTickCount());
            }
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (mode == null) return;
            if (ticks == warm) metrics.start();
            if (latency != null && ticks >= warm) latency.start();
            start = System.nanoTime();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (mode == null || start == 0) return;
            if (mode.equals("widebank")) {
                var collector = maids.getFirst();
                wet |= collector.isInWater();
                if (collected == 0 && collector.getMaidInv().copyToList().getFirst().is(Items.WATER_BUCKET)) collected = ticks;
            }
            if (ticks >= warm) {
                times[ticks - warm] = System.nanoTime() - start;
                if (latency != null) latency.stop(ticks - warm);
            }
            if (ticks >= warm && ticks % 30 == 0 && !drops.isEmpty()) {
                for (var maid : maids) {
                    if (maid.getBrain().hasMemoryValue(InitBrains.VISIBLE_PICKUP_ENTITIES)) sensed++;
                }
            }
            if (++ticks == warm + times.length) finish(server.overworld());
        });
    }

    private void begin(ServerLevel level, String phase) {
        if (mode != null) throw new AssertionError("benchmark already active");
        MaidConfig.MAID_WORK_RANGE.set(phase.startsWith("wide") ? 64 : 12);
        MaidConfig.MAID_IDLE_RANGE.set(phase.startsWith("wide") ? 32 : 6);
        MaidConfig.MAID_SLEEP_RANGE.set(phase.startsWith("wide") ? 32 : 6);
        int count = switch (phase) {
            case "pickup", "gap" -> 6;
            case "widefarm", "widedry", "wideleisure", "widerest", "wideboard", "widehall" -> 12;
            case "widepool", "widelights", "widecrops" -> 4;
            case "widebank" -> 1;
            case "idle" -> 48;
            case "guard" -> 16;
            default -> 24;
        };
        chunks = level.getChunkSource().getLoadedChunksCount();
        warm = count <= 6 ? 150 : 600;
        times = new long[count <= 6 ? 600 : 2400];
        ticks = sensed = collected = 0;
        wet = false;
        start = 0;
        if (phase.equals("guard")) {
            for (int i = 0; i < 96; i++) {
                var type = i < 16 ? EntityTypes.CREEPER : EntityTypes.COW;
                var mob = type.create(level, EntitySpawnReason.COMMAND);
                mob.setNoAi(true);
                mob.setPersistenceRequired();
                mob.snapTo(5.5 + i % 16 * 3.5, 80, 29.5 + i / 16 * 2, 0, 0);
                if (!level.addFreshEntity(mob)) throw new AssertionError("guard fixture");
                herd.add(mob);
            }
        }
        for (int i = 0; i < count; i++) {
            int spacing = count == 6 ? 20 : count == 48 ? 4 : 7;
            int width = count == 6 ? 3 : 8;
            double x = 8.5 + i % width * spacing;
            double z = 8.5 + i / width * spacing;
            var maid = new EntityMaid(level);
            maid.snapTo(x, 80, z, 0, 0);
            maid.setOwnerReference(EntityReference.of(new UUID(171, 1 + i % 8)));
            maid.setTame(true, false);
            maid.setInvulnerable(true);
            maid.setSchedule(phase.endsWith("leisure") || phase.endsWith("hall") || phase.endsWith("rest") ? MaidSchedule.DAY : MaidSchedule.ALL);
            maid.getSchedulePos().changeHomeMode(maid, true);
            maid.setPickup(count == 6 || phase.equals("idle"));
            if (phase.equals("guard")) {
                maid.setItemSlot(EquipmentSlot.MAINHAND, InitItems.HAKUREI_GOHEI.getDefaultInstance());
                maid.setInSittingPose(true);
                maid.setTask(new TaskDanmakuAttack());
            } else if (phase.endsWith("dry") || phase.equals("widepool") || phase.equals("widebank")) {
                maid.setTask(new TaskCollectLiquid());
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, new ItemStack(Items.BUCKET));
            } else if (phase.endsWith("board")) {
                maid.setTask(new TaskBoardGames());
            } else if (phase.endsWith("lights")) {
                maid.setTask(new TaskTorch());
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, new ItemStack(Items.TORCH, 16));
            } else if (phase.endsWith("farm") || phase.equals("widecrops")) {
                maid.setTask(new TaskNormalFarm());
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, new ItemStack(Items.WHEAT_SEEDS, 16));
            } else if (count == 6) {
                // Same line of sight. One case has no foothold, the other needs a bridge.
                maid.setTask(new TaskCollectLiquid());
                var drop = new ItemEntity(level, x + 4, phase.equals("pickup") ? 83.5 : 80.1, z, new ItemStack(Items.DIAMOND));
                drop.setDeltaMovement(Vec3.ZERO);
                drop.setNoGravity(true);
                if (!level.addFreshEntity(drop)) throw new AssertionError("drop");
                drops.add(drop);
            }
            if (!level.addFreshEntity(maid)) throw new AssertionError("maid");
            maid.getRandom().setSeed(17100 + i);
            maids.add(maid);
        }
        mode = phase;
    }

    private void finish(ServerLevel level) {
        metrics.finish(mode, times.length);
        if (latency != null) latency.report(mode, times);
        int delta = level.getChunkSource().getLoadedChunksCount() - chunks;
        int range = mode.endsWith("leisure") || mode.endsWith("hall") ? MaidConfig.MAID_IDLE_RANGE.get()
                : mode.endsWith("rest") ? MaidConfig.MAID_SLEEP_RANGE.get() : MaidConfig.MAID_WORK_RANGE.get();
        boolean ok = delta == 0 && maids.getFirst().getHomeRadius() == range
                && maids.stream().allMatch(e -> e.isAlive() && e.isEffectiveAi() && !e.isRemoved())
                && (drops.isEmpty() || sensed > 0 && drops.stream().allMatch(Entity::isAlive));
        if (mode.endsWith("leisure") || mode.endsWith("hall") || mode.endsWith("rest") || mode.endsWith("board")) {
            var expected = mode.endsWith("leisure") || mode.endsWith("hall") ? Activity.IDLE : mode.endsWith("rest") ? Activity.REST : Activity.WORK;
            long active = maids.stream().filter(e -> e.getBrain().isActive(expected) && !e.isPassenger() && !e.isSleeping()
                    && (!mode.endsWith("board") || e.getTask() instanceof TaskBoardGames)).count();
            System.out.println("TLM_METRIC shift=" + mode + " active=" + active + " expected=" + expected);
            ok &= active == maids.size();
        }
        if (mode.endsWith("lights")) {
            ok &= maids.stream().allMatch(e -> e.getMaidInv().copyToList().stream()
                    .filter(s -> s.is(Items.TORCH)).mapToInt(ItemStack::getCount).sum() == 16);
        }
        if (mode.equals("widecrops")) {
            ok &= maids.stream().allMatch(e -> e.getMaidInv().copyToList().getFirst().is(Items.WHEAT_SEEDS)
                    && e.getMaidInv().copyToList().getFirst().getCount() == 16
                    && level.getBlockState(e.getHomePosition()).is(net.minecraft.world.level.block.Blocks.WHEAT));
        }
        if (mode.equals("widepool")) {
            ok &= maids.stream().allMatch(e -> e.getMaidInv().copyToList().getFirst().is(Items.BUCKET)
                    && level.getBlockState(e.blockPosition().below(2)).is(net.minecraft.world.level.block.Blocks.WATER));
        }
        if (mode.equals("widebank")) {
            var source = new net.minecraft.core.BlockPos(41, 79, 8);
            ok &= collected > 0 && !wet && level.getBlockState(source).isAir();
            System.out.println("TLM_PROBE distant water collected=" + collected + " wet=" + wet
                    + " position=" + maids.getFirst().position() + " source=" + level.getBlockState(source));
        }
        if (!herd.isEmpty()) {
            ok &= herd.stream().allMatch(e -> e.isAlive() && e.getHealth() == e.getMaxHealth())
                    && maids.stream().allMatch(e -> !e.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET)
                    && e.getBrain().getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES).orElse(List.of()).size() >= 96
                    && e.getMainHandItem().getDamageValue() == 0);
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "TLM_METRIC peak %s p999=%.4fms max=%.4fms%n",
                mode, times[999 * times.length / 1000] / 1e6, times[times.length - 1] / 1e6);
        System.out.printf(Locale.ROOT, "TLM_PROBE %s mode=%s maids=%d range=%d ticks=%d chunkDelta=%d sensed=%d p50=%.4fms p95=%.4fms p99=%.4fms%n",
                ok ? "PASS" : "FAIL", mode, maids.size(), maids.getFirst().getHomeRadius(), times.length, delta, sensed,
                times[times.length / 2] / 1e6, times[95 * times.length / 100] / 1e6, times[99 * times.length / 100] / 1e6);
        MaidConfig.MAID_WORK_RANGE.set(12);
        MaidConfig.MAID_IDLE_RANGE.set(6);
        MaidConfig.MAID_SLEEP_RANGE.set(6);
        mode = null;
        maids.forEach(Entity::discard);
        drops.forEach(Entity::discard);
        maids.clear();
        drops.clear();
        herd.forEach(Entity::discard);
        herd.clear();
    }
}
