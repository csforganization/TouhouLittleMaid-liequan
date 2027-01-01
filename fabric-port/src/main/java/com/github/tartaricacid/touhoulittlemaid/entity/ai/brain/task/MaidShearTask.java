package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.github.tartaricacid.touhoulittlemaid.util.TaskEquipUtil;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Shearable;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.item.ItemStack;

public class MaidShearTask extends MaidChoreTask {
    private static final int MAX_DELAY_TIME = 12;
    private final float speedModifier;

    public MaidShearTask(float speedModifier) {
        super(ImmutableMap.of(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES, MemoryStatus.VALUE_PRESENT,
                MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT));
        this.speedModifier = speedModifier;
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        // 空牧场不查工具。到达后先还剪刀，再让星盘收羊毛，防止满包时工具被挤掉。
        var animals = getEntities(maid).findAll(e -> e instanceof Shearable animal && e.isAlive()
                && animal.readyForShearing() && maid.isWithinHome(e.blockPosition()));
        boolean checked = false;
        var route = new MaidHerdRoute();
        for (var animal : animals) {
            if (!checked) {
                if (WorkInventory.peek(maid, maid.getAvailableInv(true), TaskEquipUtil::shears).isEmpty()) return;
                checked = true;
            }
            if (animal.closerThan(maid, 2)) {
                if (!MaidInteraction.visible(maid, animal)) continue;
                maid.getLookControl().setLookAt(animal);
                withTool(maid, TaskEquipUtil::shears, () -> {
                    if (!stillNear(worldIn, maid, animal) || !((Shearable) animal).readyForShearing()) return;
                    if (WorkInventory.active(maid)) {
                        MaidInteraction.collectDrops(maid, animal.getBoundingBox().inflate(1.5), () -> {
                            shear(worldIn, maid, animal);
                            return ItemStack.EMPTY;
                        });
                    } else {
                        shear(worldIn, maid, animal);
                    }
                });
                return;
            }
            if (route.reachableFirst(maid, animal)) {
                approach(maid, animal, speedModifier);
                return;
            }
        }
        approach(maid, route.alternative(maid), speedModifier);
    }

    private void shear(ServerLevel level, EntityMaid maid, LivingEntity animal) {
        if (TaskEquipUtil.useTool(maid, TaskEquipUtil::shears, tool -> {
            var target = (Shearable) animal;
            if (!animal.isAlive() || !target.readyForShearing()) return false;
            maid.getLookControl().setLookAt(animal);
            target.shear(level, SoundSource.BLOCKS, tool);
            return true;
        })) afterAction(maid);
    }

    private NearestVisibleLivingEntities getEntities(EntityMaid maid) {
        return maid.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES).orElse(NearestVisibleLivingEntities.empty());
    }
}
