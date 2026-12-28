package com.github.tartaricacid.touhoulittlemaid.world.data;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Util;

import javax.annotation.Nullable;
import java.util.*;

/** 运行时按行保留损坏数据，可选全量预检使用相同的读法，但不允许出现任何残缺记录。 */
final class MaidIndexCodec implements Codec<MaidWorldData> {
    private static final String LIVING = "MaidInfos";
    private static final String GRAVES = "MaidTombstones";
    private static final String OVERFLOW = "LiequanUnparsedIndex";
    private static final String ROOT = "LiequanUnparsedRoot";

    // 只有损坏的条目才额外保留 NBT，不复制正常玩家和墓碑的整张表。
    static final class Retained {
        private final List<Fragment> fragments = new ArrayList<>();
        private final Set<UUID> reserved = new HashSet<>();

        private record Fragment(String section, @Nullable String key, int index, Tag value) {}

        boolean contains(UUID id) {
            return reserved.contains(id);
        }

        private void keep(String section, @Nullable String key, int index, Tag value) {
            fragments.add(new Fragment(section, key, index, LegacyRecord.retainIndex(value)));
            if (LIVING.equals(section)) reserve(value);
        }

        private void reserve(Tag value) {
            if (value instanceof ListTag rows) {
                for (var row : rows) if (row instanceof CompoundTag) reserve(row);
            } else if (value instanceof CompoundTag row) {
                var id = LegacyRecord.uuid(row, "MaidId");
                if (id != null) reserved.add(id);
            }
        }

        private void merge(CompoundTag output) {
            // 可单独辨认的行回到原主人列表。表或整个主人组的类型错误时另存原值，避免占用有效键。
            var overflow = new ListTag();
            for (int i = 0; i < fragments.size();) {
                var part = fragments.get(i++);
                if (part.section.equals(OVERFLOW)) {
                    overflow.add(part.value.copy());
                    continue;
                }
                var group = output.getCompoundOrEmpty(part.section);
                if (part.key != null && part.index >= 0) {
                    // 同一主人下的坏行在读入时已经按原槽号排列。顺序合并，避免大量头部插入反复搬移正常行。
                    var valid = group.getListOrEmpty(part.key);
                    var list = new ListTag();
                    int offset = 0;
                    var entry = part;
                    while (true) {
                        while (offset < valid.size() && list.size() < entry.index) list.add(valid.get(offset++));
                        list.add(entry.value.copy());
                        if (i == fragments.size()) break;
                        entry = fragments.get(i);
                        if (entry.index < 0 || !part.section.equals(entry.section) || !part.key.equals(entry.key)) break;
                        i++;
                    }
                    while (offset < valid.size()) list.add(valid.get(offset++));
                    group.put(part.key, list);
                } else if (part.key != null && !group.contains(part.key)) {
                    group.put(part.key, part.value.copy());
                } else {
                    var row = new CompoundTag();
                    if (part.key == null) {
                        row.put(part.section, part.value.copy());
                    } else {
                        var owner = new CompoundTag();
                        owner.put(part.key, part.value.copy());
                        row.put(part.section, owner);
                    }
                    overflow.add(row);
                }
            }
            if (!overflow.isEmpty()) output.put(OVERFLOW, overflow);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> DataResult<Pair<MaidWorldData, T>> decode(DynamicOps<T> ops, T input) {
        if (!(input instanceof Tag raw)) return MaidWorldData.CODEC.decode(ops, input);
        DynamicOps<Tag> nbt = (DynamicOps<Tag>) ops;
        var living = new HashMap<UUID, List<MaidInfo>>();
        var graves = new HashMap<UUID, List<MaidInfo>>();
        var retained = new Retained();
        boolean dirty = false;
        if (raw instanceof CompoundTag root && (root.contains(LIVING) || root.contains(GRAVES))) {
            read(nbt, root, living, graves, retained);
            dirty = root.getBooleanOr("dirty", false);
            if (root.get(OVERFLOW) instanceof ListTag extras) {
                for (var extra : extras) {
                    if (extra instanceof CompoundTag part && (part.contains(LIVING) || part.contains(GRAVES))) {
                        read(nbt, part, living, graves, retained);
                    } else {
                        retained.keep(OVERFLOW, null, -1, extra);
                    }
                }
            } else if (root.contains(OVERFLOW)) {
                retained.keep(OVERFLOW, null, -1, root.get(OVERFLOW));
            }
        } else {
            retained.keep(ROOT, null, -1, raw);
        }
        var result = new MaidWorldData(living, graves, dirty);
        if (!retained.fragments.isEmpty()) {
            result.retained = retained;
            TouhouLittleMaid.LOGGER.warn("Liequan kept {} unreadable location index entries, reserved {} maid IDs",
                    retained.fragments.size(), retained.reserved.size());
        }
        return DataResult.success(Pair.of(result, ops.empty()));
    }

    private static void read(DynamicOps<Tag> ops, CompoundTag root, Map<UUID, List<MaidInfo>> living,
                             Map<UUID, List<MaidInfo>> graves, Retained retained) {
        readGroup(ops, root, LIVING, MaidInfo.MAID_INFO_CODEC, living, retained);
        readGroup(ops, root, GRAVES, MaidInfo.TOMBS_STONE_CODEC, graves, retained);
    }

    private static void readGroup(DynamicOps<Tag> ops, CompoundTag root, String section, Codec<MaidInfo> codec,
                                  Map<UUID, List<MaidInfo>> table, Retained retained) {
        if (!root.contains(section)) return;
        if (!(root.get(section) instanceof CompoundTag owners)) {
            retained.keep(section, null, -1, root.get(section));
            return;
        }
        for (var entry : owners.entrySet()) {
            String key = entry.getKey();
            UUID owner = null;
            try {
                if (key.length() == 36) owner = UUID.fromString(key);
            } catch (IllegalArgumentException ignored) {
                // 保留原键，不能把一个无法识别的主人归给其他玩家。
            }
            if (owner == null || owner.equals(Util.NIL_UUID) || !(entry.getValue() instanceof ListTag rows)) {
                retained.keep(section, key, -1, entry.getValue());
                continue;
            }
            var output = table.computeIfAbsent(owner, unused -> new ArrayList<>());
            for (int i = 0; i < rows.size(); i++) {
                var raw = rows.get(i);
                var info = safeRow(ops, codec, owner, raw);
                if (info == null) retained.keep(section, key, i, raw);
                else output.add(info);
            }
        }
    }

    @Nullable
    private static MaidInfo safeRow(DynamicOps<Tag> ops, Codec<MaidInfo> codec, UUID owner, Tag raw) {
        if (!(raw instanceof CompoundTag row) || !LegacyRecord.indexRow(row, "ChunkPos")) return null;
        try {
            var info = codec.parse(ops, row).result().orElse(null);
            return info != null && owner.equals(info.ownerId()) && !info.entityId().equals(Util.NIL_UUID)
                    && info.maidId().filter(Util.NIL_UUID::equals).isEmpty()
                    && LegacyRecord.safeText(info.name().getString(32768)) ? info : null;
        } catch (RuntimeException | LinkageError | StackOverflowError failed) {
            return null;
        }
    }

    @Override
    public <T> DataResult<T> encode(MaidWorldData value, DynamicOps<T> ops, T prefix) {
        var encoded = MaidWorldData.CODEC.encode(value, ops, prefix);
        if (value.retained == null) return encoded;
        return encoded.map(result -> {
            if (result instanceof CompoundTag tag) value.retained.merge(tag);
            return result;
        });
    }
}
