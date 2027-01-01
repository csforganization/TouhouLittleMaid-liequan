package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import cn.sh1rocu.touhoulittlemaid.util.transfer.CombinedResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.util.TaskEquipUtil;
import com.google.common.collect.ImmutableMap;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.PoiTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;

public class MaidCollectHoneyTask extends MaidChoreTask {
    private static final int MAX_DELAY_TIME = 100;
    private final float speed;
    private final int closeEnoughDist;
    @Nullable private LinkedHashMap<BlockPos, Long> blocked;

    public MaidCollectHoneyTask(float speed, int closeEnoughDist) {
        super(ImmutableMap.of(MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT,
                InitBrains.TARGET_POS, MemoryStatus.VALUE_ABSENT));
        this.speed = speed;
        this.closeEnoughDist = closeEnoughDist;
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid maid) {
        if (!super.checkExtraStartConditions(worldIn, maid)) return false;
        var inv = maid.getAvailableInv(true);
        if (WorkInventory.peekItem(maid, inv, Items.GLASS_BOTTLE).isEmpty()
                && WorkInventory.peek(maid, inv, TaskEquipUtil::shears).isEmpty()) return false;
        var pos = findBeehive(worldIn, maid);
        if (pos == null) return false;
        if (MaidBlockTarget.inReach(maid, pos, closeEnoughDist)) {
            maid.getBrain().setMemory(InitBrains.TARGET_POS, new BlockPosTracker(pos));
            return true;
        }
        // 只有需要走过去时才预演取瓶、归还工具和收纳产物。
        if (bottleForHoney(maid, inv).isEmpty() && (WorkInventory.peek(maid, inv, TaskEquipUtil::shears).isEmpty()
                || !WorkInventory.store(maid, inv, new ItemStack(Items.HONEYCOMB, 3), true, null).isEmpty())) return false;

        BlockPos stand = null;
        if (!sealed(worldIn, pos)) {
            var paths = new MaidPathFindingBFS(maid.getNavigation().getNodeEvaluator(), worldIn, maid);
            try {
                stand = MaidBlockTarget.approach(maid, paths, pos, closeEnoughDist);
            } finally {
                paths.finish();
            }
        }
        if (stand == null) {
            // 最近的蜂巢在密室里时，先试下一处。上限只计坐标，不保留方块实体。
            if (blocked == null) blocked = new LinkedHashMap<>(4);
            blocked.putLast(pos.immutable(), worldIn.getGameTime() + 120);
            if (blocked.size() > 8) blocked.pollFirstEntry();
        } else {
            BehaviorUtils.setWalkAndLookTargetMemories(maid, stand, speed, 0);
        }
        afterWalk(maid);
        return false;
    }

    private static boolean sealed(ServerLevel level, BlockPos pos) {
        for (var side : Direction.values()) {
            var neighbor = pos.relative(side);
            if (!level.isLoaded(neighbor)) return false;
            var state = level.getBlockState(neighbor);
            if (state.getBlock().hasDynamicShape() || !state.isCollisionShapeFullBlock(level, neighbor)) return false;
        }
        return true;
    }

    @Override
    protected void start(ServerLevel level, EntityMaid maid, long gameTime) {
        maid.getBrain().getMemory(InitBrains.TARGET_POS).ifPresent(target -> {
            BlockPos hivePos = target.currentBlockPosition();
            if (WorkHand.busy(maid) || !level.isLoaded(hivePos) || !maid.isWithinHome(hivePos)
                    || !MaidBlockTarget.inReach(maid, hivePos, closeEnoughDist)) return;
            BlockState hiveBlockState = level.getBlockState(hivePos);
            if (!hiveBlockState.hasProperty(BeehiveBlock.HONEY_LEVEL)) {
                return;
            }
            if (hiveBlockState.getValue(BeehiveBlock.HONEY_LEVEL) < 5) {
                return;
            }
            CombinedResourceHandler<ItemVariant> maidAvailableInv = maid.getAvailableInv(true);
            maid.getLookControl().setLookAt(hivePos.getX() + 0.5, hivePos.getY() + 0.5, hivePos.getZ() + 0.5);
            // 主手剪刀优先。带了瓶子时不能仅因为盒内另有剪刀就改收蜜脾。
            boolean shears = TaskEquipUtil.shears(maid.getMainHandItem());
            if (shears && collectHoneyComb(level, maid, maidAvailableInv, hiveBlockState, hivePos)) return;
            var bottle = bottleForHoney(maid, maidAvailableInv);
            if (!bottle.isEmpty()) {
                prepare(maid, bottle, held -> {
                    if (!atHive(level, maid, hiveBlockState, hivePos)) return held;
                    level.playSound(null, maid.getX(), maid.getY(), maid.getZ(), SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 1.0F, 1.0F);
                    resetHoneyLevel(level, hiveBlockState, hivePos);
                    WorkHand.swing(maid, InteractionHand.MAIN_HAND);
                    collected(maid);
                    return new ItemStack(Items.HONEY_BOTTLE);
                });
            } else if (!shears) {
                collectHoneyComb(level, maid, maidAvailableInv, hiveBlockState, hivePos);
            }
        });
        maid.getBrain().eraseMemory(InitBrains.TARGET_POS);
        maid.getBrain().eraseMemory(MemoryModuleType.LOOK_TARGET);
        maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
    }

