package com.github.tartaricacid.touhoulittlemaid.entity.backpack.data;

import cn.sh1rocu.touhoulittlemaid.util.neoforge.ItemContainerContentsUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidItemManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BundleItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/** 工作取料直接修改容器组件，无需借用普通背包的空槽。试装、扣料和返还可共用一个事务。 */
public final class WorkInventory {
    private WorkInventory() {}

    public static boolean active(EntityMaid maid) {
        return maid.getMaidBauble().containsItem(InitItems.INVENTORY_ASTROLABE)
                && !maid.guiOpening && maid.level() instanceof ServerLevel && !maid.isSleeping()
                && maid.getScheduleDetail() == Activity.WORK;
    }

    static boolean safe(ItemStack stack) {
        return !stack.isEmpty() && !stack.has(DataComponents.CONTAINER) && !stack.has(DataComponents.BUNDLE_CONTENTS)
                && !stack.has(DataComponents.CONTAINER_LOOT) && !stack.has(InitDataComponent.MAID_INFO)
                && MaidItemManager.canInsertItem(stack);
    }

    private static boolean box(ItemStack stack) {
        return stack.getItem() instanceof BlockItem block && block.getBlock() instanceof ShulkerBoxBlock;
    }

    static boolean carrier(ItemStack stack) {
        if (stack.getCount() != 1 || stack.has(DataComponents.CONTAINER_LOOT) || stack.has(InitDataComponent.MAID_INFO)) return false;
        if (box(stack)) {
            return !stack.has(DataComponents.BUNDLE_CONTENTS)
                    && ItemContainerContentsUtil.getSlots(contents(stack)) <= 27;
        }
        return stack.getItem() instanceof BundleItem && !stack.has(DataComponents.CONTAINER)
                && stack.has(DataComponents.BUNDLE_CONTENTS)
                && stack.get(DataComponents.BUNDLE_CONTENTS).weight().result().isPresent();
    }

    private static ItemContainerContents contents(ItemStack box) {
        return box.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
    }

    /** 只读取实际存在的槽，保留盒袋顺序，不展开嵌套存储。 */
    private static void appendItems(ItemStack carrier, List<ItemStackTemplate> all) {
        if (!box(carrier)) {
            all.addAll(carrier.get(DataComponents.BUNDLE_CONTENTS).items());
            return;
        }
        var contents = contents(carrier);
        int size = ItemContainerContentsUtil.getSlots(contents);
        for (int i = 0; i < size; i++) {
            var unit = ItemContainerContentsUtil.getTemplateInSlot(contents, i);
            if (unit != null) all.add(unit);
        }
    }

    /** 只缓存不可变的载体内容。提交、读档、背包容量变化后失效，事务内部一律读现场。 */
    static final class Stock {
        private long revision = -1;
        private int size;
        private List<ItemStackTemplate> cached = List.of();
        @Nullable private List<ItemStackTemplate> distinct = List.of();

        void clear() {
            revision = -1;
            cached = distinct = List.of();
        }

        // 只用于寻找一个符合条件的栈。计数、合并取料和配方预览必须遍历完整库存。
        List<ItemStackTemplate> samples(EntityMaid maid) {
            var all = read(maid);
            if (Transaction.isOpen()) return all;
            // 计数和配方只读完整列表。只在真正查找样品时按首次出现顺序去重。
            if (distinct == null) {
                var unique = new ObjectLinkedOpenHashSet<ItemStackTemplate>(Math.min(16, all.size()));
                for (int i = 0; i < all.size(); i++) unique.add(all.get(i));
                distinct = unique.size() == all.size() ? all : List.copyOf(unique);
            }
            return distinct;
        }

        boolean contains(EntityMaid maid, ItemStack stack) {
            for (var candidate : samples(maid)) {
                if (matches(candidate, stack)) return true;
            }
            return false;
        }

