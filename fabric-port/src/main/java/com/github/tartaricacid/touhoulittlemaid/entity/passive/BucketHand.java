package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jetbrains.annotations.Nullable;

/** 取液期间用真实装备槽持桶。跨刻只记工作槽和手中物品的身份，物品随原有库存存档。 */
public final class BucketHand {
    private static final String TAG = "MaidBucketHand";
    private static final int EMPTY_HAND = -1;
    private final int slot;
    private @Nullable ItemVariant held;
    private boolean pending;

    private BucketHand(int slot, @Nullable ItemVariant held) {
        this.slot = slot;
        this.held = held;
    }

    @Nullable
    public static BucketHand take(EntityMaid maid, Item result) {
        var manager = maid.getItemManager();
        if (manager.bucketHand != null || manager.grip != null || WorkHand.busy(maid) || result == Items.AIR) return null;
        var bag = maid.getAvailableInv(true);
        var bucket = WorkInventory.peekItem(maid, bag, Items.BUCKET);
        if (bucket.isEmpty()) return null;
        var hands = maid.getHandsInvWrapper();
        var task = maid.getTaskInv();
        try (var tx = Transaction.openOuter()) {
            var one = WorkInventory.exact(maid, bag, bucket, 1, tx);
            if (one.isEmpty()) return null;
            int slot = EMPTY_HAND;
            int count = hands.getAmountAsInt(0);
            if (count != 0) {
                // 包括主手原有的一叠空桶中剩下的部分。绝不覆盖其他工作的物品。
                slot = 0;
                while (slot < task.size() && task.getAmountAsInt(slot) != 0) slot++;
                var previous = hands.getResource(0);
                if (slot == task.size() || hands.extract(0, previous, count, tx) != count
                        || task.insert(slot, previous, count, tx) != count) return null;
            }
            var hand = new BucketHand(slot, ItemVariant.of(one));
            if (hands.insert(0, hand.held, 1, tx) != 1 || !hand.room(maid, result, tx)) return null;
            tx.commit();
            manager.bucketHand = hand;
            return hand;
        }
    }

    public boolean holding(EntityMaid maid) {
        var actual = maid.equippedMainHand();
        return this == maid.getItemManager().bucketHand && held != null && actual.getCount() == 1 && held.matches(actual);
    }

    /** 以还原原装备后的库存试装成品，不能把临时腾出的主手算成空位。 */
    public boolean room(EntityMaid maid, Item result) {
        return room(maid, result, null);
    }

    private boolean room(EntityMaid maid, Item result, @Nullable TransactionContext parent) {
        try (var tx = Transaction.openNested(parent)) {
            var hands = maid.getHandsInvWrapper();
            return held != null && hands.isValid(0, ItemVariant.of(result.getDefaultInstance())) && hands.extract(0, held, 1, tx) == 1
                    && restore(maid, tx)
                    && WorkInventory.store(maid, maid.getAvailableInv(false), result.getDefaultInstance(), false, tx).isEmpty();
        }
    }

    public void fill(EntityMaid maid, ItemStack filled) {
        WorkHand.swing(maid, InteractionHand.MAIN_HAND);
        maid.setItemInHand(InteractionHand.MAIN_HAND, filled);
        held = ItemVariant.of(filled);
    }

    private boolean restore(EntityMaid maid, TransactionContext tx) {
        if (slot == EMPTY_HAND) return true;
        var task = maid.getTaskInv();
        int count = task.getAmountAsInt(slot);
        if (count == 0) return true;
        var previous = task.getResource(slot);
        return task.extract(slot, previous, count, tx) == count
                && maid.getHandsInvWrapper().insert(0, previous, count, tx) == count;
    }

    boolean active() {
        return !pending;
    }

    /** 只归还实际仍在手上的桶。若外部换了装备，不动新装备，只把暂存物移回可用库存。 */
    public void finish(EntityMaid maid) {
        var manager = maid.getItemManager();
        if (manager.bucketHand != this) return;
        pending = true;
        if (holding(maid)) {
            try (var tx = Transaction.openOuter()) {
                if (maid.getHandsInvWrapper().extract(0, held, 1, tx) == 1 && restore(maid, tx)
                        && WorkInventory.store(maid, maid.getAvailableInv(false), held.toStack(), false, tx).isEmpty()) {
                    tx.commit();
                    manager.bucketHand = null;
                    return;
                }
            }
            // 最后一格被占用。保留手里这只桶的身份，腾出空间后优先把原来的物品还到主手。
            if (slot != EMPTY_HAND && maid.getTaskInv().getAmountAsInt(slot) != 0
                    && maid.getHandsInvWrapper().isValid(0, maid.getTaskInv().getResource(slot))) return;
        }
        held = null;
        if (slot == EMPTY_HAND || maid.getTaskInv().getAmountAsInt(slot) == 0) {
            manager.bucketHand = null;
            return;
        }
        var task = maid.getTaskInv();
        int count = task.getAmountAsInt(slot);
        var previous = task.getResource(slot);
        try (var tx = Transaction.openOuter()) {
            if (maid.equippedMainHand().isEmpty() && maid.getHandsInvWrapper().isValid(0, previous)) {
                if (!restore(maid, tx)) return;
            } else if (task.extract(slot, previous, count, tx) != count
                    || !WorkInventory.store(maid, maid.getAvailableInv(false), previous.toStack(count), false, tx).isEmpty()) {
                return;
            }
            tx.commit();
            manager.bucketHand = null;
        }
    }

    void save(EntityMaid maid, ValueOutput output) {
        var tag = output.child(TAG);
        tag.putInt("Slot", slot);
        if (holding(maid)) tag.putString("Item", BuiltInRegistries.ITEM.getKey(held.getItem()).toString());
    }

    static void recover(EntityMaid maid, ValueInput input) {
        var manager = maid.getItemManager();
        manager.bucketHand = null;
        var tag = input.child(TAG).orElse(null);
        if (tag == null) return;
        int slot = tag.getIntOr("Slot", -2);
        if (slot < EMPTY_HAND || slot >= maid.getTaskInv().size()) return;
        var actual = maid.equippedMainHand();
        boolean matches = actual.getCount() == 1
                && BuiltInRegistries.ITEM.getKey(actual.getItem()).toString().equals(tag.getStringOr("Item", ""));
        manager.bucketHand = new BucketHand(slot, matches ? ItemVariant.of(actual) : null);
        manager.bucketHand.finish(maid);
    }
}
