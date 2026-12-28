package com.github.tartaricacid.touhoulittlemaid.migration;

import cn.sh1rocu.touhoulittlemaid.mixin.accessor.TagValueInputAccessor;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;

import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.ATTACHMENTS;
import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.NS;

/** 在 Fabric 读取数值前隔离会被强制取整、溢出或被忽略的玩家附件。仅处理本模组拥有的键。 */
public final class LegacyPlayerData {
    private static final String HELD = NS + "held_player_data";
    private static final String[] FIELDS = {NS + "power", NS + "maid_num", NS + "chat_tokens", NS + "power_limit"};

    private LegacyPlayerData() {}

    static boolean valid(String key, Tag value) {
        if (key.equals(NS + "power_limit")) {
            return value instanceof NumericTag limit && Float.isFinite(limit.floatValue())
                    && limit.floatValue() >= Float.MIN_NORMAL;
        }
        if (!(value instanceof CompoundTag row)) return false;
        if (key.equals(NS + "power")) {
            float power = row.getFloatOr("power", Float.NaN);
            return Float.isFinite(power) && power >= 0;
        }
        return LegacyRecord.integer(row.get("num"), 0, Integer.MAX_VALUE);
    }

    static boolean valid(CompoundTag fields) {
        for (var key : FIELDS) {
            var value = fields.get(key);
            if (value != null && !valid(key, value)) return false;
        }
        return !fields.contains(HELD) || fields.get(HELD) instanceof CompoundTag;
    }

    private static CompoundTag shallow(CompoundTag source) {
        var result = new CompoundTag();
        source.entrySet().forEach(entry -> result.put(entry.getKey(), entry.getValue()));
        return result;
    }

    public static ValueInput protect(ServerPlayer player, ValueInput input) {
        if (!(input instanceof TagValueInputAccessor access)) return input;
        var source = access.tlm$readOnlyTag();
        if (!(source.get(ATTACHMENTS) instanceof CompoundTag fields) || valid(fields)) return input;
        var changed = shallow(fields);
        var saved = new CompoundTag();
        if (fields.contains(HELD)) saved.put("Previous", fields.get(HELD));
        for (var key : FIELDS) {
            var value = fields.get(key);
            if (value != null && !valid(key, value)) {
                saved.put(key, value);
                changed.remove(key);
            }
        }
        HeldWriteData.preserve(changed, InitDataAttachment.HELD_PLAYER_DATA.identifier().toString(), saved);
        var copy = shallow(source);
        copy.put(ATTACHMENTS, changed);
        TouhouLittleMaid.LOGGER.warn("Liequan preserved invalid player attachments for {} for offline review",
                player.getUUID());
        return TagValueInput.create(access.tlm$reporter(), input.lookup(), copy);
    }
}
