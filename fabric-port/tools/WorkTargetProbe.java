package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidArriveAtBlockTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFarmMoveTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFarmPlantTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidMoveToPredicateBlockTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidStealEdibleMoveBlockTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidStealEdibleUseTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidTorchMoveTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidTorchPlaceTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.MaidEdibleBlockAction;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.CropBlock;

import java.util.UUID;

/** Exercise real search and arrival separately so the intervening change is deterministic. */
public final class WorkTargetProbe implements ILittleMaid {
    public WorkTargetProbe() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_work_target").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                        System.out.println("TLM_ROUTE done");
                        return 1;
                    } catch (RuntimeException e) {
                        e.printStackTrace();
                        System.out.println("TLM_ROUTE failed");
                        return 0;
                    }
                })));
    }

    private static EntityMaid spawn(ServerLevel level, int id, BlockPos feet) {
        EntityMaid maid = new EntityMaid(level);
        maid.setUUID(new UUID(0, 4400 + id));
        maid.setPos(feet.getX() + .5, feet.getY(), feet.getZ() + .5);
        maid.setNoAi(true);
        maid.setPersistenceRequired();
        maid.setHomeModeEnable(true);
        maid.setHomeTo(feet, 3);
        maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.TORCH, 4));
        if (!level.addFreshEntity(maid)) throw new IllegalStateException("spawn " + id);
        return maid;
    }

    private static void verifyTarget(EntityMaid maid, BlockPos expected, boolean needsWalk) {
        var brain = maid.getBrain();
        var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        if (!brain.getMemory(InitBrains.TARGET_POS).orElseThrow().currentBlockPosition().equals(expected)
                || (walk != null) != needsWalk || walk != null && !walk.getTarget().currentBlockPosition().equals(expected)) {
            throw new IllegalStateException("Unexpected destination " + expected + ", walk=" + walk);
        }
    }

    private static void run(ServerLevel level) {
        long time = level.getGameTime();
        for (int id = 1; id <= 6; id++) {
            BlockPos feet = new BlockPos(6 + 6 * ((id - 1) % 3), 80, 7 + 6 * ((id - 1) / 3));
            var maid = spawn(level, id, feet);
            var brain = maid.getBrain();
            if (!new MaidTorchMoveTask(.6f).tryStart(level, maid, time)) throw new IllegalStateException("search");
            verifyTarget(maid, feet.below(), false);
            switch (id) {
                case 2 -> level.setBlockAndUpdate(feet, Blocks.GOLD_BLOCK.defaultBlockState());
                case 3 -> level.setBlockAndUpdate(feet.below(), Blocks.AIR.defaultBlockState());
                case 4 -> maid.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                case 5 -> brain.setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(feet.east(4), .6f, 0));
                case 6 -> level.setBlockAndUpdate(feet, Blocks.WATER.defaultBlockState());
            }
            var light = new MaidTorchPlaceTask(2);
            boolean ran = light.tryStart(level, maid, time);
            for (int tick = 0; tick <= 8 && light.getStatus() == net.minecraft.world.entity.ai.behavior.Behavior.Status.RUNNING; tick++) {
                light.tickOrStop(level, maid, time + tick);
            }
            var walk = brain.getMemory(MemoryModuleType.WALK_TARGET);
            System.out.println("TLM_TORCH id=" + id + " ran=" + ran + " block=" + level.getBlockState(feet).getBlock()
                    + " torches=" + maid.getMainHandItem().getCount() + " target=" + brain.hasMemoryValue(InitBrains.TARGET_POS)
                    + " walk=" + (walk.isEmpty() ? "none" : walk.get().getTarget().currentBlockPosition().equals(feet.east(4)) ? "new" : "old"));
        }

        BlockPos p = new BlockPos(23, 80, 11);
        level.setBlockAndUpdate(p.below(), InitBlocks.SNACK_CABINET.defaultBlockState());
        level.setBlockAndUpdate(p, Blocks.CAKE.defaultBlockState());
        var diner = spawn(level, 7, p.west());
        diner.setOnGround(true);
        new MaidStealEdibleMoveBlockTask(.6f).tryStart(level, diner, time);
        verifyTarget(diner, p, false);
        boolean farm = new MaidFarmPlantTask(new TaskNormalFarm()).tryStart(level, diner, time);
        boolean generic = new MaidArriveAtBlockTask(2, null).tryStart(level, diner, time);
        boolean eat = new MaidStealEdibleUseTask(2).tryStart(level, diner, time);
        System.out.println("TLM_FOOD farm=" + farm + " generic=" + generic + " eat=" + eat
                + " bites=" + level.getBlockState(p).getValue(CakeBlock.BITES));

        var worker = spawn(level, 8, p.east());
        worker.getBrain().setMemory(InitBrains.MAID_EDIBLE_BLOCK_ACTION, MaidEdibleBlockAction.TRY_STEAL);
        new MaidMoveToPredicateBlockTask(.6f, 2, m -> true, (m, pos) -> pos.equals(p)).tryStart(level, worker, time);
        verifyTarget(worker, p, true);
        boolean stolen = new MaidStealEdibleUseTask(2).tryStart(level, worker, time);
        boolean[] called = {false};
        boolean arrived = new MaidArriveAtBlockTask(2, (m, pos) -> called[0] = pos.equals(p)).tryStart(level, worker, time);
        System.out.println("TLM_WORK stolen=" + stolen + " arrived=" + arrived + " called=" + called[0]
                + " bites=" + level.getBlockState(p).getValue(CakeBlock.BITES));
        interrupted(level, time);
    }

    private static void interrupted(ServerLevel level, long time) {
        for (int id = 9; id <= 10; id++) {
            var feet = new BlockPos(6 * (id - 8), 80, 21);
            var maid = spawn(level, id, feet);
            var brain = maid.getBrain();
            ItemStack named = new ItemStack(Items.TORCH, 4);
            named.set(DataComponents.CUSTOM_NAME, Component.literal("torch-" + id));
            maid.setItemInHand(InteractionHand.MAIN_HAND, named.copy());
            new MaidTorchMoveTask(.6f).tryStart(level, maid, time);
            verifyTarget(maid, feet.below(), false);
            WalkTarget other = new WalkTarget(feet.below(), .4f, 1);
            if (id == 9) brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            else brain.setMemory(MemoryModuleType.WALK_TARGET, other);
            var light = new MaidTorchPlaceTask(2);
            boolean placed = light.tryStart(level, maid, time);
            for (int tick = 0; tick <= 8 && light.getStatus() == net.minecraft.world.entity.ai.behavior.Behavior.Status.RUNNING; tick++) {
                light.tickOrStop(level, maid, time + tick);
            }
            if (placed != (id == 9) || (placed ? !level.getBlockState(feet).is(Blocks.TORCH) : !level.isEmptyBlock(feet))
                    || !ItemStack.matches(maid.getMainHandItem(), named.copyWithCount(placed ? 3 : 4))
                    || brain.hasMemoryValue(InitBrains.TARGET_POS)
                    || brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null) != (placed ? null : other)) {
                throw new IllegalStateException("route " + id);
            }
        }
        var field = new BlockPos(18, 80, 21);
        var farmer = spawn(level, 11, field);
        var task = new TaskNormalFarm();
        level.setBlockAndUpdate(field.below(), Blocks.FARMLAND.defaultBlockState());
        level.setBlockAndUpdate(field, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7));
        new MaidFarmMoveTask(task, .6f).tryStart(level, farmer, time);
        verifyTarget(farmer, field.below(), false);
        level.setBlockAndUpdate(field, Blocks.AIR.defaultBlockState());
        if (new MaidTorchPlaceTask(2).tryStart(level, farmer, time)
                || !new MaidFarmPlantTask(task).tryStart(level, farmer, time)
                || farmer.getBrain().hasMemoryValue(InitBrains.TARGET_POS)
                || farmer.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)
                || !level.isEmptyBlock(field) || farmer.getMainHandItem().getCount() != 4) {
            throw new IllegalStateException("stale crop");
        }
        var next = new BlockPosTracker(field.west());
        new MaidMoveToPredicateBlockTask(.6f, 2, m -> true, (m, pos) -> pos.equals(field)).tryStart(level, farmer, time);
        verifyTarget(farmer, field, true);
        boolean ran = new MaidArriveAtBlockTask(2, (m, pos) -> {
            m.getBrain().setMemory(InitBrains.TARGET_POS, next);
            m.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(next, .7f, 1));
        }).tryStart(level, farmer, time);
        if (!ran || farmer.getBrain().getMemory(InitBrains.TARGET_POS).orElseThrow() != next
                || farmer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElseThrow().getTarget() != next) {
            throw new IllegalStateException("callback lost its route");
        }
        System.out.println("TLM_HANDOFF named=3 rerouted=4 staleCrop=clear callback=preserved");
    }
}
