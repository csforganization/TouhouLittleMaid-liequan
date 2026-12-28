package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.UUID;

public final class MaidMovementProbe implements DedicatedServerModInitializer {
    private EntityMaid follower, home, idle;
    private FakePlayer owner;
    private int wet, lookedDown, walkedIntoSource;
    private boolean moving;

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (idle == null) return;
            if (idle.getXRot() > 30) lookedDown++;
            for (var maid : List.of(home, follower)) {
                if (maid.isInLava() || maid.isInWater()) wet++;
                maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).ifPresent(route -> {
                    var p = route.getTarget().currentBlockPosition();
                    if (!maid.level().getFluidState(p).isEmpty() || !maid.level().getFluidState(p.below()).isEmpty()) {
                        walkedIntoSource++;
                    }
                });
            }
        });
        for (String step : List.of("start", "check", "follow")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_move_" + step).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            switch (step) {
                                case "start" -> setup(level);
                                case "check" -> checkCollection();
                                case "follow" -> check(moving && follower.distanceToSqr(owner) < 16, "lost owner");
                            }
                            System.out.println("TLM_PROBE PASS movement " + step);
                        } catch (Throwable error) {
                            error.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + error);
                        }
                        return 1;
                    })));
        }
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private void setup(ServerLevel level) {
        owner = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "ShoreOwner"));
        owner.snapTo(4.5, 80, 3.5, 0, 0);
        for (int z = 0; z <= 15; z++) {
            for (int x = 0; x <= 15; x++) {
                level.setBlockAndUpdate(new BlockPos(x, 78, z), Blocks.STONE.defaultBlockState());
            }
        }
        // 水沟横在路上，不能用沿途的水冒充取到远处指定的岩浆。
        for (int z = 1; z <= 6; z++) level.setBlockAndUpdate(new BlockPos(6, 79, z), Blocks.WATER.defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(11, 79, 3), Blocks.LAVA.defaultBlockState());
        for (int z = 10; z <= 13; z++) {
            for (int x = 10; x <= 13; x++) level.setBlockAndUpdate(new BlockPos(x, 79, z), Blocks.WATER.defaultBlockState());
        }
        follower = spawn(level, 3, false, "lava_bucket");
        home = spawn(level, 12, true, "water_bucket");
        idle = spawn(level, 8, true, null);
        idle.setPickup(true);
        idle.setSchedule(MaidSchedule.ALL);
        check(level.addFreshEntity(new ItemEntity(level, 4.5, 80, 8.5, new ItemStack(Items.DIAMOND))), "drop");
        check(follower.getOwner() == owner, "missing owner");
    }

    private EntityMaid spawn(ServerLevel level, int z, boolean atHome, String filter) {
        var maid = new EntityMaid(level);
        maid.snapTo(2.5, 80, z + 0.5, 0, 0);
        maid.setInvulnerable(true);
        maid.setTame(true, false);
        maid.setOwner(owner);
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, atHome);
        maid.setPickup(false);
        if (filter != null) {
            maid.setTask(new TaskCollectLiquid());
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, new ItemStack(Items.BUCKET, atHome ? 3 : 1));
            maid.getBackpackManager().automation().rule(MaidAutomation.Mode.COLLECT).filter.add("minecraft:" + filter);
        }
        check(level.addFreshEntity(maid), "spawn");
        maid.getRandom().setSeed(720 + z);
        return maid;
    }

    private void checkCollection() {
        for (var maid : List.of(home, follower, idle)) {
            System.out.println("MOVE " + maid.position() + " " + maid.getMaidInv().copyToList().stream()
                    .filter(s -> !s.isEmpty()).toList() + " " + maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET));
        }
        System.out.println("MOVE wet " + wet + " route " + walkedIntoSource + " bowed " + lookedDown);
        check(wet == 0 && walkedIntoSource == 0, "targeted the liquid or got wet");
        check(ItemsUtil.isStackIn(follower.getAvailableInv(false), s -> s.is(Items.LAVA_BUCKET)), "no lava in follow");
        check(home.getMaidInv().copyToList().stream().filter(s -> s.is(Items.WATER_BUCKET)).count() == 3, "shore pickup");
        check(ItemsUtil.isStackIn(idle.getAvailableInv(false), s -> s.is(Items.DIAMOND)), "pickup");
        check(lookedDown <= 4, "looked down for " + lookedDown + " ticks");
        moving = true;
        owner.snapTo(1.5, 80, 3.5, 0, 0);
    }
}
