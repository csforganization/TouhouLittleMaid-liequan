package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public class MaidMilkTask extends MaidChoreTask {
    private static final int MAX_DELAY_TIME = 40;
    private final float speedModifier;

    public MaidMilkTask(float speedModifier) {
        super(ImmutableMap.of(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES, MemoryStatus.VALUE_PRESENT,
                MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT));
        this.speedModifier = speedModifier;
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    private static boolean availableCow(EntityMaid maid, LivingEntity entity) {
        return entity instanceof Cow && entity.isAlive() && !entity.isBaby() && maid.isWithinHome(entity.blockPosition());
    }

    private static ItemStack bucketForMilk(EntityMaid maid) {
        return WorkInventory.exchangeOne(maid, maid.getAvailableInv(true), Items.BUCKET,
                new ItemStack(Items.MILK_BUCKET), true);
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        // 空牧场不拆盒，到达后以当前容量复核。拿桶期间牛可能走开或被牵走。
        boolean checked = false;
        var route = new MaidHerdRoute();
        for (var cow : getEntities(maid).findAll(e -> availableCow(maid, e))) {
            if (cow.closerThan(maid, 2)) {
                if (!MaidInteraction.visible(maid, cow)) continue;
                var bucket = bucketForMilk(maid);
                if (bucket.isEmpty()) return;
                maid.getLookControl().setLookAt(cow);
                prepare(maid, bucket, held -> {
                    if (!stillNear(worldIn, maid, cow) || cow.isBaby()) return held;
                    maid.playSound(SoundEvents.COW_MILK, 1.0F, 1.0F);
                    WorkHand.swing(maid, InteractionHand.MAIN_HAND);
                    afterAction(maid);
                    return new ItemStack(Items.MILK_BUCKET);
                });
                return;
            }
            if (!checked) {
                if (bucketForMilk(maid).isEmpty()) return;
                checked = true;
            }
            if (route.reachableFirst(maid, cow)) {
                approach(maid, cow, speedModifier);
                return;
            }
        }
        approach(maid, route.alternative(maid), speedModifier);
    }

    private NearestVisibleLivingEntities getEntities(EntityMaid maid) {
        return maid.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES).orElse(NearestVisibleLivingEntities.empty());
    }
}