        List<ItemStackTemplate> read(EntityMaid maid) {
            var bag = maid.getAvailableBackpackInv();
            long current = maid.getItemManager().backpackRevision();
            boolean live = Transaction.isOpen();
            if (!live && current == revision && size == bag.size()) return cached;
            var all = new ArrayList<ItemStackTemplate>();
            for (int i = 0; i < bag.size(); i++) {
                if (bag.getAmountAsInt(i) != 1) continue;
                var container = ItemUtil.getStack(bag, i);
                if (carrier(container)) appendItems(container, all);
            }
            if (live) return all;
            revision = current;
            size = bag.size();
            cached = List.copyOf(all);
            distinct = cached.size() <= 4 ? cached : null;
            return cached;
        }
    }

    static ItemStack findStored(EntityMaid maid, Predicate<ItemStack> test) {
        return findStored(maid, null, test);
    }

    static ItemStack findStored(EntityMaid maid, @Nullable Predicate<Item> possible, Predicate<ItemStack> test) {
        var stock = maid.getBackpackManager().automation().stock;
        // 已知物品类型时直接跳过无关模板，不为一次查找构建整包去重集合。
        return find(possible == null ? stock.samples(maid) : stock.read(maid), possible, null, test);
    }

    public static ItemStack peekStored(EntityMaid maid, @Nullable Predicate<ItemStackTemplate> possible, Predicate<ItemStack> test) {
        if (!active(maid)) return ItemStack.EMPTY;
        return find(maid.getBackpackManager().automation().stock.samples(maid), null, possible, test);
    }

    private static ItemStack find(List<ItemStackTemplate> items, @Nullable Predicate<Item> possible,
                                  @Nullable Predicate<ItemStackTemplate> candidate, Predicate<ItemStack> test) {
        for (int i = 0; i < items.size(); i++) {
            var unit = items.get(i);
            if (possible != null && !possible.test(unit.item().value()) || candidate != null && !candidate.test(unit)) continue;
            var stack = unit.create();
            if (safe(stack) && test.test(stack)) return stack;
        }
        return ItemStack.EMPTY;
    }

    public static int available(EntityMaid maid, ResourceHandler<ItemVariant> inv, ItemStack stack) {
        int count = 0;
        for (int i = 0; i < inv.size(); i++) {
            if (inv.getResource(i).matches(stack)) count += inv.getAmountAsInt(i);
        }
        if (active(maid) && safe(stack)) {
            var components = stack.getComponentsPatch();
            for (var item : maid.getBackpackManager().automation().stock.read(maid)) {
                if (item.item().value() == stack.getItem() && item.components().equals(components)) count += item.count();
            }
        }
        return count;
    }

    /** 菜单只读检查，即使休息中或正在查看背包也能看到星盘内的物资。实际扣料仍走 active。 */
    public static boolean hasSupply(EntityMaid maid, ResourceHandler<ItemVariant> inv, Predicate<ItemStack> filter) {
        return !direct(inv, null, filter).isEmpty() || maid.getMaidBauble().containsItem(InitItems.INVENTORY_ASTROLABE)
                && !findStored(maid, filter).isEmpty();
    }

    public static ItemStack peek(EntityMaid maid, ResourceHandler<ItemVariant> inv, Predicate<ItemStack> filter) {
        return peek(maid, inv, null, filter);
    }

    /** 查找固定物品时，先匹配类型。只在候选命中后创建保留名称和其他组件的物品栈。 */
    public static ItemStack peekItem(EntityMaid maid, ResourceHandler<ItemVariant> inv, Item item) {
        return peek(maid, inv, type -> type == item, stack -> stack.is(item));
    }

    // 先排除类型不可能符合的物品，避免为几十个未命中的盒内样品反复实例化物品栈。
    public static ItemStack peek(EntityMaid maid, ResourceHandler<ItemVariant> inv, @Nullable Predicate<Item> possible,
                                 Predicate<ItemStack> filter) {
        var found = direct(inv, possible, filter);
        return found.isEmpty() && active(maid) ? findStored(maid, possible, filter) : found;
    }

