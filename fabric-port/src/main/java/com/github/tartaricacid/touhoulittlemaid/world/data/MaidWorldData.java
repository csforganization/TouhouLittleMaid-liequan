package com.github.tartaricacid.touhoulittlemaid.world.data;

import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;
import java.util.*;
import java.util.function.Function;

public class MaidWorldData extends SavedData {
    private static final Codec<List<MaidInfo>> MAID_INFO_CODEC_LIST = MaidInfo.MAID_INFO_CODEC.listOf().xmap(Lists::newArrayList, Function.identity());
    private static final Codec<List<MaidInfo>> TOMBS_STONE_CODEC_LIST = MaidInfo.TOMBS_STONE_CODEC.listOf().xmap(Lists::newArrayList, Function.identity());

    public static final Codec<MaidWorldData> CODEC = RecordCodecBuilder.create(ins -> ins.group(
            Codec.unboundedMap(UUIDUtil.STRING_CODEC, MAID_INFO_CODEC_LIST).xmap(Maps::newHashMap, Function.identity())
                    .fieldOf("MaidInfos").forGetter(o -> (HashMap<UUID, List<MaidInfo>>) o.infos),
            Codec.unboundedMap(UUIDUtil.STRING_CODEC, TOMBS_STONE_CODEC_LIST).xmap(Maps::newHashMap, Function.identity())
                    .fieldOf("MaidTombstones").forGetter(o -> (HashMap<UUID, List<MaidInfo>>) o.tombstones),
            Codec.BOOL.fieldOf("dirty").forGetter(SavedData::isDirty)
    ).apply(ins, (MaidWorldData::new)));

    private static final Identifier IDENTIFIER = IdentifierUtil.modLoc("world_data");
    private static final SavedDataType<MaidWorldData> TYPE = new SavedDataType<>(IDENTIFIER, MaidWorldData::new, new MaidIndexCodec(), DataFixTypes.ENTITY_CHUNK);
    private final Map<UUID, List<MaidInfo>> infos;
    // 只在内存中建立反向索引，保存格式及按主人排列的顺序保持不变。
    private final Map<UUID, UUID> ownerByMaid = new HashMap<>();
    private final Set<UUID> duplicates = new HashSet<>();
    private long indexVersion;
    private final Map<UUID, List<MaidInfo>> tombstones;

    private MaidWorldData(Map<UUID, List<MaidInfo>> infos, Map<UUID, List<MaidInfo>> tombstones) {
        this.infos = infos;
        this.tombstones = tombstones;
        infos.forEach((owner, rows) -> {
            for (var row : rows) {
                UUID old = ownerByMaid.put(row.entityId(), owner);
                if (old != null && !old.equals(owner)) duplicates.add(row.entityId());
            }
        });
    }

    @Nullable MaidIndexCodec.Retained retained;

    MaidWorldData(Map<UUID, List<MaidInfo>> infos, Map<UUID, List<MaidInfo>> tombstones, boolean dirty) {
        this(infos, tombstones);
        this.setDirty(dirty);
    }

    private MaidWorldData() {
        this(Maps.newHashMap(), Maps.newHashMap());
    }

    public static SavedDataType<@NotNull MaidWorldData> factory() {
        return TYPE;
    }

    /** 全量导入只接受能无损重建的 1.0.24 索引，不得把隔离行当成空行覆盖。 */
    public static Optional<MaidWorldData> original(DynamicOps<Tag> ops, CompoundTag root) {
        if (!(root.get("MaidInfos") instanceof CompoundTag) || !(root.get("MaidTombstones") instanceof CompoundTag)
                || root.getBoolean("dirty").isEmpty() || root.contains("LiequanUnparsedIndex")) return Optional.empty();
        return TYPE.codec().parse(ops, root).result().filter(data -> data.retained == null);
    }

    @Nullable
    public static MaidWorldData get(Level level) {
        if (level instanceof ServerLevel) {
            ServerLevel overWorld = level.getServer().getLevel(Level.OVERWORLD);
            if (overWorld == null) {
                return null;
            }
            SavedDataStorage storage = overWorld.getDataStorage();
            return storage.computeIfAbsent(MaidWorldData.factory());
        }
        return null;
    }

    public void addInfo(MaidInfo info) {
        removeInfo(info.entityId());
        UUID ownerId = info.ownerId();
        List<MaidInfo> maidInfos = this.infos.computeIfAbsent(ownerId, uuid -> Lists.newArrayList());
        maidInfos.add(info);
        ownerByMaid.put(info.entityId(), ownerId);
        indexVersion++;
        this.setDirty();
    }

    //TODO : 这里先简单判null
    public void addInfo(EntityMaid maid) {
        String dimension = maid.level.dimension().identifier().toString();
        BlockPos chunkPos = maid.blockPosition();
        var ownerReference = maid.getOwnerReference();
        if (ownerReference == null) {
            return;
        }
        UUID ownerId = ownerReference.getUUID();
        UUID maidId = maid.getUUID();
        long timestamp = System.currentTimeMillis();
        Component name = maid.getDisplayName();
        this.addInfo(new MaidInfo(dimension, chunkPos, ownerId, maidId, timestamp, name));
    }

    public void removeInfo(EntityMaid maid) {
        removeInfo(maid.getUUID());
    }

