package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidTorchMoveTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidTorchPlaceTask;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskTorch;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Torch work crosses a chunk section boundary at Y=80. Only the far shelter is dark. */
public final class TorchScanProbe implements DedicatedServerModInitializer {
    private static final BlockPos HOME = new BlockPos(32, 80, 32);
    private static final BlockPos FAR = HOME.east(27);
    private int ticks, selected, lit, chunks, prepared;
    private String lastWalk = "";
    private EntityMaid maid;
    private BlockPos goal;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((d, r, s) -> d.register(Commands.literal("tlm_lamp_light")
                .requires(src -> src.getEntity() == null).executes(context -> {
                    var level = context.getSource().getLevel();
                    System.out.println("TLM_LIGHT home=" + level.getMaxLocalRawBrightness(HOME) + " far="
                            + level.getMaxLocalRawBrightness(FAR));
                    return 1;
                })));
        for (var stage : List.of("start", "check")) {
            CommandRegistrationCallback.EVENT.register((d, r, s) -> d.register(Commands.literal("tlm_lamp_" + stage)
                    .requires(src -> src.getEntity() == null).executes(context -> {
                        try {
                            var level = context.getSource().getLevel();
                            if (stage.equals("start")) start(level);
                            else finish(level);
                            System.out.println("TLM_PROBE PASS lamp=" + stage);
                        } catch (Throwable fail) {
                            fail.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + fail);
                        }
                        return 1;
                    })));
        }
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (maid == null) return;
            ticks++;
            var target = maid.getBrain().getMemory(InitBrains.TARGET_POS).orElse(null);
            if (selected == 0) {
                var walk = maid.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET);
                String state = maid.getBrain().getActiveNonCoreActivity().toString() + " " + maid.onGround() + " "
                        + walk.map(a -> a.getTarget().currentBlockPosition().toShortString()).orElse("-");
                if (!state.equals(lastWalk)) System.out.println("TLM_PROBE scan t=" + ticks + " " + state);
                lastWalk = state;
            }
            if (maid.getItemManager().holdingWorkItem() && maid.equippedMainHand().is(Items.TORCH)) prepared++;
            if (target != null && selected == 0) {
                selected = ticks;
                goal = target.currentBlockPosition().above();
            }
            if (lit == 0 && goal != null && server.overworld().getBlockState(goal).is(Blocks.TORCH)) lit = ticks;
        });
    }

    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    private static EntityMaid worker(ServerLevel level) {
        var worker = new EntityMaid(level);
        worker.snapTo(HOME.getX() + .5, HOME.getY(), HOME.getZ() + .5, 0, 0);
        worker.setOwnerReference(EntityReference.of(new UUID(0, 5802)));
        worker.setTame(true, false);
        worker.setSchedule(MaidSchedule.ALL);
        worker.getSchedulePos().changeHomeMode(worker, true);
        worker.setTask(new TaskTorch());
        worker.setHomeTo(HOME, 32);
        worker.setPickup(false);
        worker.getRandom().setSeed(701);
        return worker;
    }

    private static MaidTorchMoveTask begin(ServerLevel level, EntityMaid worker) {
        ItemsUtil.setStackInSlot(worker.getMaidInv(), 0, new ItemStack(Items.TORCH));
        var move = new MaidTorchMoveTask(.6f);
        check(move.tryStart(level, worker, level.getGameTime()), "search");
        check(move.searching() && !worker.getBrain().hasMemoryValue(InitBrains.TARGET_POS), "unsliced scan");
        move.doStop(level, worker, level.getGameTime());
        return move;
    }

    private void start(ServerLevel level) {
        check(level.getMaxLocalRawBrightness(HOME) >= 9 && level.getMaxLocalRawBrightness(FAR) < 9, "shelter");
        MaidConfig.MAID_WORK_RANGE.set(32);
        chunks = level.getChunkSource().getLoadedChunksCount();
        long time = level.getGameTime();
        var empty = worker(level);
        var cancel = begin(level, empty);
        empty.guiOpening = true;
        check(!cancel.tryStart(level, empty, time + 1) && cancel.searching(), "open inventory advanced scan");
        ItemsUtil.setStackInSlot(empty.getMaidInv(), 0, ItemStack.EMPTY);
        empty.guiOpening = false;
        check(cancel.tryStart(level, empty, time + 2) && !cancel.searching()
                && !empty.getBrain().hasMemoryValue(InitBrains.TARGET_POS), "lost torch");
        // A fresh maid is airborne for two ticks. Keep the pending ring without allowing an idle
        // stroll to steal the route, and without scanning every tick while waiting for the floor.
        var landing = worker(level);
        var retry = begin(level, landing);
        check(!landing.onGround() && retry.tryStart(level, landing, time + 1) && retry.searching()
                && !landing.getBrain().hasMemoryValue(InitBrains.TARGET_POS), "lost airborne search");
        retry.doStop(level, landing, time + 1);
        landing.setOnGround(true);
        int delay = 0;
        while (delay < 9 && !retry.tryStart(level, landing, time + 2 + delay)) delay++;
        check(delay >= 3 && delay <= 6 && !retry.searching()
                && landing.getBrain().hasMemoryValue(InitBrains.TARGET_POS), "landing delay " + delay);
        System.out.println("TLM_PROBE torch pending landing delay=" + delay);

        var moving = worker(level);
        var move = begin(level, moving);
        moving.setHomeTo(FAR, 12);
        moving.snapTo(FAR.getX() + .5, FAR.getY(), FAR.getZ() + .5, 0, 0);
        check(move.tryStart(level, moving, time + 1) && !move.searching()
                && moving.getBrain().getMemory(InitBrains.TARGET_POS).orElseThrow()
                .currentBlockPosition().equals(FAR.below()), "old home");
        moving.setHomeTo(HOME, 12);
        check(new MaidTorchPlaceTask(2).tryStart(level, moving, time + 2) && level.getBlockState(FAR).isAir()
                && moving.getMaidInv().copyToList().getFirst().is(Items.TORCH), "outside new home");

        maid = worker(level);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                new ItemStack(Items.DIAMOND, 5), new ItemStack(Items.TORCH))));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
        check(level.addFreshEntity(maid), "spawn");
    }

    private void finish(ServerLevel level) {
        var stock = new ArrayList<>(maid.getMaidInv().copyToList());
        InventoryAstrolabe.preview(maid, stock);
        int diamonds = stock.stream().filter(s -> s.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum();
        int count = 0;
        for (var pos : BlockPos.betweenClosed(FAR.offset(-8, 0, -8), FAR.offset(8, 0, 8))) {
            if (level.getBlockState(pos).is(Blocks.TORCH)) count++;
        }
        int delta = level.getChunkSource().getLoadedChunksCount() - chunks;
        System.out.println("TLM_METRIC torch=" + goal + " selected=" + selected + " lit=" + lit
                + " prepared=" + prepared + " placed=" + count + " diamonds=" + diamonds + " feet=" + maid.blockPosition() + " chunkDelta=" + delta);
        check(maid.isAlive() && selected > 1 && selected <= 20 && lit > selected && lit < 280 && count == 1 && prepared >= 4 && prepared <= 7
                && goal.getX() - HOME.getX() >= 24 && goal.getY() == HOME.getY(), "far placement");
        check(diamonds == 5 && stock.stream().noneMatch(s -> s.is(Items.TORCH)) && delta == 0, "stock or chunks");
    }
}
