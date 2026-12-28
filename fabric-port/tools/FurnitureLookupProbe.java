package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityJoy;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitPoi;
import com.sun.management.ThreadMXBean;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BiPredicate;

/** Alternate both lookups on the same server, same thread, same tick and same live furniture. */
public final class FurnitureLookupProbe implements DedicatedServerModInitializer {
    private static final ThreadMXBean METRICS = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final BlockPos HOME = new BlockPos(8, 80, 8);
    private static final BiPredicate<ServerLevel, BlockEntity> OCCUPIED = (world, te) ->
            !(te instanceof BlockEntityJoy joy) || world.getEntity(joy.getSitId()) != null;
    private static final int COUNT = 512;
    private static final MethodHandle QUERY = query();

    private static MethodHandle query() {
        try {
            var cls = Class.forName("com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFurniture");
            var lookup = MethodHandles.privateLookupIn(cls, MethodHandles.lookup());
            var method = MethodType.methodType(BlockPos.class, ServerLevel.class, EntityMaid.class, PoiType.class, BiPredicate.class);
            try {
                return MethodHandles.insertArguments(lookup.findStatic(cls, "nearest", method.appendParameterTypes(BlockPos.class)),
                        4, (BlockPos) null);
            } catch (NoSuchMethodException oldSignature) {
                return lookup.findStatic(cls, "nearest", method);
            }
        } catch (ReflectiveOperationException problem) {
            throw new AssertionError(problem);
        }
    }

    @Override
    public void onInitializeServer() {
        for (var stage : List.of("clear", "dense", "far", "near", "remove")) {
            CommandRegistrationCallback.EVENT.register((d, r, s) -> d.register(Commands.literal("tlm_seat_" + stage)
                    .requires(src -> src.getEntity() == null).executes(context -> {
                        try {
                            run(context.getSource().getLevel(), stage);
                            System.out.println("TLM_PROBE PASS furniture=" + stage);
                        } catch (Throwable problem) {
                            problem.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + problem);
                        }
                        return 1;
                    })));
        }
    }

    private static BlockPos legacy(ServerLevel world, EntityMaid maid) {
        return world.getPoiManager().getInRange(type -> type.value().equals(InitPoi.JOY_BLOCK),
                        maid.getBrainSearchPos(), maid.getHomeRadius(), PoiManager.Occupancy.ANY)
                .map(PoiRecord::getPos).filter(pos -> !OCCUPIED.test(world, world.getBlockEntity(pos)))
                .min(Comparator.comparingDouble(pos -> pos.distSqr(maid.blockPosition()))).orElse(null);
    }

    private static void run(ServerLevel level, String stage) throws Throwable {
        var maid = new EntityMaid(level);
        maid.snapTo(8.5, 80, 8.5, 0, 0);
        maid.setHomeModeEnable(true);
        int chunks = level.getChunkSource().getLoadedChunksCount();
        long id = Thread.currentThread().threadId();
        for (int range : new int[]{6, 32}) {
            maid.setHomeTo(HOME, range);
            BlockPos expected = stage.equals("near") ? HOME.east(3)
                    : range == 32 && (stage.equals("far") || stage.equals("remove")) ? HOME.east(24) : null;
            for (int pass = 0; pass < 6; pass++) {
                for (int index = 0; index <= 1; index++) {
                    boolean test = (pass + index) % 2 != 0;
                    long cpu = METRICS.getCurrentThreadCpuTime();
                    long alloc = METRICS.getThreadAllocatedBytes(id);
                    for (int i = 0; i < COUNT; i++) {
                        var result = test ? (BlockPos) QUERY.invokeExact(level, maid, InitPoi.JOY_BLOCK, OCCUPIED)
                                : legacy(level, maid);
                        if (!Objects.equals(result, expected)) {
                            throw new AssertionError(stage + " range=" + range + " new=" + test + " " + result + " != " + expected);
                        }
                    }
                    alloc = METRICS.getThreadAllocatedBytes(id) - alloc;
                    cpu = METRICS.getCurrentThreadCpuTime() - cpu;
                    if (pass >= 2) System.out.printf(Locale.ROOT,
                            "TLM_METRIC furniture stage=%s range=%d pass=%d candidate=%b cpuUs=%.3f bytes=%.1f n=%d%n",
                            stage, range, pass, test, cpu / (COUNT * 1000.0), alloc / (double) COUNT, COUNT);
                }
            }
        }
        if (level.getChunkSource().getLoadedChunksCount() != chunks) throw new AssertionError("chunk delta");
    }
}
