package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.FurnaceBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.sun.management.ThreadMXBean;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.lang.management.ManagementFactory;
import java.util.Locale;

/** Timed backpack serverTick only. The two time/alloc samples are outside all individual item operations. */
public final class FurnaceCyclesProbe implements DedicatedServerModInitializer {
    private static final ThreadMXBean THREAD = (ThreadMXBean) ManagementFactory.getThreadMXBean();

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, selection) -> dispatcher.register(
                Commands.literal("tlm_cycles").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS furnace_cycles");
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                })));
    }

    private void run(ServerLevel level) {
        var maid = new EntityMaid(level);
        int total = 0;
        for (int batch = -4; batch < 8; batch++) {
            var ovens = new FurnaceBackpackData[32];
            for (int i = 0; i < ovens.length; i++) {
                var oven = new FurnaceBackpackData();
                oven.setItem(0, new ItemStack(Items.RAW_IRON, 64));
                oven.setItem(1, new ItemStack(Items.COAL, 8));
                ovens[i] = oven;
            }
            long start = THREAD.getCurrentThreadCpuTime();
            long allocated = THREAD.getCurrentThreadAllocatedBytes();
            for (int tick = 0; tick < 12800; tick++) {
                for (var oven : ovens) oven.serverTick(level, maid);
            }
            allocated = THREAD.getCurrentThreadAllocatedBytes() - allocated;
            long cpu = THREAD.getCurrentThreadCpuTime() - start;
            for (var oven : ovens) {
                if (!oven.getItem(0).isEmpty() || !oven.getItem(1).isEmpty() || !oven.getItem(2).is(Items.IRON_INGOT)
                        || oven.getItem(2).getCount() != 64 || oven.getDataAccess().get(FurnaceBackpackData.PROGRESS) != 0
                        || oven.getDataAccess().get(FurnaceBackpackData.LIT) != 1)
                    throw new AssertionError("bad tick accounting " + oven + "/" + oven.getDataAccess().get(FurnaceBackpackData.LIT));
                total += oven.getItem(2).getCount();
            }
            double count = ovens.length * 12800;
            if (batch >= 0) System.out.printf(Locale.ROOT, "TLM_METRIC burn batch=%d cpuNs=%.3f bytes=%.2f%n",
                    batch, cpu / count, allocated / count);
        }
        System.out.println("TLM_PROBE completed=" + total);
    }
}
