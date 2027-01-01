package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.task.IFarmTask;
import com.github.tartaricacid.touhoulittlemaid.compat.kaleidoscope.crop.SickleHarvest;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.*;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.FieldCrops;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.google.common.collect.ImmutableMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.function.Predicate;

public class MaidFarmPlantTask extends MaidHandTask {
    private final IFarmTask task;
    private final @Nullable MaidFarmMoveTask move;
    private long nextAction;
    private @Nullable MaidBlockTarget replant;
    private @Nullable BlockState harvested;

    public MaidFarmPlantTask(IFarmTask task) {
        this(task, null);
    }

    public MaidFarmPlantTask(IFarmTask task, @Nullable MaidFarmMoveTask move) {
        super(ImmutableMap.of(InitBrains.TARGET_POS, MemoryStatus.VALUE_PRESENT));
        this.task = task;
        this.move = move;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        return worldIn.getGameTime() >= nextAction && !WorkHand.busy(owner)
                && MaidBlockTarget.arrived(owner, MaidBlockTarget.Kind.FARM, task.getCloseEnoughDist());
    }

    @Override
    protected void start(ServerLevel world, EntityMaid maid, long gameTimeIn) {
        var selected = maid.getBrain().getMemory(InitBrains.TARGET_POS).orElse(null);
        if (selected == null) return;
        var pos = selected.currentBlockPosition().above();
        if (!canWork(world, maid, pos)) {
            MaidBlockTarget.clear(maid, selected);
            return;
        }
        var crop = world.getBlockState(pos);
        var tool = task.harvestTool(maid, crop);
        if (tool != null && !tool.test(maid.getMainHandItem()) && !tool.test(maid.getOffhandItem())
                && maid.canDestroyBlock(pos) && task.canHarvest(maid, pos, crop)) {
            var borrowed = WorkInventory.peek(maid, maid.getAvailableBackpackInv(), tool);
            if (!borrowed.isEmpty()) {
                MaidBlockTarget.stopApproach(maid, selected);
                maid.getLookControl().setLookAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                prepare(maid, borrowed, held -> {
                    if (maid.getBrain().getMemory(InitBrains.TARGET_POS).orElse(null) != selected) return held;
                    if (world.isLoaded(pos) && world.getBlockState(pos) == crop && tool.test(held)
                            && MaidBlockTarget.arrived(maid, MaidBlockTarget.Kind.FARM, task.getCloseEnoughDist())) {
                        work(world, maid, world.getGameTime());
                    } else {
                        MaidBlockTarget.clear(maid, selected);
                    }
                    return maid.equippedMainHand();
                });
                return;
            }
        }
        work(world, maid, gameTimeIn);
    }