    public void removeInfo(UUID maidId) {
        UUID owner = ownerByMaid.remove(maidId);
        if (owner == null) return;
        if (duplicates.remove(maidId)) {
            // 仅跨主人重复的旧记录需要遍历清理，防止召回后残留第二条索引。
            infos.values().removeIf(rows -> {
                rows.removeIf(info -> info.entityId().equals(maidId));
                return rows.isEmpty();
            });
        } else {
            var rows = infos.get(owner);
            rows.removeIf(info -> info.entityId().equals(maidId));
            if (rows.isEmpty()) infos.remove(owner);
        }
        indexVersion++;
        setDirty();
    }

    public long indexVersion() {
        return indexVersion;
    }

    public java.util.stream.Stream<MaidInfo> allMaidInfos() {
        return infos.values().stream().flatMap(Collection::stream);
    }

    public java.util.stream.Stream<MaidInfo> allTombstones() {
        return tombstones.values().stream().flatMap(Collection::stream);
    }

    public boolean uniqueOwner(UUID owner, UUID maidId) {
        return owner.equals(ownerByMaid.get(maidId)) && !duplicates.contains(maidId)
                && (retained == null || !retained.contains(maidId));
    }

    /** 只能在旧记录所在实体区段已完整载入、并且所有维度均无该实体时纠正过时的位置。
     * 调用方先查各维度的 UUID 登记表。这里不申请区块票，也不读区域文件。 */
    public boolean canRetireLocation(ServerLevel level, UUID owner, UUID maidId) {
        if (!containsMaid(maidId)) return true;
        if (!uniqueOwner(owner, maidId)) return false;
        int count = 0;
        for (var row : infos.get(owner)) {
            if (!row.entityId().equals(maidId)) continue;
            if (++count != 1 || !owner.equals(row.ownerId())) return false;
            var key = Identifier.tryParse(row.dimension());
            if (key == null) return false;
            var dimension = level.getServer().getLevel(ResourceKey.create(Registries.DIMENSION, key));
            if (dimension == null || !dimension.entityManager.areEntitiesLoaded(ChunkPos.pack(row.chunkPos()))) return false;
        }
        return count == 1;
    }

    public boolean containsMaid(UUID maidId) {
        return ownerByMaid.containsKey(maidId) || retained != null && retained.contains(maidId);
    }

    @Nullable
    public List<MaidInfo> getInfos(UUID owner) {
        return infos.get(owner);
    }

    @Nullable
    public List<MaidInfo> getPlayerMaidInfos(Player player) {
        return this.infos.get(player.getUUID());
    }

    /** 原服有些墓碑没有索引，有些只有墓碑 UUID。保留找到的原时间戳，重载不追加。 */
    public void encounterTombstone(EntityTombstone tombstone) {
        UUID owner = tombstone.getOwnerId();
        if (owner.equals(net.minecraft.util.Util.NIL_UUID)) return;
        var rows = tombstones.computeIfAbsent(owner, ignored -> Lists.newArrayList());
        var link = Optional.ofNullable(tombstone.maidId());
        var dimension = tombstone.level().dimension().identifier().toString();
        var pos = tombstone.blockPosition();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (!row.entityId().equals(tombstone.getUUID())) continue;
            if (!owner.equals(row.ownerId()) || row.maidId().isPresent() || link.isEmpty()) return;
            rows.set(i, new MaidInfo(dimension, pos, owner, row.entityId(), row.timestamp(), row.name(), link));
            setDirty();
            return;
        }
        addTombstones(new MaidInfo(dimension, pos, owner, tombstone.getUUID(), System.currentTimeMillis(),
                tombstone.getMaidName(), link));
    }

    public void addTombstones(MaidInfo info) {
        UUID ownerId = info.ownerId();
        List<MaidInfo> tombstoneInfos = this.tombstones.computeIfAbsent(ownerId, uuid -> Lists.newArrayList());
        tombstoneInfos.add(info);
        this.setDirty();
    }

    public void addTombstones(EntityMaid maid, EntityTombstone tombstone) {
        String dimension = maid.level.dimension().identifier().toString();
        BlockPos chunkPos = tombstone.blockPosition();
        // 主人可能离线；墓碑的持久化归属也是白狐狸卷轴索引的键。
        UUID ownerId = tombstone.getOwnerId();
        UUID tombstoneId = tombstone.getUUID();
        long timestamp = System.currentTimeMillis();
        Component name = maid.getDisplayName();
        this.addTombstones(new MaidInfo(dimension, chunkPos, ownerId, tombstoneId, timestamp, name, java.util.Optional.of(maid.getUUID())));
    }

    public void removeMaidTombstones(UUID maidId) {
        tombstones.values().removeIf(rows -> {
            if (rows.removeIf(row -> maidId.equals(row.maidId().orElse(null)))) setDirty();
            return rows.isEmpty();
        });
    }

    public void removeTombstones(EntityTombstone tombstone) {
        UUID ownerId = tombstone.getOwnerId();
        if (this.tombstones.containsKey(ownerId)) {
            UUID tombstoneId = tombstone.getUUID();
            this.tombstones.get(ownerId).removeIf(info -> info.entityId().equals(tombstoneId));
            this.setDirty();
        }
    }

    @Nullable
    public List<MaidInfo> getTombstones(UUID owner) {
        return tombstones.get(owner);
    }

    @Nullable
    public List<MaidInfo> getPlayerMaidTombstones(Player player) {
        return this.tombstones.get(player.getUUID());
    }
}
