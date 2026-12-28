package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.sun.management.ThreadMXBean;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Fixed workload for both builds. Every 64 ticks each cell receives one source, staggered across the room. */
public final class BucketLoadProbe implements DedicatedServerModInitializer {
    private static final ThreadMXBean THREAD = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final int N = 16;
    private static final int WARM = 512;
    private static final int SAMPLES = 2048;
    private static final int CYCLES = (WARM + SAMPLES) / 64;
    private static final AABB AREA = new AABB(0, 76, 0, 32, 90, 32);
    private final List<EntityMaid> maids = new ArrayList<>();
    private final List<BlockPos> sources = new ArrayList<>();
    private final long[] cpu = new long[SAMPLES];
    private int chunks;
    private int ticks;
    private int installed;
    private int realEmpty;
    private int realFilled;
    private long start;
    private long bytes;
    private boolean running;

    private static int count(List<ItemStack> items, Item item) {
        return items.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private void prepare(ServerLevel level) {
        if (running) throw new AssertionError("already running");
        if (!THREAD.isCurrentThreadCpuTimeSupported() || !THREAD.isThreadAllocatedMemorySupported()) {
            throw new AssertionError("unsupported metrics");
        }
        MaidConfig.MAID_WORK_RANGE.set(3);
        if (maids.isEmpty()) {
            for (int i = 0; i < N; i++) {
                var m = new EntityMaid(level);
                int x = 3 + 8 * (i % 4), z = 3 + 8 * (i / 4);
                m.snapTo(x + .5, 80, z + .5, -90, 0);
                m.setOwnerReference(EntityReference.of(new UUID(177, i + 1)));
                m.setTame(true, false);
                m.setSchedule(MaidSchedule.ALL);
                m.setInvulnerable(true);
                m.getSchedulePos().changeHomeMode(m, true);
                m.setPickup(false);
                m.setTask(new TaskCollectLiquid());
                m.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.MAID_BACKPACK_BIG)).orElseThrow());
                ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                m.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COMPASS));
                m.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                for (int k = 3; k < m.getAvailableBackpackInv().size(); k++) {
                    ItemsUtil.setStackInSlot(m.getMaidInv(), k, new ItemStack(Items.STONE, 64));
                }
                if (!level.addFreshEntity(m)) throw new AssertionError("Spawn " + i);
                maids.add(m);
                sources.add(new BlockPos(x + 2, 79, z));
            }
        }
        for (int i = 0; i < N; i++) {
            var m = maids.get(i);
            for (int n = 0; n < 3; n++) {
                var box = new ItemStack(Items.SHULKER_BOX);
                box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.BUCKET, 16),
                        new ItemStack(Items.DIAMOND, n + 1))));
                ItemsUtil.setStackInSlot(m.getMaidInv(), n, box);
            }
            m.getRandom().setSeed(176000 + i);
        }
        chunks = level.getChunkSource().getLoadedChunksCount();
        ticks = installed = realEmpty = realFilled = 0;
        start = 0;
        running = true;
    }

    private void finish(ServerLevel level) {
        running = false;
        int delta = level.getChunkSource().getLoadedChunksCount() - chunks;
        int filled = 0;
        boolean ok = delta == 0 && installed == CYCLES * N && level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty();
        for (int i = 0; i < N; i++) {
            var m = maids.get(i);
            var inv = new ArrayList<>(m.getMaidInv().copyToList());
            InventoryAstrolabe.preview(m, inv);
            int water = count(inv, Items.WATER_BUCKET);
            filled += water;
            ok &= m.isAlive() && !m.isInWater() && !m.isRemoved() && m.getHomeRadius() == 3
                    && water == CYCLES && count(inv, Items.BUCKET) == 48 - CYCLES && count(inv, Items.DIAMOND) == 6
                    && count(inv, Items.SHULKER_BOX) == 3 && m.equippedMainHand().is(Items.COMPASS)
                    && m.getOffhandItem().is(Items.SHIELD) && m.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty)
                    && level.isEmptyBlock(sources.get(i));
        }
        if (realEmpty != 0 || realFilled != 0) {
            ok &= realEmpty >= 7 * installed && realEmpty <= 11 * installed
                    && realFilled >= 8 * installed && realFilled <= 12 * installed;
        }
        Arrays.sort(cpu);
        System.out.printf(Locale.ROOT, "TLM_PROBE %s bucketload installed=%d water=%d equipped=%d/%d chunks=%d n=%d cpuUs=%.2f p50=%.2f p95=%.2f p99=%.2f bytes=%.1f%n",
                ok ? "PASS" : "FAIL", installed, filled, realEmpty, realFilled, delta, SAMPLES,
                Arrays.stream(cpu).average().orElseThrow() / 1000, cpu[SAMPLES / 2] / 1000.0,
                cpu[SAMPLES * 95 / 100] / 1000.0, cpu[SAMPLES * 99 / 100] / 1000.0, bytes / (double) SAMPLES);
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_bucketload").requires(s -> s.getEntity() == null).executes(ctx -> {
                    prepare(ctx.getSource().getLevel());
                    System.out.println("TLM_PROBE ready buckets");
                    return 1;
                })));
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (!running) return;
            if (ticks < WARM + SAMPLES && ticks % 4 == 0) {
                var pos = sources.get(ticks % 64 / 4);
                if (server.overworld().setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState())) installed++;
            }
            if (ticks == WARM) bytes = THREAD.getCurrentThreadAllocatedBytes();
            start = THREAD.getCurrentThreadCpuTime();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!running || start == 0) return;
            if (ticks >= WARM && ticks < WARM + SAMPLES) cpu[ticks - WARM] = THREAD.getCurrentThreadCpuTime() - start;
            if (ticks == WARM + SAMPLES - 1) bytes = THREAD.getCurrentThreadAllocatedBytes() - bytes;
            for (int i = 0; i < N; i++) {
                var stack = maids.get(i).equippedMainHand();
                if (stack.is(Items.BUCKET)) realEmpty++;
                if (stack.is(Items.WATER_BUCKET)) realFilled++;
            }
            if (++ticks == WARM + SAMPLES + 80) finish(server.overworld());
        });
    }
}
