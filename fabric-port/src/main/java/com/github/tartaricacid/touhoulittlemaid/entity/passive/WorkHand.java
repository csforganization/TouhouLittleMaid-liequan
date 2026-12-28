package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.network.message.WorkHandPackage;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** 一次工作交互的实际主手。借出的物品已从库存扣除，不占用第二个库存槽，也不跨刻保存。 */
public final class WorkHand implements AutoCloseable {
    static final int SWING_TICKS = 5;
    private final EntityMaid maid;
    private final @Nullable ItemStack previous;
    private final Item item;

    private WorkHand(EntityMaid maid, ItemStack held) {
        this.maid = maid;
        this.previous = maid.workHand;
        // 播放动作时物品可能已经耗尽、破损或变成另一种容器。
        this.item = held.getItem();
        maid.workHand = held;
    }

    public static WorkHand hold(EntityMaid maid, ItemStack held) {
        return new WorkHand(maid, held);
    }

    /** 保留工具的掉落效果，拿着种子、时钟等其他物品时腾出手采收。 */
    public static WorkHand forHarvest(EntityMaid maid) {
        var main = maid.getMainHandItem();
        return hold(maid, main.has(DataComponents.TOOL) ? main : ItemStack.EMPTY);
    }

    /** 仅在提取模型和动画时覆盖主手，背包界面和实际装备始终读原槽。 */
    public static @Nullable WorkHand forRender(EntityMaid maid) {
        var held = maid.getAnimationManager().workItem();
        return held == null ? null : new WorkHand(maid, held);
    }

    public void show() {
        // 真实装备已由原版同步。物品被消耗后不再用临时动画盖住刚还原的装备。
        if (!maid.getItemManager().holdingWorkItem() && !(maid.getTask() instanceof TaskCooking)
                && item != maid.equippedMainHand().getItem()) {
            WorkHandPackage.show(maid, item);
        }
    }

    public static boolean swinging(EntityMaid maid) {
        return maid.tickCount < maid.nextHandAction;
    }

    /** 工作、点心和工作餐共用双手。只在尝试动作时比较，换任务不会让她在同一刻动手两次。 */
    public static boolean busy(EntityMaid maid) {
        return maid.workHand != null || swinging(maid) || maid.guiOpening
                || maid.getItemManager().holdingBucket() || maid.getItemManager().preparingAction()
                || maid.isSleeping() || maid.isUsingItem();
    }

    public static void swing(EntityMaid maid, InteractionHand arm) {
        // 具体任务另有随机间隔。这里仅保护挥手动作，不能覆盖烹饪配置的最低 5 刻。
        maid.nextHandAction = maid.tickCount + SWING_TICKS;
        maid.swing(arm);
    }

    public void swing() {
        show();
        swing(maid, InteractionHand.MAIN_HAND);
    }

    @Override
    public void close() {
        maid.workHand = previous;
    }
}
