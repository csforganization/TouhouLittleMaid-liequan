package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jetbrains.annotations.Nullable;

import java.util.function.UnaryOperator;

/** 跨刻拿在主手的实物。原装备放进随女仆保存和掉落的工作栏，记录本身不另外保存一份物品。 */
public final class WorkGrip {
    private static final String TAG = "MaidWorkGrip";
    private static final int NO_SLOT = -1;
    private final int saved;
    private int source;
    private ItemVariant expected;
    private int amount;
    private boolean pending;
    private boolean preparing;

    private WorkGrip(int saved, int source, ItemStack held) {
        this.saved = saved;
        this.source = source;
        remember(held);
    }

    private void remember(ItemStack stack) {
        // 原料变成成品或返还容器时优先合堆，避免最后一只空瓶变成一格孤立的蜂蜜。
        // 本来拿在主副手里的物品仍按原手归还，受损的工具仍优先回原槽。
        if (source >= 2 && expected != null && expected.getItem() != stack.getItem()) source = NO_SLOT;
        expected = ItemVariant.of(stack);
        amount = stack.getCount();
    }

    private boolean matches(ItemStack stack) {
        return stack.getCount() == amount && (amount == 0 || expected.matches(stack));
    }

    /** 正在拿着的东西没有被菜单、受伤或其他行为替换时，可直接沿用。 */
    public static boolean ready(EntityMaid maid) {
        var grip = maid.getItemManager().grip;
        return grip != null && !grip.pending && grip.matches(maid.equippedMainHand());
    }

    /** 凭据指向实际装备。即使原先就拿着一只空桶，关菜单后也必须重新准备。 */
    public static @Nullable WorkGrip holdOne(EntityMaid maid, ItemStack sample) {
        if (sample.isEmpty() || !draw(maid, sample, 1)) return null;
        var manager = maid.getItemManager();
        if (manager.grip == null) manager.grip = new WorkGrip(NO_SLOT, 0, maid.equippedMainHand());
        return manager.grip;
    }

    public boolean fillFromTank(EntityMaid maid, ItemVariant expected) {
        if (!heldBy(maid) || maid.guiOpening || !maid.isAlive()
                || maid.isUsingItem() || WorkHand.swinging(maid)
                || !maid.getBackpackManager().automation().fillWorkBucket(expected)) return false;
        remember(maid.equippedMainHand());
        maid.playSound(expected.getItem() == Items.LAVA_BUCKET ? SoundEvents.BUCKET_FILL_LAVA : SoundEvents.BUCKET_FILL,
                0.6F, 1.0F);
        return true;
    }

    /** 仅一次短动作。返回的凭据随实际主手一起失效，读档或玩家关掉背包后不能继续旧动作。 */
    public static @Nullable WorkGrip prepare(EntityMaid maid, ItemStack sample) {
        if (maid.getItemManager().grip != null || WorkHand.busy(maid)) return null;
        var grip = holdOne(maid, sample);
        if (grip != null) grip.preparing = true;
        return grip;
    }

    boolean preparing() {
        return preparing;
    }

    public boolean heldBy(EntityMaid maid) {
        return maid.getItemManager().grip == this && ready(maid);
    }

    public boolean active(EntityMaid maid) {
        return preparing && heldBy(maid);
    }

    public void finish(EntityMaid maid, @Nullable UnaryOperator<ItemStack> action) {
        if (maid.getItemManager().grip != this) return;
        preparing = false;
        try {
            if (action != null && ready(maid) && !WorkHand.busy(maid)) {
                var held = maid.equippedMainHand();
                var result = action.apply(held);
                if (maid.getItemManager().grip == this) afterUse(maid, held, result);
            }
        } finally {
            if (maid.getItemManager().grip == this) release(maid);
        }
    }

    /** 只按实际可用数量取一叠。没有空的工作栏、盒袋不再可用等情况一律回滚。 */
    public static boolean draw(EntityMaid maid, ItemStack sample, int count) {
        var manager = maid.getItemManager();
        if (maid.guiOpening || maid.isUsingItem() || manager.bucketHand != null || !maid.isAlive()
                || count < 0 || (count == 0) != sample.isEmpty() || count > sample.getMaxStackSize()) return false;
        var current = maid.equippedMainHand();
        if (current.getCount() == count && (count == 0 || ItemStack.isSameItemSameComponents(current, sample))
                && (manager.grip == null || ready(maid))) {
            if (count == 0 && manager.grip == null) manager.grip = new WorkGrip(NO_SLOT, NO_SLOT, current);
            return true;
        }
        var previous = manager.grip;
        boolean reuse = current.isEmpty() && ready(maid);
        if (!reuse && !release(maid)) return false;
        var hands = maid.getHandsInvWrapper();
        var task = maid.getTaskInv();
        var bag = maid.getAvailableInv(true);
        int source = NO_SLOT;
        if (count > 0) {
            for (int i = 0; i < bag.size(); i++) {
                if (bag.getAmountAsInt(i) > 0 && bag.getResource(i).matches(sample)) {
                    source = i;
                    break;
                }
            }
        }
        try (var tx = Transaction.openOuter()) {
            ItemStack held;
            if (count == 0) held = ItemStack.EMPTY;
            else if (source != NO_SLOT && bag.getAmountAsInt(source) >= count) {
                // 已定位的那一格足够时可在同一事务内直取，不必再从第一格找一遍。
                var resource = bag.getResource(source);
                if (bag.extract(source, resource, count, tx) != count) return false;
                held = resource.toStack(count);
            } else {
                held = WorkInventory.exact(maid, bag, sample, count, tx);
                if (held.getCount() != count) return false;
            }
            int saved = reuse ? previous.saved : NO_SLOT;
            int left = hands.getAmountAsInt(0);
            if (left != 0) {
                var original = hands.getResource(0);
                saved = 0;
                while (saved < task.size() && task.getAmountAsInt(saved) != 0) saved++;
                if (saved >= task.size() || !hands.isValid(0, original)
                        || hands.extract(0, original, left, tx) != left
                        || task.insert(saved, original, left, tx) != left) return false;
            }
            if (count > 0 && hands.insert(0, ItemVariant.of(held), count, tx) != count) return false;
            tx.commit();
            manager.grip = new WorkGrip(saved, source, held);
            return true;
        }
    }

