package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidExtinguishingTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFeedAnimalTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFeedOwnerTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidMilkTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidShearTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFeedOwner;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Shearable;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Close a gate after the last sensor pass. A previously visible target must still be reachable at use. */
public final class LivestockReachProbe implements DedicatedServerModInitializer {
    private static final class Worker extends EntityMaid {
        int swings;
        Item item;

        Worker(ServerLevel level) {
            super(level);
        }

        @Override
        public void swing(InteractionHand arm) {
            item = getItemInHand(arm).getItem();
            swings++;
            super.swing(arm);
        }
    }

    private static boolean check(ServerLevel level, int lane, String mode) {
        boolean closed = mode.equals("wall");
        var maid = new Worker(level);
        int z = 4 + lane * 2;
        maid.snapTo(5.65, 80, z + .5, 0, 0);
        maid.setHomeModeEnable(true);
        maid.setHomeTo(maid.blockPosition(), 5);
        maid.setTame(true, false);
        maid.setOnGround(true);
        maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CLOCK));
        maid.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        var input = List.of(Items.BUCKET, Items.SHEARS, Items.WHEAT, Items.BREAD, InitItems.EXTINGUISHER, InitItems.EXTINGUISHER).get(lane);
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, new ItemStack(input));
        LivingEntity target;
        var owner = FakePlayer.get(level, new GameProfile(new UUID(175, lane + 100), "Reach" + lane));
        if (lane == 3 || lane == 4) {
            owner.getFoodData().setFoodLevel(10);
            maid.setOwner(owner);
            target = owner;
            if (lane == 4) owner.setRemainingFireTicks(600);
        } else if (lane == 5) {
            target = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
            target.setRemainingFireTicks(600);
            maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(target));
        } else {
            target = (lane == 1 ? EntityTypes.SHEEP : EntityTypes.COW).create(level, EntitySpawnReason.COMMAND);
        }
        target.snapTo(7.5, 80, z + .5, 0, 0);
        var brain = maid.getBrain();
        var visible = new NearestVisibleLivingEntities(level, maid, List.of(target));
        brain.setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES, visible);
        if (!maid.hasLineOfSight(target) || !target.closerThan(maid, 2) || lane < 3 && !visible.contains(e -> e == target))
            throw new AssertionError("initial sight lane " + lane);
        var wall = new BlockPos(6, 80, z);
        if (closed) {
            level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
            if (maid.hasLineOfSight(target)) throw new AssertionError("no obstruction " + lane);
        }
        var work = switch (lane) {
            case 0 -> new MaidMilkTask(.6f);
            case 1 -> new MaidShearTask(.6f);
            case 2 -> new MaidFeedAnimalTask(.6f, 4);
            case 3 -> new MaidFeedOwnerTask(new TaskFeedOwner(), 2, .6f);
            case 4, 5 -> new MaidExtinguishingTask(.6f);
            default -> throw new AssertionError();
        };
        long now = level.getGameTime();
        boolean ran = work.tryStart(level, maid, now);
        if (ran && !closed && (maid.equippedMainHand() != maid.getMainHandItem()
                || !maid.equippedMainHand().is(input) || maid.swings != 0)) throw new AssertionError("preparation " + lane);
        if (mode.equals("interrupt")) {
            if (!ran) throw new AssertionError("no action to interrupt " + lane);
            switch (lane) {
                case 0, 1, 2 -> target.snapTo(12.5, 80, z + .5, 0, 0);
                case 3 -> owner.getFoodData().setFoodLevel(20);
                case 4, 5 -> target.clearFire();
            }
        }
        for (int step = 0; ran && step <= 8 && work.getStatus() == net.minecraft.world.entity.ai.behavior.Behavior.Status.RUNNING; step++) {
            work.tickOrStop(level, maid, now + step);
        }
        boolean walk = brain.hasMemoryValue(MemoryModuleType.WALK_TARGET);
        var bag = maid.getMaidInv().copyToList().stream().filter(stack -> !stack.isEmpty()).toList();
        boolean action = switch (lane) {
            case 0 -> bag.size() == 1 && bag.getFirst().is(Items.MILK_BUCKET);
            case 1 -> bag.size() == 1 && bag.getFirst().is(Items.SHEARS) && bag.getFirst().getDamageValue() == 1
                    && !((Shearable) target).readyForShearing();
            case 2 -> bag.isEmpty() && ((Animal) target).isInLove();
            case 3 -> bag.isEmpty() && owner.getFoodData().getFoodLevel() == 15;
            case 4, 5 -> bag.size() == 1 && bag.getFirst().is(InitItems.EXTINGUISHER) && bag.getFirst().getDamageValue() == 1;
            default -> false;
        };
        boolean unchanged = bag.size() == 1 && ItemStack.matches(new ItemStack(input), bag.getFirst())
                && (lane != 1 || ((Shearable) target).readyForShearing())
                && (lane != 2 || !((Animal) target).isInLove()) && (lane != 3 || owner.getFoodData().getFoodLevel() == (mode.equals("interrupt") ? 20 : 10));
        System.out.println("TLM_PROBE pen " + lane + " mode=" + mode + " done=" + action
                + " walk=" + walk + " swings=" + maid.swings + " tool=" + maid.item + " bag=" + bag);
        if (closed) {
            level.setBlockAndUpdate(wall.above(), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
        }
        return (!mode.equals("work") ? unchanged && maid.swings == 0
                : action && !walk && maid.swings == 1 && (lane == 3 || maid.item == input))
                && maid.getMainHandItem().is(Items.CLOCK) && maid.getOffhandItem().is(Items.SHIELD);
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_pen").requires(src -> src.getEntity() == null).executes(ctx -> {
                    try {
                        var level = ctx.getSource().getLevel();
                        int chunks = level.getChunkSource().getLoadedChunksCount();
                        var failed = new ArrayList<String>();
                        for (String mode : List.of("wall", "interrupt", "work")) {
                            for (int i = 0; i < 6; i++) {
                                if (!check(level, i, mode)) failed.add(i + "/" + mode);
                            }
                        }
                        if (!failed.isEmpty() || chunks != level.getChunkSource().getLoadedChunksCount())
                            throw new AssertionError("failures " + failed);
                        System.out.println("TLM_PROBE PASS pen");
                    } catch (Throwable problem) {
                        problem.printStackTrace();
                        System.out.println("TLM_PROBE FAIL pen " + problem);
                    }
                    return 1;
                })));
    }
}
