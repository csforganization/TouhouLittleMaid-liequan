package com.github.tartaricacid.touhoulittlemaid.migration;

import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueOutput;

import javax.annotation.Nullable;

/** 只保留受影响的字段，读回后不重复嵌套。方块或实体的其余内容继续由各自的正常读写逻辑管理。 */
public final class HeldFields {
    public static final String ENTITY = "LiequanHeldEntityData";

    private HeldFields() {}

    @Nullable
    public static CompoundTag read(@Nullable CompoundTag data, String field) {
        if (data == null || !data.contains(field)) return null;
        var raw = data.get(field);
        if (raw instanceof CompoundTag previous) return copy(previous);
        var original = new CompoundTag();
        original.put("Original", raw);
        return copy(original);
    }

    @Nullable
    public static CompoundTag keep(@Nullable CompoundTag held, CompoundTag data, String... keys) {
        var original = new CompoundTag();
        for (var key : keys) {
            if (data.contains(key) && (held == null || !held.contains(key))) original.put(key, data.get(key));
        }
        if (original.isEmpty()) return held;
        var fields = copy(original);
        LegacyEncounter.failed(data, new IllegalArgumentException("Invalid persisted fields"));
        if (held == null) return fields;
        for (var entry : fields.entrySet()) {
            // 同一个方块可能分几次发现不同的损坏字段。深层原件压缩后共用一个标记名，不能互相覆盖。
            String key = entry.getKey();
            for (int i = 1; held.contains(key) && !entry.getValue().equals(held.get(key)); i++) {
                key = entry.getKey() + i;
            }
            held.put(key, entry.getValue());
        }
        return held;
    }

    public static void saveEntity(ValueOutput output, @Nullable CompoundTag held) {
        if (held != null) output.store(ENTITY, CompoundTag.CODEC, held);
    }

    public static void saveItem(ItemStack stack, @Nullable CompoundTag held) {
        if (held == null) return;
        var saved = stack.get(InitDataComponent.STORAGE_DATA_TAG);
        var data = saved == null ? new CompoundTag() : saved.copy();
        data.put(LegacyRecord.HELD_BLOCK, held.copy());
        stack.set(InitDataComponent.STORAGE_DATA_TAG, data);
    }

    public static @Nullable CompoundTag fromItem(ItemStack stack) {
        return read(stack.get(InitDataComponent.STORAGE_DATA_TAG), LegacyRecord.HELD_BLOCK);
    }

    /** 仅在故障分支调用。原件独立于读档器和掉落物，异常的超长文本沿用写盘保护。 */
    private static CompoundTag copy(CompoundTag data) {
        if (LegacyRecord.bounded(data)) return data.copy();
        var wrapper = new CompoundTag();
        HeldWriteData.preserve(wrapper, "Original", data);
        var copy = wrapper.getCompoundOrEmpty("Original");
        if (wrapper.contains("OriginalIncomplete")) copy.putBoolean("LiequanIncomplete", true);
        return copy.copy();
    }
}