    public static ItemStack direct(ResourceHandler<ItemVariant> inv, @Nullable Predicate<Item> possible, Predicate<ItemStack> filter) {
        for (int i = 0; i < inv.size(); i++) {
            int amount = inv.getAmountAsInt(i);
            if (amount == 0) continue;
            var resource = inv.getResource(i);
            if (resource.isBlank() || possible != null && !possible.test(resource.getItem())) continue;
            var stack = resource.toStack(amount);
            if (!stack.isEmpty() && filter.test(stack)) return stack;
        }
        return ItemStack.EMPTY;
    }

    /** 适合一轮中要逐个询问多只动物的场景，只展开一次背包。绝不跨刻保存可变的物品栈。 */
    public static List<ItemStack> samples(EntityMaid maid, ResourceHandler<ItemVariant> inv) {
        var result = new ArrayList<ItemStack>();
        for (int i = 0; i < inv.size(); i++) {
            if (inv.getAmountAsInt(i) > 0) result.add(ItemUtil.getStack(inv, i));
        }
        if (active(maid)) {
            for (var unit : maid.getBackpackManager().automation().stock.samples(maid)) {
                var stack = unit.create();
                if (safe(stack)) result.add(stack);
            }
        }
        return result;
    }

    /** 装瓶、挤奶等必须同时成功。先在事务外找一件，避免缺料时重新解析所有盒袋。 */
    public static boolean exchange(EntityMaid maid, ResourceHandler<ItemVariant> inv, Predicate<ItemStack> filter,
                                   ItemStack result, boolean simulate) {
        return !exchangeOne(maid, inv, filter, result, simulate).isEmpty();
    }

    /** 成功时交给工作动作的是刚使用的容器，不能再放回库存。 */
    public static ItemStack exchangeOne(EntityMaid maid, ResourceHandler<ItemVariant> inv, Predicate<ItemStack> filter,
                                        ItemStack result, boolean simulate) {
        return exchangeSample(maid, inv, peek(maid, inv, filter), result, simulate);
    }

    public static ItemStack exchangeOne(EntityMaid maid, ResourceHandler<ItemVariant> inv, Item item,
                                        ItemStack result, boolean simulate) {
        return exchangeSample(maid, inv, peekItem(maid, inv, item), result, simulate);
    }

    private static ItemStack exchangeSample(EntityMaid maid, ResourceHandler<ItemVariant> inv, ItemStack sample,
                                            ItemStack result, boolean simulate) {
        if (sample.isEmpty()) return ItemStack.EMPTY;
        try (var tx = Transaction.openOuter()) {
            var held = exact(maid, inv, sample, 1, tx);
            if (held.isEmpty() || !store(maid, inv, result, false, tx).isEmpty()) return ItemStack.EMPTY;
            if (!simulate) tx.commit();
            return held;
        }
    }

