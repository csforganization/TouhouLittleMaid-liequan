package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityExtinguishingAgent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.github.tartaricacid.touhoulittlemaid.util.TaskEquipUtil;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.player.Player;

public class MaidExtinguishingTask extends MaidHandTask {
    private static final int MAX_DELAY_TIME = 12;
    private final float speed;

    public MaidExtinguishingTask(float speed) {
        super(ImmutableMap.of());
        this.speed = speed;
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        return super.checkExtraStartConditions(worldIn, owner) && !WorkHand.busy(owner);
    }

    @Override
    protected void start(ServerLevel level, EntityMaid maid, long gameTime) {
        var owner = maid.getOwner();
        if (owner instanceof Player && owner.isAlive() && owner.level() == level
                && owner.isOnFire() && maid.isWithinHome(owner.blockPosition())) {
            // 只有需要打断寻路救援玩家时才预查工具。自身和附近宠物直接在喷射时取用。
            if (WorkInventory.peek(maid, maid.getAvailableInv(true), item -> item == InitItems.EXTINGUISHER,
                    stack -> stack.is(InitItems.EXTINGUISHER)).isEmpty()) return;
            if (maid.closerThan(owner, 2) && MaidInteraction.visible(maid, owner)) {
                maid.getBrain().eraseMemory(MemoryModuleType.PATH);
                maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
                spray(level, maid, owner);
                return;
            }
            BehaviorUtils.setWalkAndLookTargetMemories(maid, owner, speed, 1);
        }
        // 一次喷射已覆盖附近范围，不能同一刻按着火实体种类重复扣耐久。
        if (maid.isOnFire()) {
            spray(level, maid, maid);
            return;
        }
        // 复用感知器的候选，出手前复核距离和存活状态。空场不再扫描实体或背包。
        var nearby = maid.getBrain().getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES);
        if (nearby.isEmpty()) return;
        for (var entity : nearby.get()) {
            if (entity instanceof TamableAnimal pet && pet.isAlive() && pet.isOnFire() && pet.level() == level
                    && maid.getBoundingBox().inflate(2, 1, 2).intersects(pet.getBoundingBox())
                    && MaidInteraction.visible(maid, pet)) {
                spray(level, maid, pet);
                return;
            }
        }
    }

    private void spray(ServerLevel level, EntityMaid maid, LivingEntity target) {
        if (target != maid) maid.getLookControl().setLookAt(target);
        withTool(maid, stack -> stack.is(InitItems.EXTINGUISHER), () -> {
            if (!target.isAlive() || !target.isOnFire() || target.level() != level) return;
            if (target != maid) {
                if (target instanceof Player) {
                    if (maid.getOwner() != target || !maid.closerThan(target, 2) || !maid.isWithinHome(target.blockPosition())) return;
                } else if (!maid.getBoundingBox().inflate(2, 1, 2).intersects(target.getBoundingBox())) return;
                if (!MaidInteraction.visible(maid, target)) return;
            }
            TaskEquipUtil.useTool(maid, stack -> stack.is(InitItems.EXTINGUISHER),
                    tool -> level.addFreshEntity(new EntityExtinguishingAgent(level, target.position(), maid)));
        });
    }
}
