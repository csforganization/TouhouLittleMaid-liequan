package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidPickupEntitiesTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.registry.LandPathTypeRegistry;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.pathfinder.PathType;

import java.util.List;
import java.util.UUID;

/** Verify the retry decision independently from sensor cadence on a disposable world. */
public final class PickupRetryProbe implements DedicatedServerModInitializer {
    private static final BlockPos ORIGIN = new BlockPos(-8, 80, -8);
    private static final BlockPos GAP = ORIGIN.offset(2, -1, 0);

    private static void require(boolean result, String reason) {
        if (!result) throw new AssertionError(reason);
    }

    private static final class Task extends MaidPickupEntitiesTask {
        Task() {
            super(1);
        }

        void attempt(EntityMaid maid, long tick, boolean reachable) {
            require(hasRequiredMemories(maid), "inactive");
            start((ServerLevel) maid.level(), maid, tick);
            require(maid.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET) == reachable, "reachability " + tick);
        }

        Object saved() throws ReflectiveOperationException {
            var field = MaidPickupEntitiesTask.class.getDeclaredField("blocked");
            field.setAccessible(true);
            return field.get(this);
        }

        void verifyCleared(EntityMaid maid) throws ReflectiveOperationException {
            maid.getBrain().eraseMemory(InitBrains.VISIBLE_PICKUP_ENTITIES);
            require(!hasRequiredMemories(maid) && saved() == null, "retained after losing target");
        }
    }

    private static ItemEntity item(ServerLevel level, int dx) {
        return new ItemEntity(level, ORIGIN.getX() + dx + 0.5, 80.1, -7.5, new ItemStack(Items.DIAMOND));
    }

    private static void exercise(ServerLevel level) throws Exception {
        int chunks = level.getChunkSource().getLoadedChunksCount();
        var maid = new EntityMaid(level);
        maid.snapTo(-7.5, 80, -7.5, 0, 0);
        maid.setOwnerReference(EntityReference.of(new UUID(176, 10)));
        maid.setTame(true, false);
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(new TaskCollectLiquid());
        maid.setOnGround(true);
        maid.setHomeTo(ORIGIN, 12);
        var brain = maid.getBrain();
        var task = new Task();
        var far = item(level, 4);
        var near = item(level, -2);
        long start = 120 - Math.floorMod(maid.getId(), 60);
        for (String change : List.of("expiry", "forget", "move", "target", "list", "radius", "home", "above", "bridge")) {
            maid.setHomeTo(ORIGIN, 12);
            maid.snapTo(-7.5, 80, -7.5, 0, 0);
            maid.setOnGround(true);
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            brain.setMemory(InitBrains.VISIBLE_PICKUP_ENTITIES, List.of(far));
            task.attempt(maid, start - 10, false);
            require(task.saved() == null, "unexpected initial state");
            task.attempt(maid, start, false);
            var saved = task.saved();
            require(saved != null, "no recording " + change);
            task.attempt(maid, start + 10, false);
            require(task.saved() == saved, "did not reuse " + change);
            switch (change) {
                case "expiry" -> {
                    for (int n = 20; n <= 60; n += 10) task.attempt(maid, start + n, false);
                    require(task.saved() != null && task.saved() != saved, "no expiry");
                    task.verifyCleared(maid);
                }
                case "forget" -> task.verifyCleared(maid);
                case "move" -> {
                    maid.snapTo(-7.25, 80, -7.5, 0, 0);
                    task.attempt(maid, start + 20, false);
                }
                case "target" -> {
                    far.snapTo(near.getX(), near.getY(), near.getZ(), 0, 0);
                    task.attempt(maid, start + 11, true);
                    far = item(level, 4);
                }
                case "list" -> {
                    brain.setMemory(InitBrains.VISIBLE_PICKUP_ENTITIES, List.of(far, near));
                    task.attempt(maid, start + 11, true);
                }
                case "radius" -> {
                    maid.setHomeTo(ORIGIN, 10);
                    task.attempt(maid, start + 20, false);
                }
                case "home" -> {
                    maid.setHomeTo(ORIGIN.north(), 12);
                    task.attempt(maid, start + 20, false);
                }
                case "above" -> {
                    level.setBlockAndUpdate(ORIGIN.above(3), Blocks.STONE.defaultBlockState());
                    task.attempt(maid, start + 20, false);
                    level.setBlockAndUpdate(ORIGIN.above(3), Blocks.AIR.defaultBlockState());
                }
                case "bridge" -> {
                    level.setBlockAndUpdate(GAP, Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(GAP.east(), Blocks.STONE.defaultBlockState());
                    task.attempt(maid, start + 20, true);
                    level.setBlockAndUpdate(GAP, Blocks.AIR.defaultBlockState());
                    level.setBlockAndUpdate(GAP.east(), Blocks.AIR.defaultBlockState());
                }
            }
            require(task.saved() == null, "stale " + change);
            System.out.println("TLM_PROBE retry " + change + " OK");
            start += 120;
        }
        // Leave just one possible crossing and block the foot and head positions with a door.
        brain.eraseMemory(MemoryModuleType.WALK_TARGET);
        var point = GAP.above();
        level.setBlock(GAP, Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(GAP.east(), Blocks.STONE.defaultBlockState(), 2);
        for (boolean open : List.of(false, true)) {
            var state = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.OPEN, open);
            level.setBlock(point, state, 2);
            level.setBlock(point.above(), state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
            task.attempt(maid, start - 10, open);
            if (!open) task.attempt(maid, start, false);
            require(task.saved() == null, "door recorded");
            start += 120;
        }
        System.out.println("TLM_PROBE retry door OK");
        brain.eraseMemory(MemoryModuleType.WALK_TARGET);
        level.setBlock(point, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(point.above(), Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(GAP, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(GAP.east(), Blocks.AIR.defaultBlockState(), 2);
        // Use an entirely different set of sections for the late registration check.
        var next = ORIGIN.offset(48, 0, 0);
        maid.snapTo(40.5, 80, -7.5, 0, 0);
        maid.setOnGround(true);
        maid.setHomeTo(next, 12);
        level.setBlock(next.below(), Blocks.LAPIS_BLOCK.defaultBlockState(), 2);
        brain.setMemory(InitBrains.VISIBLE_PICKUP_ENTITIES, List.of(item(level, 52)));
        task.attempt(maid, start - 10, false);
        task.attempt(maid, start, false);
        require(task.saved() != null, "no dynamic baseline");
        LandPathTypeRegistry.registerDynamic(Blocks.LAPIS_BLOCK, (state, view, pos, adjacent) -> PathType.DAMAGING);
        task.attempt(maid, start + 10, false);
        require(task.saved() == null, "late registration ignored");
        task.attempt(maid, start + 50, false);
        task.attempt(maid, start + 60, false);
        require(task.saved() == null, "recorded dynamic terrain");
        require(chunks == level.getChunkSource().getLoadedChunksCount(), "additional chunks");
        System.out.println("TLM_PROBE retry dynamic OK, no new chunks");
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((d, r, s) -> d.register(Commands.literal("tlm_retry")
                .requires(src -> src.getEntity() == null).executes(ctx -> {
                    try {
                        exercise(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS retry");
                    } catch (Throwable ex) {
                        ex.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + ex);
                    }
                    return 1;
                })));
    }
}
