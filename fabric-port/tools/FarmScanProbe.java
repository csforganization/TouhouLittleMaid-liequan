package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.task.ISpecialCropHandler;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFarmMoveTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFarmPlantTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.FieldCrops;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.UUID;

/** A crop with a nonstandard survival rule. Exercise resuming between rings, a moved home and a real planting. */
public final class FarmScanProbe implements ModInitializer {
    private static final BlockPos HOME = new BlockPos(32, 80, 32);
    private static final BlockPos FAR = HOME.east(24).above();
    private static final TaskNormalFarm TASK = new TaskNormalFarm();
    private CropBlock crop;
    private Item seed;
    private EntityMaid maid;
    private Candidate pending;
    private EntityMaid nextWorker;
    private int queries, chunks, max, ticks, target, planted, passes, firstReach;

    @Override
    public void onInitialize() {
        var id = Identifier.parse("summer_market:dune");
        crop = new CropBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.WHEAT)
                .setId(ResourceKey.create(Registries.BLOCK, id))) {
            @Override
            protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
                queries++;
                if (firstReach == 0 && pos.equals(FAR.above())) firstReach = ticks + 1;
                return level.getBlockState(pos.below()).is(Blocks.RED_SAND);
            }
        };
        Registry.register(BuiltInRegistries.BLOCK, id, crop);
        seed = Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(crop, new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, id))));
        for (var stage : List.of("start", "check", "stuck", "handoff", "reload", "race")) {
            CommandRegistrationCallback.EVENT.register((d, r, s) -> d.register(Commands.literal("tlm_scan_" + stage)
                    .requires(src -> src.getEntity() == null).executes(context -> {
                        try {
                            run(context.getSource().getLevel(), stage);
                            System.out.println("TLM_PROBE PASS field=" + stage);
                        } catch (Throwable fail) {
                            fail.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + fail);
                        }
                        return 1;
                    })));
        }
        ServerTickEvents.START_SERVER_TICK.register(server -> queries = 0);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (maid == null) return;
            ticks++;
            if (queries > 0) {
                max = Math.max(max, queries);
                passes++;
            }
            var goal = maid.getBrain().getMemory(InitBrains.TARGET_POS).orElse(null);
            if (target == 0 && goal != null && goal.currentBlockPosition().equals(FAR)) target = ticks;
            if (planted == 0 && server.overworld().getBlockState(FAR.above()).is(crop)) planted = ticks;
        });
    }

    private static void check(boolean value, String why) {
        if (!value) throw new AssertionError(why);
    }

    private EntityMaid worker(ServerLevel level, int range) {
        MaidConfig.MAID_WORK_RANGE.set(range);
        var farmer = new EntityMaid(level);
        farmer.snapTo(32.5, 80, 32.5, 0, 0);
        farmer.setOwnerReference(EntityReference.of(new UUID(0, 1459)));
        farmer.setInvulnerable(true);
        farmer.setSchedule(MaidSchedule.ALL);
        farmer.getSchedulePos().changeHomeMode(farmer, true);
        farmer.setTask(TASK);
        farmer.setHomeTo(HOME, range);
        farmer.setPickup(false);
        farmer.getRandom().setSeed(57825);
        return farmer;
    }

    private static final class Candidate extends MaidFarmMoveTask {
        Candidate() {
            super(TASK, .6f);
        }

        boolean found(ServerLevel level, EntityMaid farmer) {
            return shouldMoveTo(level, farmer, HOME.east().below());
        }
    }

    private void run(ServerLevel level, String stage) {
        switch (stage) {
            case "start" -> {
                check(FieldCrops.Soil.of(new ItemStack(seed)) == FieldCrops.Soil.CUSTOM, "custom survival treated as farmland");
                chunks = level.getChunkSource().getLoadedChunksCount();
                var first = worker(level, 32);
                ItemsUtil.setStackInSlot(first.getMaidInv(), 0, new ItemStack(seed, 2));
                var move = new MaidFarmMoveTask(TASK, .6f);
                queries = 0;
                long time = level.getGameTime();
                check(move.tryStart(level, first, time), "initial scan");
                int initial = queries;
                check(initial > 0 && !first.getBrain().hasMemoryValue(InitBrains.TARGET_POS), "phantom goal");
                move.doStop(level, first, time);
                first.guiOpening = true;
                check(!move.tryStart(level, first, time + 1) && move.searching(), "open inventory advanced scan");
                first.guiOpening = false;
                var next = HOME.west(4);
                first.setHomeTo(next, 12);
                first.snapTo(next.getX() + .5, next.getY(), next.getZ() + .5, 0, 0);
                level.setBlockAndUpdate(next.east().below(), Blocks.RED_SAND.defaultBlockState());
                check(move.tryStart(level, first, time + 2), "resume after move");
                check(first.getBrain().getMemory(InitBrains.TARGET_POS).orElseThrow().currentBlockPosition()
                        .equals(next.east().below()), "old center");
                System.out.println("TLM_METRIC firstSlice=" + initial + " newHomeGoal=true");
                level.setBlockAndUpdate(next.east().below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(FAR.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(FAR, Blocks.RED_SAND.defaultBlockState());
                maid = worker(level, 32);
                ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                var box = new ItemStack(Items.SHULKER_BOX);
                box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.WHEAT_SEEDS), new ItemStack(seed, 2))));
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
                check(level.addFreshEntity(maid), "spawn");
            }
            case "check" -> {
                System.out.printf("TLM_METRIC field passes=%d maximum=%d target=%d planted=%d chunks=%d pos=%s queried=%d radius=%d%n",
                        passes, max, target, planted, level.getChunkSource().getLoadedChunksCount() - chunks, maid.blockPosition(), firstReach, maid.getHomeRadius());
                check(target > 0 && target < 80 && planted > 0 && max <= 2048 + 5 * 7 * 7 + 4, "missed far seed, budget or latency");
                check(level.getBlockState(FAR.above()).is(crop) && level.getChunkSource().getLoadedChunksCount() == chunks, "extra load");
                var stock = new java.util.ArrayList<ItemStack>();
                com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe.preview(maid, stock);
                check(stock.stream().filter(s -> s.is(seed)).mapToInt(ItemStack::getCount).sum() == 1, "wrong seed count");
                maid.discard();
                maid = null;
            }
            case "stuck" -> {
                maid = worker(level, 8);
                // A datapack incorrectly declared an inert crop as hand-pickable. Leave it intact and move on.
                level.setBlockAndUpdate(HOME.east().below(), Blocks.RED_SAND.defaultBlockState());
                level.setBlockAndUpdate(HOME.east(), crop.getStateForAge(7));
                var other = HOME.east(4);
                level.setBlockAndUpdate(other.below(), Blocks.FARMLAND.defaultBlockState());
                level.setBlockAndUpdate(other, ((CropBlock) Blocks.WHEAT).getStateForAge(7));
                check(level.addFreshEntity(maid), "spawn stuck");
            }
            case "handoff" -> {
                check(level.getBlockState(HOME.east()).is(crop) && crop.getAge(level.getBlockState(HOME.east())) == 7,
                        "destroyed hand-pick crop");
                check(maid.getMaidInv().copyToList().stream().filter(s -> s.is(Items.WHEAT)).mapToInt(ItemStack::getCount).sum() == 1,
                        "stuck at failed interaction " + maid.blockPosition() + " " + maid.getBrain().getMemory(MemoryModuleType.LOOK_TARGET));
                maid.discard();
                maid = null;
                nextWorker = worker(level, 8);
                pending = new Candidate();
                long now = level.getGameTime();
                check(pending.found(level, nextWorker) && pending.tryStart(level, nextWorker, now), "unavailable test target");
                check(new MaidFarmPlantTask(TASK, pending).tryStart(level, nextWorker, now), "missed hand pick");
                check(!pending.found(level, nextWorker), "no delay for unchanged hand pick");
            }
            case "reload" -> {
                check(!FieldCrops.handPick(level.getBlockState(HOME.east())), "tag not reloaded");
                check(pending.found(level, nextWorker), "obsolete hand-pick exclusion after reload");
                TASK.harvest(nextWorker, HOME.east(), level.getBlockState(HOME.east()));
                check(level.getBlockState(HOME.east()) == crop.getStateForAge(0), "not switched to normal harvest");
            }
            case "race" -> {
                var first = worker(level, 8);
                var second = worker(level, 8);
                var pos = HOME.east(4);
                var wheat = ((CropBlock) Blocks.WHEAT).getStateForAge(7);
                level.setBlockAndUpdate(pos, wheat);
                check(TASK.canHarvest(first, pos, wheat) && TASK.canHarvest(second, pos, wheat), "unavailable wheat");
                TASK.harvest(first, pos, wheat);
                check(level.getBlockState(pos) == Blocks.WHEAT.defaultBlockState(), "first harvest");
                var carrots = Blocks.CARROTS.defaultBlockState();
                level.setBlockAndUpdate(pos, carrots);
                TASK.harvest(second, pos, wheat);
                check(level.getBlockState(pos) == carrots, "stale crop replaced carrots");
                var handler = new ISpecialCropHandler() {};
                handler.harvest(second, pos, wheat, false);
                handler.harvest(second, pos, wheat, true);
                check(level.getBlockState(pos) == carrots, "stale special crop broke carrots");
                check(second.getMaidInv().copyToList().stream().allMatch(ItemStack::isEmpty), "duplicate drop");
            }
        }
    }
}
