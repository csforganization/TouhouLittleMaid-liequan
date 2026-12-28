package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** A single disposable work area with concurrent cooking, refilling and smelting. */
public final class MaidWorkLoadProbe implements DedicatedServerModInitializer {
    private static final int WARM = 600;
    private final long[] times = new long[2400];
    private final List<EntityMaid> workers = new ArrayList<>();
    private int ticks, chunks;
    private final ServerMetrics metrics = new ServerMetrics();
    private long start;
    private boolean running;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_workers").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        prepare(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE ready workers=" + workers.size());
                    } catch (RuntimeException | AssertionError error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_workers_release").requires(s -> s.getEntity() == null).executes(ctx -> {
                    if (running || workers.size() != 24) {
                        System.out.println("TLM_PROBE FAIL workers still active or missing");
                        return 0;
                    }
                    for (var maid : workers) maid.discard();
                    workers.clear();
                    ticks = 0;
                    start = 0;
                    System.out.println("TLM_PROBE released 24 workers");
                    return 1;
                })));
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (!running) return;
            if (ticks == WARM) metrics.start();
            start = System.nanoTime();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!running || start == 0) return;
            if (ticks >= WARM) times[ticks - WARM] = System.nanoTime() - start;
            if (ticks == WARM + times.length - 1) metrics.finish("workers", times.length);
            if (++ticks == WARM + times.length) finish(server.overworld());
        });
    }

    private void prepare(ServerLevel level) {
        if (!workers.isEmpty()) throw new AssertionError("release the previous workers first");
        chunks = level.getChunkSource().getLoadedChunksCount();
        for (int i = 0; i < 24; i++) {
            int x = 4 + i % 8 * 8;
            int z = 8 + i / 8 * 16;
            var maid = new EntityMaid(level);
            maid.snapTo(x + 0.5, 80, z + 0.5, 0, 0);
            maid.setOwnerReference(EntityReference.of(new UUID(170, 1 + i % 8)));
            maid.setTame(true, false);
            maid.setInvulnerable(true);
            maid.setSchedule(MaidSchedule.ALL);
            maid.getSchedulePos().changeHomeMode(maid, true);
            maid.setPickup(false);
            var pos = new BlockPos(x + 2, 80, z);
            Item backpack, gear;
            if (i < 8) {
                maid.setTask(new TaskCollectLiquid());
                backpack = InitItems.TANK_BACKPACK;
                gear = InitItems.IBUKI_GOURD;
                level.setBlockAndUpdate(pos.below(), Blocks.WATER.defaultBlockState());
            } else if (i < 16) {
                maid.setTask(new TaskCooking());
                backpack = InitItems.MAID_BACKPACK_BIG;
                gear = InitItems.SCARLET_CHEF_HAT;
                level.setBlockAndUpdate(pos, Blocks.FURNACE.defaultBlockState());
            } else {
                backpack = InitItems.FURNACE_BACKPACK;
                gear = InitItems.MINI_HAKKERO;
            }
            maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(backpack)).orElseThrow());
            var item = new ItemStack(gear);
            if (i >= 8 && i < 16) {
                ItemChefHat.select(item, Identifier.parse("minecraft:baked_potato"));
                ItemChefHat.bind(item, level, pos);
            }
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, item);
            var rules = maid.getBackpackManager().automation();
            if (i < 8) rules.rule(MaidAutomation.Mode.TANK).enabled = true;
            if (i >= 16) rules.rule(MaidAutomation.Mode.FURNACE).enabled = true;
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, new ItemStack(i < 8 ? Items.BUCKET : i < 16 ? Items.POTATO : Items.RAW_IRON, 16));
            if (i >= 8) ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, new ItemStack(Items.COAL, 4));
            if (!level.addFreshEntity(maid)) throw new AssertionError("spawn " + i);
            maid.getRandom().setSeed(1700 + i);
            workers.add(maid);
        }
        running = true;
    }

    private static int count(EntityMaid maid, Item item) {
        return maid.getMaidInv().copyToList().stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private void finish(ServerLevel level) {
        running = false;
        int water = 0, cooked = 0, smelted = 0, active = 0;
        for (int i = 0; i < workers.size(); i++) {
            var maid = workers.get(i);
            int result;
            if (i < 8) {
                result = maid.getBackpackManager().getTankData().getDataAccess().get(0);
                water += result;
            } else if (i < 16) {
                result = count(maid, Items.BAKED_POTATO);
                cooked += result;
            } else {
                result = count(maid, Items.IRON_INGOT);
                smelted += result;
            }
            if (result > 0 && maid.isAlive() && !maid.isRemoved() && !maid.isInWater()) active++;
        }
        int delta = level.getChunkSource().getLoadedChunksCount() - chunks;
        Arrays.sort(times);
        boolean ok = active == 24 && delta == 0 && water == 8000;
        System.out.printf(Locale.ROOT, "TLM_PROBE %s workers=%d range=%d water=%d cooked=%d ingots=%d chunkDelta=%d ticks=%d p50=%.4fms p95=%.4fms p99=%.4fms%n",
                ok ? "PASS" : "FAIL", active, workers.getFirst().getHomeRadius(), water, cooked, smelted, delta, times.length,
                times[times.length / 2] / 1e6, times[95 * times.length / 100] / 1e6, times[99 * times.length / 100] / 1e6);
    }
}
