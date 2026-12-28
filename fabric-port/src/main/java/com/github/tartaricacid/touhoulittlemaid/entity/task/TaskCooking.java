package com.github.tartaricacid.touhoulittlemaid.entity.task;

import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.mojang.datafixers.util.Pair;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Map;

public final class TaskCooking implements IMaidTask {
    public static final Identifier UID = IdentifierUtil.modLoc("cooking");

    @Override
    public Identifier getUid() {
        return UID;
    }

    @Override
    public ItemStack getIcon() {
        return InitItems.SCARLET_CHEF_HAT.getDefaultInstance();
    }

    @Override
    public boolean enableLookAndRandomWalk(EntityMaid maid) {
        return maid.getTaskManager().cooking().canStroll();
    }

    @Override
    public boolean enableEating(EntityMaid maid) {
        // 工作餐会把还没下锅的原料甚至刚出锅的成品吃掉。
        return false;
    }

    @Override
    public SoundEvent getAmbientSound(EntityMaid maid) {
        return null;
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createBrainTasks(EntityMaid maid) {
        return List.of(Pair.of(5, new Behavior<EntityMaid>(Map.of(), 1) {
            @Override
            protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid entity) {
                return entity.getTaskManager().cooking().ready(entity, level.getGameTime());
            }

            @Override
            protected void start(ServerLevel level, EntityMaid entity, long time) {
                entity.getTaskManager().cooking().step(level, entity);
            }
        }));
    }

    @Override
    public String getMaidActionSummary() {
        return "Cook with nearby kitchenware and available ingredients";
    }
}
