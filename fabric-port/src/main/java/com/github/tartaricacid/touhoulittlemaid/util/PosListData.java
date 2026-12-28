package com.github.tartaricacid.touhoulittlemaid.util;

import cn.sh1rocu.touhoulittlemaid.util.neoforge.ValueIOSerializable;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.google.common.collect.Lists;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.HashSet;
import java.util.List;

public final class PosListData implements ValueIOSerializable {
    private static final String KEY = "PosListData";
    public static final int MAX_SIZE = 4096;

    private final List<BlockPos> data = Lists.newArrayList();

    @Override
    public void serialize(ValueOutput output) {
        output.store(KEY, BlockPos.CODEC.listOf(), this.data);
    }

    @Override
    public void deserialize(ValueInput input) {
        this.data.clear();
        input.read(KEY, BlockPos.CODEC.listOf(0, MAX_SIZE)).ifPresent(this.data::addAll);
    }

    /** 只读取坐标，不查询区块。旧结构一次保存的所有坐标必须都能读回。 */
    public boolean readPositions(Tag value, int limit) {
        data.clear();
        if (value == null) return true;
        if (!(value instanceof CompoundTag raw) || !(raw.get(KEY) instanceof ListTag rows) || rows.size() > limit) {
            return false;
        }
        if (rows.isEmpty()) return true;
        var unique = new HashSet<BlockPos>();
        for (var row : rows) {
            var point = LegacyRecord.point(row);
            if (point == null || !unique.add(point)) {
                data.clear();
                return false;
            }
            data.add(point);
        }
        return true;
    }

    public List<BlockPos> getData() {
        return this.data;
    }

    public void add(BlockPos pos) {
        this.data.add(pos);
    }
}