    /** 方块可能原地扣除材料、磨损工具，也可能返还一件完全不同的容器。 */
    public static void afterUse(EntityMaid maid, ItemStack before, ItemStack after) {
        var current = maid.equippedMainHand();
        var manager = maid.getItemManager();
        if (current != before && !current.isEmpty()) {
            // 交互回调另行占用了主手，不能用返回值覆盖它。
            if (after != current && !after.isEmpty()) WorkInventory.give(maid, after);
            return;
        }
        if (current != after || after.isEmpty() && current != ItemStack.EMPTY) {
            maid.setItemInHand(InteractionHand.MAIN_HAND, after.isEmpty() ? ItemStack.EMPTY : after);
        }
        if (manager.grip != null) {
            manager.grip.remember(after);
        } else if (before != after && !after.isEmpty()) {
            manager.grip = new WorkGrip(NO_SLOT, NO_SLOT, after);
        }
    }

    /** 优先回到原来的直接槽，来自盒袋的物品走星盘回存。外部已换手时只处理仍在工作栏的原装备。 */
    public static boolean release(EntityMaid maid) {
        var manager = maid.getItemManager();
        var grip = manager.grip;
        if (grip == null) return true;
        grip.pending = true;
        if (maid.guiOpening || maid.isUsingItem()) return false;
        boolean ours = grip.matches(maid.equippedMainHand());
        if (grip.saved == NO_SLOT && (!ours || grip.amount == 0 || grip.source == 0)) {
            manager.grip = null;
            return true;
        }
        try (var tx = Transaction.openOuter()) {
            if (!putAway(maid, grip, ours, tx)) return false;
            tx.commit();
            manager.grip = null;
            return true;
        }
    }

    /** 仅在调用者不会提交的试装事务里使用。原主手已经暂存时，拿掉手里的餐具不代表能空出这一格。 */
    public static boolean previewPutAway(EntityMaid maid, TransactionContext preview) {
        var grip = maid.getItemManager().grip;
        if (grip == null || grip.saved == NO_SLOT) return true;
        return grip.matches(maid.equippedMainHand()) && putAway(maid, grip, true, preview);
    }

    private static boolean putAway(EntityMaid maid, WorkGrip grip, boolean ours, TransactionContext tx) {
        var hands = maid.getHandsInvWrapper();
        var task = maid.getTaskInv();
        var bag = maid.getAvailableInv(true);
        if (ours && grip.amount != 0 && hands.extract(0, grip.expected, grip.amount, tx) != grip.amount) return false;
        if (grip.saved != NO_SLOT && task.getAmountAsInt(grip.saved) != 0) {
            int count = task.getAmountAsInt(grip.saved);
            var saved = task.getResource(grip.saved);
            if (task.extract(grip.saved, saved, count, tx) != count) return false;
            if (hands.getAmountAsInt(0) == 0 && hands.isValid(0, saved)) {
                if (hands.insert(0, saved, count, tx) != count) return false;
            } else if (!WorkInventory.store(maid, maid.getAvailableInv(false), saved.toStack(count), false, tx).isEmpty()) {
                return false;
            }
        }
        if (ours && grip.amount != 0) {
            int remaining = grip.amount;
            if (grip.source >= 0 && grip.source < bag.size()) {
                remaining -= (int) bag.insert(grip.source, grip.expected, remaining, tx);
            }
            if (remaining > 0 && !WorkInventory.store(maid, maid.getAvailableInv(false),
                    grip.expected.toStack(remaining), false, tx).isEmpty()) return false;
        }
        return true;
    }

    boolean pending() {
        return pending;
    }

    void save(EntityMaid maid, ValueOutput output) {
        var data = output.child(TAG);
        data.putInt("Slot", saved);
        data.putInt("Source", source);
        if (matches(maid.equippedMainHand()) && amount > 0) {
            data.putString("Item", BuiltInRegistries.ITEM.getKey(expected.getItem()).toString());
            data.putInt("Count", amount);
        }
    }

    static void recover(EntityMaid maid, ValueInput input) {
        var manager = maid.getItemManager();
        var data = input.child(TAG).orElse(null);
        if (data == null || manager.bucketHand != null) return;
        int slot = data.getIntOr("Slot", -2);
        if (slot < NO_SLOT || slot >= maid.getTaskInv().size()) return;
        var held = maid.equippedMainHand();
        boolean matches = !held.isEmpty() && held.getCount() == data.getIntOr("Count", 0)
                && BuiltInRegistries.ITEM.getKey(held.getItem()).toString().equals(data.getStringOr("Item", ""));
        manager.grip = new WorkGrip(slot, data.getIntOr("Source", NO_SLOT), matches ? held : ItemStack.EMPTY);
        release(maid);
    }
}
