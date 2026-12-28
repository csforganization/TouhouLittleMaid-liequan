package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.fishing.FishingTypeManager;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityChair;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;

import javax.annotation.Nullable;

public class MaidFindSitTask extends MaidCheckRateTask {
    private static final int MAX_DELAY_TIME = 12;
    private final float speedModifier;
    private long chatBubbleKey = -1;

    public MaidFindSitTask(float speedModifier) {
        super(ImmutableMap.of(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES, MemoryStatus.VALUE_PRESENT,
                MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT));
        this.speedModifier = speedModifier;
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        return super.checkExtraStartConditions(level, maid) && maid.canBrainMoving()
                && !maid.guiOpening && FishingTypeManager.isFishingRod(maid.getMainHandItem());
    }

    @Override
    protected void start(ServerLevel level, EntityMaid maid, long time) {
        Entity seat = findSeat(level, maid);
        if (seat == null) {
            String key = "chat_bubble.touhou_little_maid.inner.fishing.no_sit";
            chatBubbleKey = maid.getChatBubbleManager().addTextChatBubbleIfTimeout(key, chatBubbleKey);
        } else if (seat.closerThan(maid, 2)) {
            if (seat.getPassengers().isEmpty() && maid.hasLineOfSight(seat)) maid.startRiding(seat);
        } else {
            BehaviorUtils.setWalkAndLookTargetMemories(maid, seat, speedModifier, 1);
        }
    }

    @Nullable
    private static Entity findSeat(ServerLevel level, EntityMaid maid) {
        // 椅子已在生物感知列表中。只有无可用椅子时，才在工作范围内单独查询非生物的船和竹筏。
        var visible = maid.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES)
                .orElse(NearestVisibleLivingEntities.empty());
        var chair = visible.findClosest(entity -> entity instanceof EntityChair seat && seat.isTameableCanRide()
                && available(maid, seat));
        if (chair.isPresent()) return chair.get();
        AbstractBoat nearest = null;
        double best = Double.MAX_VALUE;
        for (var boat : level.getEntitiesOfClass(AbstractBoat.class, maid.searchDimension())) {
            double distance = maid.distanceToSqr(boat);
            if (distance < best && available(maid, boat) && !boat.isUnderWater() && maid.hasLineOfSight(boat)) {
                nearest = boat;
                best = distance;
            }
        }
        return nearest;
    }

    private static boolean available(EntityMaid maid, Entity seat) {
        return seat.isAlive() && seat.level() == maid.level() && !seat.isPassenger() && seat.getPassengers().isEmpty()
                && maid.isWithinHome(seat.blockPosition()) && maid.level().getWorldBorder().isWithinBounds(seat.blockPosition());
    }
}
