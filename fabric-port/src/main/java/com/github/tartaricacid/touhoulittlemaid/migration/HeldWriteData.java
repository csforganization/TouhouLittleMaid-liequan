package com.github.tartaricacid.touhoulittlemaid.migration;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.EndTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.IdentityHashMap;

/** 仅在写出失败且无法直接保存原件时使用。避免把触发失败的超长键值或循环引用再次交回 NBT。 */
final class HeldWriteData {
    private final IdentityHashMap<Tag, Boolean> parents = new IdentityHashMap<>();
    private int remaining = 1 << 20;
    private boolean incomplete;

    // 对可独立写回的深层数据保留完整二进制原件，不让外层包装突破原版 512 层限制。
    static boolean compress(CompoundTag backup, CompoundTag raw) {
        if (!LegacyRecord.writable(raw)) return false;
        try {
            var bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(raw, bytes);
            backup.putByteArray("LiequanRawNbtGzip", bytes.toByteArray());
            return true;
        } catch (IOException | RuntimeException | StackOverflowError failure) {
            LegacyEncounter.failed(raw, failure);
            return false;
        }
    }

    static void preserve(CompoundTag held, String field, CompoundTag draft) {
        if (LegacyRecord.bounded(draft)) {
            held.put(field, draft);
            return;
        }
        if (!LegacyRecord.nestable(draft)) {
            var backup = new CompoundTag();
            if (compress(backup, draft)) {
                held.put(field, backup);
                return;
            }
        }
        var recovery = new HeldWriteData();
        held.put(field, recovery.save(draft, 0));
        if (recovery.incomplete) held.putBoolean(field + "Incomplete", true);
    }

    // 每段最多 16,384 个 UTF-16 代码单元。按顺序拼接即可无损取回，包括原文中的空字符。
    private static ListTag split(String value) {
        var parts = new ListTag();
        for (int i = 0; i < value.length();) {
            int end = i + Math.min(16384, value.length() - i);
            parts.add(StringTag.valueOf(value.substring(i, end)));
            i = end;
        }
        return parts;
    }

    private Tag save(Tag tag, int depth) {
        if (depth > 256 || --remaining < 0 || tag == null || tag instanceof EndTag || parents.containsKey(tag)) {
            incomplete = true;
            var skipped = new CompoundTag();
            skipped.putBoolean("LiequanUnreadable", true);
            return skipped;
        }
        if (tag instanceof StringTag text && !LegacyRecord.fitsNbt(text.value())) {
            var wrapped = new CompoundTag();
            wrapped.put("LiequanTextParts", split(text.value()));
            return wrapped;
        }
        if (tag instanceof CompoundTag fields) {
            parents.put(tag, true);
            var copy = new CompoundTag();
            int index = 0;
            for (var entry : fields.entrySet()) {
                String key = entry.getKey();
                var value = save(entry.getValue(), depth + 1);
                if (LegacyRecord.fitsNbt(key)) {
                    copy.put(key, value);
                } else {
                    var wrapped = new CompoundTag();
                    wrapped.put("KeyParts", split(key));
                    wrapped.put("Value", value);
                    String name;
                    do {
                        name = "LiequanLongKey" + index++;
                    } while (fields.contains(name));
                    copy.put(name, wrapped);
                }
                if (remaining < 0) break;
            }
            parents.remove(tag);
            return copy;
        }
        if (tag instanceof ListTag rows) {
            parents.put(tag, true);
            var copy = new ListTag();
            for (var row : rows) {
                copy.add(save(row, depth + 1));
                if (remaining < 0) break;
            }
            parents.remove(tag);
            return copy;
        }
        return tag;
    }
}
