package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation.MaidNodeEvaluator;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingWork;
import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.google.common.base.Predicates;
import com.google.common.collect.ImmutableMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.function.Predicate;

public class MaidPickupEntitiesTask extends MaidBehavior {
    private static final int RETRY_TICKS = 10;
    private static final int RECHECK_TICKS = 6 * RETRY_TICKS;
    private PickupTerrain blocked;
    private long retryAt;
    private BlockPos failedFrom;
    private long failedItems;

    private final Predicate<EntityMaid> predicate;
    private final float speedModifier;

    public MaidPickupEntitiesTask(float speedModifier) {
        this(Predicates.alwaysTrue(), speedModifier);
    }

    public MaidPickupEntitiesTask(Predicate<EntityMaid> predicate, float speedModifier) {
        super(ImmutableMap.of(InitBrains.VISIBLE_PICKUP_ENTITIES, MemoryStatus.VALUE_PRESENT,
                MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT));
        this.predicate = predicate;
        this.speedModifier = speedModifier;
    }

    @Override
    protected boolean hasRequiredMemories(EntityMaid maid) {
        boolean ready = super.hasRequiredMemories(maid);
        if (blocked != null && !ready) blocked = null;
        return ready;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        if (!owner.isTame() || !owner.canBrainMoving() || !predicate.test(owner)) return false;
        if (failedFrom != null && worldIn.getGameTime() < retryAt && failedFrom.equals(owner.blockPosition())) {
            var items = owner.getBrain().getMemory(InitBrains.VISIBLE_PICKUP_ENTITIES).orElse(List.of());
            if (failedItems == positions(items)) return false;
        }
        return !owner.getItemManager().collectingLiquid() && !HanetsukiGame.ready(owner) && !CookingWork.working(owner);
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        var items = maid.getBrain().getMemory(InitBrains.VISIBLE_PICKUP_ENTITIES).orElse(List.of());
        var last = blocked;
        blocked = null;
        boolean repeated = items.size() == 1 && gameTimeIn == retryAt
                && maid.blockPosition().equals(failedFrom) && failedItems == positions(items);
        failedFrom = null;
        if (items.isEmpty()) return;
        var evaluator = maid.getNavigation().getNodeEvaluator();
        MaidPathFindingBFS paths = null;
        try {
            for (var item : items) {
                if (!item.isAlive() || item.isInWater() || !maid.isWithinHome(item.blockPosition())) continue;
                var pos = item.blockPosition();
                if (!worldIn.isLoaded(pos)) continue;
                // 地面寻路只接受物品所在格或上一格。两格都在半空且没有梯子、液体等支撑时，
                // 不必遍历整个家园。掉落物移格后立即重查，静止时最多四刻复查脚下支撑。
                if (evaluator.getClass() == MaidNodeEvaluator.class && pos.getY() > maid.getBlockY() + 1
                        && worldIn.getBlockState(pos).is(Blocks.AIR) && worldIn.getBlockState(pos.below()).is(Blocks.AIR)
                        && worldIn.getBlockState(pos.above()).is(Blocks.AIR)) continue;
                if (repeated && last != null && evaluator.getClass() == MaidNodeEvaluator.class
                        && last.unchanged(worldIn, maid, pos, gameTimeIn)) {
                    // 保留十刻检查间隔，铺路或改地形时在本次检查中立即走完整寻路。
                    blocked = last;
                    failedFrom = maid.blockPosition();
                    retryAt = gameTimeIn + RETRY_TICKS;
                    return;
                }
                if (paths == null) paths = new MaidPathFindingBFS(evaluator, worldIn, maid);
                if (paths.canPathReach(pos)) {
                    // 不写地面视线目标，掉落物消失后不能继续低头。
                    maid.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(item, speedModifier, 0));
                    return;
                }
            }
            if (!items.isEmpty()) {
                failedFrom = maid.blockPosition();
                failedItems = positions(items);
                // 连续失败且只有一个目标时，才尝试为简单地形留下短期记录。复杂地形也不逐次尝试建表。
                if (paths != null && repeated && evaluator.getClass() == MaidNodeEvaluator.class
                        && Math.floorMod(gameTimeIn + maid.getId(), RECHECK_TICKS) == 0) {
                    blocked = PickupTerrain.capture(worldIn, maid, items.getFirst().blockPosition(), gameTimeIn + RECHECK_TICKS);
                }
                // 原地开门、铺路等变化最迟 10 刻重试，各女仆错峰，移动或更换候选会提前重试。
                int interval = paths == null ? 4 : RETRY_TICKS;
                retryAt = gameTimeIn + interval - Math.floorMod(gameTimeIn + maid.getId(), interval);
            }
        } finally {
            if (paths != null) paths.finish();
        }
    }

    // 只用于提前结束短暂退避。不按物品数常驻分配数组，也不保留实体或世界。
    private static long positions(List<Entity> items) {
        long key = items.size();
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            long pos = item.isAlive() && !item.isInWater() ? item.blockPosition().asLong() : Long.MIN_VALUE;
            key = Long.rotateLeft(key, 11) * 31 + item.getId();
            key = Long.rotateLeft(key, 17) * 31 + pos;
        }
        return key;
    }
}
