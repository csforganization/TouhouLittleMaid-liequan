package com.github.tartaricacid.touhoulittlemaid.migration;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.mojang.serialization.DynamicOps;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.NS;

/** 持久化编解码器能读出的值未必可以同步或安全交给物品使用。只在读实物时检查。 */
final class LegacyComponents {
    private LegacyComponents() {}

    static boolean valid(CompoundTag parts, DynamicOps<?> ops) {
        for (var entry : parts.entrySet()) {
            var field = entry.getKey();
            if (!field.startsWith(NS)) continue;
            var value = entry.getValue();
            boolean valid = switch (field) {
                case NS + "model_id", NS + "kappa_compass_dimension" ->
                        value instanceof StringTag text && LegacyRecord.validId(text.value());
                case NS + "sakuya_bell_tip" -> value instanceof StringTag text && LegacyRecord.safeText(text.value());
                case NS + "mounted_height" -> value instanceof NumericTag n && Float.isFinite(n.floatValue());
                case NS + "is_no_gravity", NS + "tameable_can_ride", NS + "item_filter_mode", NS + "item_io_mode" ->
                        LegacyRecord.integer(value, 0, 1);
                case NS + "init_maid_owner", NS + "sakuya_bell_uuid" -> LegacyRecord.uuid(parts, field) != null;
                case NS + "binding_pos" -> LegacyRecord.validPoint(value);
                case NS + "binding_access" -> value instanceof CompoundTag access
                        && LegacyRecord.validId(access.getStringOr("dimension", "")) && LegacyRecord.uuid(access, "owner") != null;
                case NS + "track_info", NS + "sakuya_bell_show" -> value instanceof CompoundTag track
                        && LegacyRecord.validId(track.getStringOr("dimension", "")) && LegacyRecord.validPoint(track.get("position"));
                case NS + "kappa_compass_activity_pos" -> value instanceof CompoundTag points && compass(points);
                case NS + "slot_config_data" -> slots(value);
                case NS + "storage_data" -> value instanceof CompoundTag data && storage(data);
                case NS + "tanks" -> value instanceof CompoundTag data && LegacyRecord.networkable(data) && fluid(data, ops);
                default -> true; // 其余由各自的持久化编解码器检查，女仆资料另有大件同步保护。
            };
            if (!valid) return false;
        }
        return true;
    }

    private static boolean storage(CompoundTag data) {
        if (!data.contains(LegacyRecord.HELD_BLOCK)) return activeStorage(data);
        var active = new CompoundTag();
        for (var field : data.entrySet()) {
            if (!field.getKey().equals(LegacyRecord.HELD_BLOCK)) active.put(field.getKey(), field.getValue());
        }
        return activeStorage(active);
    }

    private static boolean activeStorage(CompoundTag data) {
        return data.get("InfoList") instanceof ListTag ? LegacyRecord.switcherData(data) : LegacyRecord.networkable(data);
    }

    private static boolean slots(Tag tag) {
        if (tag instanceof ByteArrayTag bytes && bytes.size() <= 4096) {
            for (var flag : bytes.getAsByteArray()) if (flag != 0 && flag != 1) return false;
            return true;
        }
        if (!(tag instanceof ListTag list) || list.size() > 4096) return false;
        for (var flag : list) if (!LegacyRecord.integer(flag, 0, 1)) return false;
        return true;
    }

    private static boolean compass(CompoundTag points) {
        if (!LegacyRecord.networkable(points)) return false;
        for (var entry : points.entrySet()) {
            if (!LegacyRecord.safeText(entry.getKey()) || !LegacyRecord.validPoint(entry.getValue())) return false;
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    static boolean fluid(CompoundTag data, DynamicOps<?> ops) {
        if (data.isEmpty()) return true;
        if (!LegacyRecord.integer(data.get("amount"), 0, TankBackpackData.CAPACITY)) return false;
        if (data.getLongOr("amount", 0) == 0) return true;
        var variant = data.get("variant");
        return variant != null && FluidVariant.CODEC.parse((DynamicOps<Tag>) ops, variant).result()
                .filter(v -> !v.isBlank()).isPresent();
    }
}
