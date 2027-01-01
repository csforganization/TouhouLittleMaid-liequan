package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.entity.data.AnimationData;
import com.github.tartaricacid.touhoulittlemaid.entity.data.TaskData;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidAnimationPackage;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import static com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment.ANIMATION;

/**
 * 动画管理器，提供一些方法来设置、获取、同步女仆的动画状态
 */
@MaidManagerDef(alias = "animationManager", exposeView = true)
public class MaidAnimationManager {
    /**
     * 用于方便特殊动画播放的变量，目前仅支持捡雪球
     */
    public int animationId = 0;
    public long animationRecordTime = -1L;
    public boolean shouldReset = false;

    public final ItemStack[] handItemsForAnimation = new ItemStack[]{ItemStack.EMPTY, ItemStack.EMPTY};

    private final EntityMaid maid;
    private @Nullable ItemStack shownItem;
    private int showUntil;

    public void showWorkItem(Item item) {
        // 烹饪仅从装备同步。换工作前发出的短动画不能盖住真正拿起的厨具。
        var task = maid.getAttached(TaskData.TYPE);
        if (task != null && TaskCooking.UID.toString().equals(task.taskId())) return;
        if (shownItem == null || shownItem.getItem() != item) {
            shownItem = item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
        }
        showUntil = maid.tickCount + WorkHand.SWING_TICKS;
    }

    void clearWorkItem() {
        shownItem = null;
    }

    @Nullable ItemStack workItem() {
        if (shownItem == null) return null;
        if (maid.guiOpening || maid.tickCount >= showUntil || maid.isUsingItem() || maid.isSleeping() || !maid.isAlive()) shownItem = null;
        return shownItem;
    }

    MaidAnimationManager(EntityMaid maid) {
        this.maid = maid;
    }

    void tickClient() {
        // 镜头外和没有捡雪球动作的模型也要清理标记。起步后不再等动作播完。
        if (animationId == MaidAnimationPackage.PICK_UP_SNOWBALL
                && (maid.walkAnimation.speed() > 0.05F || System.currentTimeMillis() - animationRecordTime > 1750)) {
            animationId = MaidAnimationPackage.NONE;
            animationRecordTime = -1L;
            shouldReset = false;
        }
    }

    public boolean isBegging() {
        return this.getAnimationData().isBegging();
    }

    public void setBegging(boolean begging) {
        this.setAnimationData(this.getAnimationData().setBegging(begging));
    }

    public boolean isChargingCrossbow() {
        return this.getAnimationData().isChargingCrossbow();
    }

    public void setChargingCrossbow(boolean charging) {
        this.setAnimationData(this.getAnimationData().setChargingCrossbow(charging));
    }

    public boolean isSwingingArms() {
        return this.getAnimationData().isSwingingArms();
    }

    public void setSwingingArms(boolean swingingArms) {
        this.setAnimationData(this.getAnimationData().setSwingingArms(swingingArms));
    }

    public boolean isAiming() {
        return this.getAnimationData().isAiming();
    }

    public void setAiming(boolean aiming) {
        this.setAnimationData(this.getAnimationData().setAiming(aiming));
    }

    public ItemStack[] getHandItemsForAnimation() {
        return handItemsForAnimation;
    }

    private AnimationData getAnimationData() {
        return this.maid.getAttachedOrCreate(ANIMATION);
    }

    private void setAnimationData(AnimationData data) {
        this.maid.setAttached(ANIMATION, data);
    }

    public interface View {
        MaidAnimationManager getAnimationManager();

        default boolean isBegging() {
            return getAnimationManager().isBegging();
        }

        default void setBegging(boolean begging) {
            getAnimationManager().setBegging(begging);
        }

        default boolean isChargingCrossbow() {
            return getAnimationManager().isChargingCrossbow();
        }

        default boolean isSwingingArms() {
            return getAnimationManager().isSwingingArms();
        }

        default void setSwingingArms(boolean swingingArms) {
            getAnimationManager().setSwingingArms(swingingArms);
        }

        default boolean isAiming() {
            return getAnimationManager().isAiming();
        }

        default void setAiming(boolean aiming) {
            getAnimationManager().setAiming(aiming);
        }

        default ItemStack[] getHandItemsForAnimation() {
            return getAnimationManager().getHandItemsForAnimation();
        }
    }
}

