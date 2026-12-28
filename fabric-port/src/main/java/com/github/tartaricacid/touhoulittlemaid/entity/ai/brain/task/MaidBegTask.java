package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagItem;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingWork;
import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.player.Player;

public class MaidBegTask extends MaidBehavior {
    private static final int BEG_DISTANCE = 6;
    private static final int CLOSED_DISTANCE = 2;

    public MaidBegTask() {
        super(ImmutableMap.of(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES, MemoryStatus.VALUE_PRESENT));
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        return seesTemptation(owner) && !HanetsukiGame.ready(owner) && !CookingWork.working(owner);
    }

    public static boolean seesTemptation(EntityMaid maid) {
        // 只有主人手里的物品能触发。保留传感器的可见性判定，无需每刻遍历周围所有生物。
        var owner = maid.getOwner();
        if (owner == null || !owner.isAlive() || !owner.getMainHandItem().is(TagItem.MAID_TEMPTATION_ITEM)
                || !owner.closerThan(maid, BEG_DISTANCE) || !maid.isWithinHome(owner.blockPosition())) return false;
        var visible = maid.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES).orElse(null);
        return visible != null && visible.contains(owner);
    }

    @Override
    protected boolean canStillUse(ServerLevel worldIn, EntityMaid entityIn, long gameTimeIn) {
        return checkExtraStartConditions(worldIn, entityIn);
    }

    @Override
    protected boolean timedOut(long gameTime) {
        return false;
    }

    @Override
    protected void tick(ServerLevel worldIn, EntityMaid maid, long gameTime) {
        LivingEntity owner = maid.getOwner();
        if (owner instanceof Player) {
            if (!maid.closerThan(owner, CLOSED_DISTANCE)) {
                BehaviorUtils.setWalkAndLookTargetMemories(maid, owner, 0.6f, CLOSED_DISTANCE);
            } else {
                BehaviorUtils.lookAtEntity(maid, owner);
            }
            maid.setBegging(true);
        }
    }

    @Override
    protected void stop(ServerLevel worldIn, EntityMaid entityIn, long gameTimeIn) {
        entityIn.setBegging(false);
    }
}