    private boolean atHive(ServerLevel level, EntityMaid maid, BlockState state, BlockPos hive) {
        return level.isLoaded(hive) && level.getBlockState(hive) == state && maid.isWithinHome(hive)
                && MaidBlockTarget.inReach(maid, hive, closeEnoughDist);
    }

    private void collected(EntityMaid maid) {
        afterAction(maid);
        setNextCheckTickCount(maid.getRandom().nextIntBetweenInclusive(11, 20));
    }

    private boolean collectHoneyComb(ServerLevel level, EntityMaid maid, CombinedResourceHandler<ItemVariant> inv,
                                     BlockState state, BlockPos hive) {
        // 借出的剪刀也要归还，容量必须在借出前检查。
        var combs = new ItemStack(Items.HONEYCOMB, 3);
        if (!WorkInventory.store(maid, inv, combs, true, null).isEmpty()) return false;
        return withTool(maid, TaskEquipUtil::shears, () -> {
            if (!atHive(level, maid, state, hive)) return;
            if (!TaskEquipUtil.useTool(maid, TaskEquipUtil::shears, tool -> {
                resetHoneyLevel(level, state, hive);
                return level.getBlockState(hive) != state;
            })) return;
            WorkInventory.give(maid, combs);
            level.playSound(null, maid.getX(), maid.getY(), maid.getZ(), SoundEvents.BEEHIVE_SHEAR, SoundSource.BLOCKS, 1.0F, 1.0F);
            collected(maid);
        });
    }

    private static ItemStack bottleForHoney(EntityMaid maid, CombinedResourceHandler<ItemVariant> inv) {
        return WorkInventory.exchangeOne(maid, inv, Items.GLASS_BOTTLE, new ItemStack(Items.HONEY_BOTTLE), true);
    }

    @Nullable
    private BlockPos findBeehive(ServerLevel world, EntityMaid maid) {
        // POI 半径查询可能打开未载入的存储。只看已载入区块的蜂巢方块实体，保留蜂巢标签检查。
        if (blocked != null) {
            while (!blocked.isEmpty() && blocked.firstEntry().getValue() <= world.getGameTime()) blocked.pollFirstEntry();
            if (blocked.isEmpty()) blocked = null;
        }
        var center = maid.getBrainSearchPos();
        int range = Math.clamp(maid.getHomeRadius(), 1, 64);
        BlockPos nearest = null;
        double best = Double.MAX_VALUE;
        for (int x = (center.getX() - range) >> 4; x <= (center.getX() + range) >> 4; x++) {
            for (int z = (center.getZ() - range) >> 4; z <= (center.getZ() + range) >> 4; z++) {
                var chunk = world.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                for (var block : chunk.getBlockEntities().values()) {
                    var state = block.getBlockState();
                    if (!state.hasProperty(BeehiveBlock.HONEY_LEVEL) || state.getValue(BeehiveBlock.HONEY_LEVEL) < 5) continue;
                    var pos = block.getBlockPos();
                    double distance = pos.distToCenterSqr(maid.position());
                    if (distance >= best || blocked != null && blocked.containsKey(pos)
                            || center.distSqr(pos) > range * range || !maid.isWithinHome(pos)
                            || !world.getWorldBorder().isWithinBounds(pos)
                            || PoiTypes.forState(state).filter(type -> type.is(PoiTypeTags.BEE_HOME)).isEmpty()) continue;
                    best = distance;
                    nearest = pos;
                }
            }
        }
        return nearest;
    }

    public void resetHoneyLevel(Level level, BlockState state, BlockPos pos) {
        if (state.hasProperty(BeehiveBlock.HONEY_LEVEL)) {
            level.setBlock(pos, state.setValue(BeehiveBlock.HONEY_LEVEL, 0), Block.UPDATE_ALL);
        }
    }
}
