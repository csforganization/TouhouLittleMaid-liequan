package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.sensor;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.google.common.collect.ImmutableSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.sensing.Sensor;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask.VERTICAL_SEARCH_RANGE;

public class MaidPickupEntitiesSensor extends Sensor<EntityMaid> {
    public MaidPickupEntitiesSensor() {
        super(30);
    }

    @Override
    public Set<MemoryModuleType<?>> requires() {
        return ImmutableSet.of(InitBrains.VISIBLE_PICKUP_ENTITIES);
    }

    @Override
    protected void doTick(ServerLevel worldIn, EntityMaid maid) {
        if (!maid.isTame() || !maid.isPickup()) {
            maid.getBrain().eraseMemory(InitBrains.VISIBLE_PICKUP_ENTITIES);
            return;
        }
        float radius = maid.getHomeRadius();
        AABB aabb;
        if (maid.hasHome()) {
            aabb = new AABB(maid.getHomePosition()).inflate(radius, VERTICAL_SEARCH_RANGE, radius);
        } else {
            aabb = maid.getBoundingBox().inflate(radius, VERTICAL_SEARCH_RANGE, radius);
        }
        var type = maid.getConfigManager().getPickupType();
        // 先排除生物、弹幕、范围外的掉落物等。保持近到远的顺序，再做有事件的背包试放和视线检测。
        List<Entity> items = worldIn.getEntitiesOfClass(Entity.class, aabb, e ->
                ((type.canPickItem() && (e instanceof ItemEntity || e instanceof AbstractArrow))
                || (type.canPickXp() && (e instanceof ExperienceOrb || e instanceof EntityPowerPoint)))
                && e.isAlive() && !e.isInWater() && e.closerThan(maid, radius + 1) && maid.isWithinHome(e.blockPosition()));
        if (items.size() > 1) items.sort(Comparator.comparingDouble(maid::distanceToSqr));
        if (!items.isEmpty()) items.removeIf(e -> !maid.canPickup(e, true) || !maid.hasLineOfSight(e));
        maid.getBrain().setMemory(InitBrains.VISIBLE_PICKUP_ENTITIES, items);
    }
}
