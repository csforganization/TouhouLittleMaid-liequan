package com.github.tartaricacid.touhoulittlemaid.migration;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;

import java.util.BitSet;
import java.util.HashMap;

import static cn.sh1rocu.touhoulittlemaid.util.transfer.StacksResourceHandler.VALUE_IO_KEY;

/** ItemStackWithSlot 逐条解码无法发现两件实物占同一格。仅在读存档的具体库存入口核对槽号。 */
public final class LegacySlots {
    private LegacySlots() {}

    // 常规箱子和背包仅检查槽号，不复制、不递归查看物品，也不为每个正常列表分配集合。
    private static boolean ambiguous(ListTag rows, int size) {
        long used = 0;
        for (var row : rows) {
            if (!(row instanceof CompoundTag stack)) continue;
            int slot = LegacyStack.slot(stack);
            if (slot < 0 || slot >= size || slot >= Long.SIZE || (used & 1L << slot) != 0) return true;
            used |= 1L << slot;
        }
        return false;
    }

    /** 返回值只供紧接着读取指定物品列表。其他字段和原始 NBT 不变。 */
    public static ValueInput forList(ValueInput input, String key, int capacity) {
        var source = LegacyRecord.source(input);
        if (capacity < 1 || source == null) return input;
        var stored = source.get(key);
        if (!(stored instanceof ListTag rows)) return malformed(input, key, stored);
        if (rows.isEmpty()) return input;
        int size = Math.min(256, capacity);
        if (!ambiguous(rows, size)) return input;

        var occupied = new BitSet(size);
        var repeated = new BitSet(size);
        var carriers = new BitSet(size);
        var orphaned = new BitSet();
        for (int index = 0; index < rows.size(); index++) {
            if (!(rows.get(index) instanceof CompoundTag stack)) continue;
            int slot = LegacyStack.slot(stack);
            boolean related = LegacyStack.related(stack);
            if (slot < 0 && !related) {
                // 原版会把部分超长数字截成 byte，不能让它覆盖该位置的有效载体。
                slot = Byte.toUnsignedInt(stack.getByteOr("Slot", (byte) 0));
            }
            if (slot < 0 || slot >= size) {
                if (related) orphaned.set(index);
                continue;
            }
            if (occupied.get(slot)) repeated.set(slot);
            occupied.set(slot);
            if (related) carriers.set(slot);
        }
        repeated.and(carriers);
        if (repeated.isEmpty() && orphaned.isEmpty()) return input;

        // 越界原件优先占一个空位。满箱才使用已有冲突格或末格，连同该格原件一起封存。
        int spare = occupied.nextClearBit(0);
        if (spare >= size) spare = repeated.isEmpty() ? size - 1 : repeated.nextSetBit(0);
        if (!orphaned.isEmpty()) repeated.set(spare);
        var groups = new HashMap<Integer, ListTag>();
        var kept = new ListTag();
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            int slot = -1;
            if (orphaned.get(index)) {
                slot = spare;
            } else if (row instanceof CompoundTag stack) {
                slot = LegacyStack.slot(stack);
                if (slot < 0) slot = Byte.toUnsignedInt(stack.getByteOr("Slot", (byte) 0));
            }
            if (slot < 0 || !repeated.get(slot)) {
                kept.add(row);
                continue;
            }
            groups.computeIfAbsent(slot, ignored -> new ListTag()).add(record(index, row));
        }
        groups.forEach((slot, records) -> kept.add(conflict(key, capacity, slot, records)));
        return replacement(input, key, kept);
    }

    // stacks 以列表下标而非 Slot 定位。容量内的正常列表只需判断长度，缩容后才检查尾部。
    public static ValueInput forPositional(ValueInput input, String key, int capacity) {
        var source = LegacyRecord.source(input);
        if (capacity < 1 || source == null) return input;
        var stored = source.get(key);
        if (!(stored instanceof ListTag rows)) return malformed(input, key, stored);
        if (rows.size() <= capacity) return input;
        int index = capacity;
        while (index < rows.size()) {
            if (rows.get(index) instanceof CompoundTag item && LegacyStack.related(item)) break;
            index++;
        }
        if (index == rows.size()) return input;

        var kept = new ListTag();
        int spare = -1;
        for (int i = 0; i < capacity; i++) {
            var row = rows.get(i);
            if (spare < 0 && row instanceof CompoundTag item && item.isEmpty()) spare = i;
            kept.add(row);
        }
        var records = new ListTag();
        if (spare < 0) {
            spare = capacity - 1;
            records.add(record(spare, rows.get(spare)));
        }
        for (int i = capacity; i < rows.size(); i++) records.add(record(i, rows.get(i)));
        kept.set(spare, conflict(key, capacity, -1, records));
        return replacement(input, key, kept);
    }

    private static ValueInput malformed(ValueInput input, String key, Tag stored) {
        if (!(stored instanceof CompoundTag item) || !LegacyStack.related(item)) return input;
        return malformed(input, key, item, key, 0);
    }

    /** 祭坛、神龛和野餐垫的库存都有固定的子表。重读空字段时也必须覆盖原来的槽位。 */
    public static ValueInput blockStorage(ValueInput input, String key) {
        var source = LegacyRecord.source(input);
        var stored = source == null ? null : source.get(key);
        if (stored == null || stored instanceof CompoundTag table
                && (table.isEmpty() || table.get(VALUE_IO_KEY) instanceof ListTag)) {
            return input.childOrEmpty(key);
        }
        return malformed(input, key, stored, VALUE_IO_KEY, -1);
    }

    private static ValueInput malformed(ValueInput input, String key, Tag stored, String list, int slot) {
        var fields = new CompoundTag();
        fields.put(key, stored);
        var backup = new CompoundTag();
        backup.put("LiequanMalformedInventory", fields);
        var kept = new ListTag();
        kept.add(LegacyStack.sealedRow(slot, backup));
        return replacement(input, list, kept);
    }

    private static CompoundTag record(int index, Tag row) {
        var entry = new CompoundTag();
        entry.putInt("Index", index);
        entry.put("Stack", row);
        return entry;
    }

    private static CompoundTag conflict(String key, int capacity, int slot, ListTag records) {
        var group = new CompoundTag();
        group.putString("Inventory", key);
        group.putInt("Capacity", capacity);
        group.put("Records", records);
        var backup = new CompoundTag();
        backup.put("LiequanSlotConflict", group);
        return LegacyStack.sealedRow(slot, backup);
    }

    private static ValueInput replacement(ValueInput input, String key, ListTag kept) {
        var replacement = new CompoundTag();
        replacement.put(key, kept);
        LegacyEncounter.failed(replacement, new IllegalArgumentException("Ambiguous carrier slots"));
        return TagValueInput.create(ProblemReporter.DISCARDING, input.lookup(), replacement);
    }
}
