package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskHoney;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskTorch;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.UUID;

/** Four workers start within arm's reach, but the near side is blocked by a wall. */
public final class WorkReachProbe implements DedicatedServerModInitializer {
    private final ArrayList<Worker> crew = new ArrayList<>();
    private int chunks;

    private static final class Worker extends EntityMaid {
        private final BlockPos target;
        private final int lane;
        private int blocked;
        private int moves;
        private boolean wrongHand;

        Worker(ServerLevel level, int lane, BlockPos target) {
            super(level);
            this.lane = lane;
            this.target = target;
        }

        @Override
        public boolean canPlaceBlock(BlockPos pos) {
            return (lane != 2 || pos.equals(target)) && getWorldInteractionManager().canPlaceBlock(pos);
        }

        @Override
        public void swing(InteractionHand arm) {
            var actual = lane == 0 && level().getBlockState(target).getValue(BeehiveBlock.HONEY_LEVEL) == 5
                    ? target.west(6) : target;
            var hit = level().clip(new ClipContext(getEyePosition(), Vec3.atCenterOf(actual),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
            if (hit.getType() != HitResult.Type.MISS && !hit.getBlockPos().equals(actual)) blocked++;
            var inHand = getItemInHand(arm);
            wrongHand |= arm != InteractionHand.MAIN_HAND || (lane == 3 ? !inHand.isEmpty()
                    : !inHand.is(lane == 2 ? Items.TORCH : Items.GLASS_BOTTLE) || inHand.getCount() != 1);
            moves++;
            System.out.println("TLM_PROBE reach lane=" + lane + " t=" + tickCount + " feet=" + position()
                    + " target=" + actual + " tool=" + getItemInHand(arm) + " blocked=" + blocked);
            super.swing(arm);
        }
    }

    private void setup(ServerLevel level) {
        chunks = level.getChunkSource().getLoadedChunksCount();
        var hive = Blocks.BEEHIVE.defaultBlockState().setValue(BeehiveBlock.HONEY_LEVEL, 5);
        for (int i = 0; i < 4; i++) {
            var pos = new BlockPos(10 + 32 * (i & 1), 80, 8 + 32 * (i / 2));
            var worker = new Worker(level, i, pos);
            for (var block : BlockPos.betweenClosed(pos.offset(-1, 0, -1), pos.offset(i == 0 ? 1 : -1, 2, 1))) {
                level.setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
            }
            if (i < 2) {
                level.setBlockAndUpdate(pos, hive);
                if (i == 0) level.setBlockAndUpdate(pos.west(6), hive);
            } else if (i == 3) {
                level.setBlockAndUpdate(pos.below(), InitBlocks.SNACK_CABINET.defaultBlockState());
                level.setBlockAndUpdate(pos, Blocks.CAKE.defaultBlockState());
            }
            worker.snapTo(pos.getX() - 1.32, 80, pos.getZ() + .5, -90, 0);
            worker.setInvulnerable(true);
            worker.setOwnerReference(EntityReference.of(new UUID(0, 187)));
            worker.setTame(true, false);
            worker.setSchedule(MaidSchedule.ALL);
            worker.getSchedulePos().changeHomeMode(worker, true);
            worker.setTask(i < 2 ? new TaskHoney() : i == 2 ? new TaskTorch() : TaskManager.getIdleTask());
            worker.getSchedulePos().setWorkPos(pos);
            worker.setHomeTo(pos, 9);
            worker.setPickup(false);
            worker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CLOCK));
            worker.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            if (i != 3) ItemsUtil.setStackInSlot(worker.getMaidInv(), 0, new ItemStack(i == 2 ? Items.TORCH : Items.GLASS_BOTTLE));
            if (!level.addFreshEntity(worker)) throw new AssertionError("spawn " + i);
            worker.getRandom().setSeed(175 + i);
            crew.add(worker);
        }
    }

    private void verify(ServerLevel level) {
        var failed = new ArrayList<Integer>();
        for (var worker : crew) {
            var state = level.getBlockState(worker.target);
            var bag = worker.getMaidInv().copyToList().stream().filter(stack -> !stack.isEmpty()).toList();
            boolean worked = switch (worker.lane) {
                case 0 -> state.getValue(BeehiveBlock.HONEY_LEVEL) == 5
                        && level.getBlockState(worker.target.west(6)).getValue(BeehiveBlock.HONEY_LEVEL) == 0;
                case 1 -> state.getValue(BeehiveBlock.HONEY_LEVEL) == 0;
                case 2 -> state.is(Blocks.TORCH) && bag.isEmpty();
                case 3 -> state.is(Blocks.CAKE) && state.getValue(CakeBlock.BITES) == 1;
                default -> false;
            };
            if (worker.lane < 2) worked &= bag.size() == 1 && bag.getFirst().is(Items.HONEY_BOTTLE) && bag.getFirst().getCount() == 1;
            System.out.println("TLM_PROBE reach result lane=" + worker.lane + " state=" + state + " items=" + bag
                    + " position=" + worker.position() + " moves=" + worker.moves + " blocked=" + worker.blocked);
            if (!worked || worker.wrongHand || worker.blocked != 0 || worker.moves != 1 || !worker.getMainHandItem().is(Items.CLOCK)
                    || !worker.getOffhandItem().is(Items.SHIELD)) failed.add(worker.lane);
        }
        if (!failed.isEmpty() || level.getChunkSource().getLoadedChunksCount() != chunks) throw new AssertionError("lanes " + failed);
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (var mode : new String[]{"start", "check"}) {
                dispatcher.register(Commands.literal("tlm_reach_" + mode).requires(src -> src.getEntity() == null).executes(ctx -> {
                    try {
                        var level = ctx.getSource().getLevel();
                        if (mode.equals("start")) setup(level);
                        else verify(level);
                        System.out.println("TLM_PROBE PASS reach " + mode);
                    } catch (Throwable e) {
                        e.printStackTrace();
                        System.out.println("TLM_PROBE FAIL reach " + e);
                    }
                    return 1;
                }));
            }
        });
    }
}
