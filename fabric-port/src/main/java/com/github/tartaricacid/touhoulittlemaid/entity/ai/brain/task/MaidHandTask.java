package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkGrip;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.util.TaskEquipUtil;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/** 拿出一件实物、瞄准、复核目标后操作。只在动作的几刻里保持行为运行，不给所有女仆加轮询。 */
public abstract class MaidHandTask extends MaidCheckRateTask {
    private record Draw(ItemVariant bucket, BooleanSupplier needed) {}
    private record Action(WorkGrip grip, long due, @Nullable Activity activity, UnaryOperator<ItemStack> use,
                          @Nullable Draw draw) {}

    private @Nullable Action action;

    protected MaidHandTask(Map<MemoryModuleType<?>, MemoryStatus> conditions) {
        super(conditions);
    }

    protected final boolean prepare(EntityMaid maid, ItemStack sample, UnaryOperator<ItemStack> use) {
        return prepare(maid, sample, use, null);
    }

    /** 只在明确需要液体时取一只空桶。接液和使用分成两个可独立打断的真实动作。 */
    protected final boolean prepareBucket(EntityMaid maid, ItemVariant bucket, BooleanSupplier needed,
                                          UnaryOperator<ItemStack> use) {
        var empty = TankBackpackData.findWorkBucket(maid);
        return !empty.isEmpty() && prepare(maid, empty, use, new Draw(bucket, needed));
    }

    private boolean prepare(EntityMaid maid, ItemStack sample, UnaryOperator<ItemStack> use, @Nullable Draw draw) {
        if (action != null) return false;
        var grip = WorkGrip.prepare(maid, sample);
        if (grip == null) return false;
        int delay = draw == null ? maid.getRandom().nextIntBetweenInclusive(4, 7) : maid.getRandom().nextIntBetweenInclusive(5, 9);
        long due = maid.level().getGameTime() + delay;
        action = new Action(grip, due, maid.getBrain().getActiveNonCoreActivity().orElse(null), use, draw);
        return true;
    }

    /** 装备中的工具直接按原手用。星盘在主手空闲时可以装备常用工具。 */
    protected final boolean withTool(EntityMaid maid, Predicate<ItemStack> accepts, Runnable use) {
        if (accepts.test(maid.getMainHandItem()) || accepts.test(maid.getOffhandItem())) {
            use.run();
            return true;
        }
        if (maid.getMainHandItem().isEmpty() && WorkInventory.active(maid)
                && !TaskEquipUtil.tryEquipCarried(maid, accepts)) return false;
        var tool = WorkInventory.peek(maid, maid.getAvailableInv(true), accepts);
        return !tool.isEmpty() && prepare(maid, tool, held -> {
            use.run();
            return maid.equippedMainHand();
        });
    }

    @Override
    protected final boolean canStillUse(ServerLevel level, EntityMaid maid, long time) {
        return action != null && action.grip.active(maid) && maid.isAlive() && maid.canBrainMoving()
                && !maid.isUsingItem() && !maid.guiOpening
                && (action.activity == null || maid.getBrain().isActive(action.activity));
    }

    @Override
    protected final void tick(ServerLevel level, EntityMaid maid, long time) {
        if (action == null || time < action.due) return;
        var next = action;
        action = null;
        if (next.draw == null) {
            next.grip.finish(maid, next.use);
        } else if (next.draw.needed.getAsBoolean() && next.grip.fillFromTank(maid, next.draw.bucket)) {
            WorkHand.swing(maid, InteractionHand.MAIN_HAND);
            action = new Action(next.grip, time + maid.getRandom().nextIntBetweenInclusive(5, 9), next.activity, next.use, null);
        } else {
            next.grip.finish(maid, null);
        }
    }

    @Override
    protected final void stop(ServerLevel level, EntityMaid maid, long time) {
        if (action != null) {
            action.grip.finish(maid, null);
            action = null;
        }
    }
}