    private void work(ServerLevel world, EntityMaid maid, long gameTimeIn) {
        var brain = maid.getBrain();
        var selected = brain.getMemory(InitBrains.TARGET_POS).orElse(null);
        var previous = selected == replant ? harvested : null;
        replant = null;
        harvested = null;
        MaidBlockTarget.use(maid, basePos -> {
            BlockPos cropPos = basePos.above();
            if (!canWork(world, maid, cropPos)) return;
            maid.getLookControl().setLookAt(cropPos.getX() + 0.5, cropPos.getY() + 0.5, cropPos.getZ() + 0.5);
            BlockState cropState = world.getBlockState(cropPos);
            if (maid.canDestroyBlock(cropPos) && task.canHarvest(maid, cropPos, cropState)) {
                boolean offhand = task instanceof TaskNormalFarm
                        && (SickleHarvest.offhand(maid, cropState) || FieldCrops.offhandCutter(maid, cropState));
                task.harvest(maid, cropPos, cropState);
                // 冷却、范围变化或受保护作物没有收成，不挥空手、不触发收获进度。
                if (world.getBlockState(cropPos) == cropState && (task instanceof TaskNormalFarm || task instanceof TaskSnow
                        || task instanceof TaskMelon || task instanceof TaskSugarCane || task instanceof TaskGrass
                        || task instanceof TaskCocoa)) {
                    if (move != null && FieldCrops.handPick(cropState)) move.failedPick(cropPos, cropState, gameTimeIn);
                    return;
                }
                // 借工具的工作已经在归还前用正确的手挥动过。
                if (!WorkHand.busy(maid)) WorkHand.swing(maid, offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
                MaidActivityRewards.onWork(maid);
                nextAction = gameTimeIn + maid.getRandom().nextIntBetweenInclusive(6, 10);
                if (maid.getOwner() instanceof ServerPlayer serverPlayer) {
                    InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.MAID_FARM);
                }
                // 收割和补种是两次操作。只记地点与原作物，等手空出来再检查种子、地块和距离。
                var after = world.getBlockState(cropPos);
                if (task instanceof TaskNormalFarm && (after.canBeReplaced() || FieldCrops.emptyTrellis(after))
                        && brain.getMemory(InitBrains.TARGET_POS).orElse(null) == selected) {
                    harvested = cropState;
                    replant = new MaidBlockTarget(basePos, MaidBlockTarget.Kind.FARM);
                    brain.setMemory(InitBrains.TARGET_POS, replant);
                    brain.setMemory(MemoryModuleType.LOOK_TARGET, replant);
                }
                return;
            }
            if (task instanceof TaskNormalFarm && !cropState.canBeReplaced() && !FieldCrops.emptyTrellis(cropState)) return;
            if (task instanceof TaskGrass || task instanceof TaskMelon || task instanceof TaskSnow) return;
            // 可可的四个方向逐个种，途中若被玩家占用，下一次按现场重新选择。
            plantOne(world, maid, basePos, previous);
        });
    }

    private static boolean canWork(ServerLevel world, EntityMaid maid, BlockPos pos) {
        if (maid.guiOpening || !world.isLoaded(pos) || !world.getWorldBorder().isWithinBounds(pos)
                || !maid.isWithinHome(pos)) return false;
        if (maid.hasHome()) return true;
        var owner = maid.getOwner();
        return owner != null && owner.isAlive() && owner.level() == world && pos.closerToCenterThan(owner.position(), 8);
    }

    private void plantOne(ServerLevel world, EntityMaid maid, BlockPos base, @Nullable BlockState original) {
        var soil = maid.level().getBlockState(base);
        var inv = maid.getAvailableInv(true);
        // 锄头或菠萝收获后先找同一作物，不让手中排在前面的另一种种子抢占原地。
        Predicate<ItemStack> suitable = stack -> task.isSeed(stack) && task.canPlant(maid, base, soil, stack);
        ItemStack seed = ItemStack.EMPTY;
        boolean normal = task.getClass() == TaskNormalFarm.class;
        if (original != null && task instanceof TaskNormalFarm) {
            seed = WorkInventory.peek(maid, inv, item -> item instanceof BlockItem bi
                    && bi.getBlock() == original.getBlock(), suitable);
        }
        if (seed.isEmpty()) seed = WorkInventory.peek(maid, inv, normal ? FieldCrops::possibleSeed : null, suitable);
        if (seed.isEmpty()) return;
        prepare(maid, seed, held -> {
            var crop = base.above();
            if (!canWork(world, maid, crop) || !MaidBlockTarget.farmInReach(maid, base, task.getCloseEnoughDist())
                    || world.getBlockState(base) != soil || !suitable.test(held)) return held;
            var type = held.getItem();
            int count = held.getCount();
            var result = task.plant(maid, base, soil, held);
            if (result.is(type) && result.getCount() >= count) return result;
            WorkHand.swing(maid, InteractionHand.MAIN_HAND);
            if (original == null) MaidActivityRewards.onWork(maid);
            nextAction = world.getGameTime() + maid.getRandom().nextIntBetweenInclusive(5, 9);
            if (maid.getOwner() instanceof ServerPlayer player) InitTrigger.MAID_EVENT.trigger(player, TriggerType.MAID_FARM);
            return result;
        });
    }
}