    /** 只修改命中的不可变模板。盒子保留空位，收纳袋移除空栈并保持其他物品的先后顺序。 */
    private static int remove(ItemStack carrier, ItemStack sample, int requested) {
        int remaining = requested;
        if (box(carrier)) {
            var slots = ItemContainerContentsUtil.copySlots(contents(carrier));
            for (int i = 0; i < slots.size() && remaining > 0; i++) {
                var entry = slots.get(i).orElse(null);
                if (entry == null || !matches(entry, sample)) continue;
                int n = Math.min(remaining, entry.count());
                slots.set(i, n == entry.count() ? Optional.empty() : Optional.of(entry.withCount(entry.count() - n)));
                remaining -= n;
            }
            if (remaining < requested) carrier.set(DataComponents.CONTAINER, ItemContainerContentsUtil.fromSlots(slots));
        } else {
            var entries = carrier.get(DataComponents.BUNDLE_CONTENTS).items();
            var kept = new ArrayList<ItemStackTemplate>(entries.size());
            for (var entry : entries) {
                if (remaining == 0 || !matches(entry, sample)) {
                    kept.add(entry);
                    continue;
                }
                int n = Math.min(remaining, entry.count());
                if (n < entry.count()) kept.add(entry.withCount(entry.count() - n));
                remaining -= n;
            }
            if (remaining < requested) carrier.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.copyOf(kept)));
        }
        return requested - remaining;
    }

    static boolean replace(EntityMaid maid, int slot, ItemStack before, ItemStack after, TransactionContext parent) {
        var bag = maid.getAvailableBackpackInv();
        try (var tx = Transaction.openNested(parent)) {
            if (bag.extract(slot, ItemVariant.of(before), 1, tx) != 1 || bag.insert(slot, ItemVariant.of(after), 1, tx) != 1) return false;
            tx.commit();
            return true;
        }
    }

    /** 只从盒、袋扣除同一组件的物品，数量不足由调用者的事务整体撤销。 */
    static int withdraw(EntityMaid maid, ItemStack sample, int amount, TransactionContext tx) {
        if (!safe(sample) || !active(maid)) return 0;
        var bag = maid.getAvailableBackpackInv();
        int remaining = amount;
        for (int i = 0; i < bag.size() && remaining > 0; i++) {
            if (bag.getAmountAsInt(i) != 1) continue;
            var container = ItemUtil.getStack(bag, i);
            if (!carrier(container) || !contains(container, sample)) continue;
            var updated = container.copy();
            int taken = remove(updated, sample, remaining);
            if (taken > 0 && replace(maid, i, container, updated, tx)) remaining -= taken;
        }
        return amount - remaining;
    }

    public static ItemStack extract(EntityMaid maid, ResourceHandler<ItemVariant> inv, Predicate<ItemStack> filter,
                                    int count, TransactionContext parent) {
        if (count <= 0) return ItemStack.EMPTY;
        if (count == 1) return exact(maid, inv, peek(maid, inv, filter), 1, parent);
        // 一次交互只能拿一叠。不同名称、耐久、饮品等组件的材料不得拼成一叠。
        var totals = new LinkedHashMap<ItemVariant, Integer>();
        Predicate<ItemStack> enough = stack -> stack.getMaxStackSize() >= count && filter.test(stack)
                && totals.merge(ItemVariant.of(stack), stack.getCount(), Integer::sum) >= count;
        for (int i = 0; i < inv.size(); i++) {
            var stack = ItemUtil.getStack(inv, i);
            if (!stack.isEmpty() && enough.test(stack)) return exact(maid, inv, stack, count, parent);
        }
        if (!active(maid)) return ItemStack.EMPTY;
        var stock = maid.getBackpackManager().automation().stock.read(maid);
        return exact(maid, inv, find(stock, null, null, enough), count, parent);
    }

    public static ItemStack exact(EntityMaid maid, ResourceHandler<ItemVariant> inv, ItemStack sample,
                                  int count, TransactionContext parent) {
        if (sample.isEmpty() || count <= 0 || count > sample.getMaxStackSize()) return ItemStack.EMPTY;
        try (var tx = Transaction.openNested(parent)) {
            int left = count - (int) inv.extract(ItemVariant.of(sample), count, tx);
            if (left > 0 && withdraw(maid, sample, left, tx) != left) return ItemStack.EMPTY;
            tx.commit();
            return sample.copyWithCount(count);
        }
    }

    static boolean contains(ItemStack carrier, ItemStack stack) {
        if (box(carrier)) {
            var contents = contents(carrier);
            int size = ItemContainerContentsUtil.getSlots(contents);
            for (int i = 0; i < size; i++) {
                var unit = ItemContainerContentsUtil.getTemplateInSlot(contents, i);
                if (unit != null && matches(unit, stack)) return true;
            }
        } else {
            for (var unit : carrier.get(DataComponents.BUNDLE_CONTENTS).items()) {
                if (matches(unit, stack)) return true;
            }
        }
        return false;
    }

    private static boolean matches(ItemStackTemplate unit, ItemStack stack) {
        return unit.item().value() == stack.getItem() && unit.components().equals(stack.getComponentsPatch());
    }

    private static boolean hasSpace(ItemContainerContents contents, ItemStack stack) {
        if (ItemContainerContentsUtil.getSlots(contents) < 27) return true;
        int max = stack.getMaxStackSize();
        for (int i = 0; i < 27; i++) {
            var unit = ItemContainerContentsUtil.getTemplateInSlot(contents, i);
            if (unit == null || unit.count() < max && matches(unit, stack)) return true;
        }
        return false;
    }

    /** 输入是工作副本。与源物品组件相同的格子优先，单格和收纳袋重量遵守原版限制。 */
    static int insert(ItemStack carrier, ItemStack stack) {
        if (box(carrier)) {
            var stored = contents(carrier);
            if (!hasSpace(stored, stack)) return 0;
            var slots = ItemContainerContentsUtil.copySlots(stored);
            int before = stack.getCount();
            int max = stack.getMaxStackSize();
            for (int i = 0; i < slots.size() && !stack.isEmpty(); i++) {
                var target = slots.get(i).orElse(null);
                if (target == null || target.count() >= max || !matches(target, stack)) continue;
                int n = Math.min(stack.getCount(), max - target.count());
                slots.set(i, Optional.of(target.withCount(target.count() + n)));
                stack.shrink(n);
            }
            for (int i = 0; i < 27 && !stack.isEmpty(); i++) {
                if (i < slots.size() && slots.get(i).isPresent()) continue;
                var add = Optional.of(ItemStackTemplate.fromNonEmptyStack(stack.split(max)));
                if (i < slots.size()) slots.set(i, add);
                else slots.add(add);
            }
            if (before > stack.getCount()) carrier.set(DataComponents.CONTAINER, ItemContainerContentsUtil.fromSlots(slots));
            return before - stack.getCount();
        }
        if (!BundleContents.canItemBeInBundle(stack)) return 0;
        var bundle = new BundleContents.Mutable(carrier.get(DataComponents.BUNDLE_CONTENTS));
        int inserted = bundle.tryInsert(stack);
        if (inserted > 0) carrier.set(DataComponents.BUNDLE_CONTENTS, bundle.toImmutable());
        return inserted;
    }

    /** 只给工作产物主动开新格，普通库存整理仍要求盒内已有同类样品。 */
    public static ItemStack store(EntityMaid maid, ResourceHandler<ItemVariant> inv, ItemStack stack,
                                  boolean simulate, TransactionContext parent) {
        if (stack.isEmpty()) return ItemStack.EMPTY;
        if (!active(maid) || !safe(stack)) return ItemsUtil.insertItemStacked(inv, stack, simulate, parent);
        return deposit(maid, inv, stack, simulate, parent);
    }

    public static ItemStack storeOverflow(EntityMaid maid, ItemStack stack, boolean simulate, TransactionContext parent) {
        if (!active(maid) || !safe(stack)) return stack;
        return deposit(maid, null, stack, simulate, parent);
    }

    private static ItemStack deposit(EntityMaid maid, ResourceHandler<ItemVariant> inv, ItemStack stack,
                                     boolean simulate, TransactionContext parent) {
        var bag = maid.getAvailableBackpackInv();
        try (var tx = Transaction.openNested(parent)) {
            var left = stack;
            for (int pass = 0; pass < 2 && !left.isEmpty(); pass++) {
                for (int i = 0; i < bag.size() && !left.isEmpty(); i++) {
                    if (bag.getAmountAsInt(i) != 1) continue;
                    var container = ItemUtil.getStack(bag, i);
                    if (!carrier(container) || contains(container, left) != (pass == 0)) continue;
                    var updated = container.copy();
                    int n = insert(updated, left.copy());
                    if (n > 0 && replace(maid, i, container, updated, tx)) left = left.copyWithCount(left.getCount() - n);
                }
            }
            if (inv != null) left = ItemsUtil.insertItemStacked(inv, left, false, tx);
            if (!simulate) tx.commit();
            return left;
        }
    }

    public static void give(EntityMaid maid, ItemStack stack) {
        var left = store(maid, maid.getAvailableInv(false), stack, false, null);
        if (!left.isEmpty() && maid.level() instanceof ServerLevel level) maid.spawnAtLocation(level, left);
    }

    /** 保留拾取事件、物主与延迟等检查，只改变本次工作产物的目标库存。 */
    public static boolean collect(EntityMaid maid, ItemEntity drop) {
        return maid.getItemManager().pickupItem(drop, false, true);
    }
}
