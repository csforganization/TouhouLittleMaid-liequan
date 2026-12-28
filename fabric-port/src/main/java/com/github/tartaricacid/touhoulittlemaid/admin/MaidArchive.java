package com.github.tartaricacid.touhoulittlemaid.admin;

import cn.sh1rocu.touhoulittlemaid.util.transfer.StacksResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidItemManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.item.ItemRecallBell;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.MaidSnapshot;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.TagValueInput;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** 世界级的管理档案。原有区块索引仍只记录暂时不可见的活实体。所有更新在服务端主线程完成。 */
public final class MaidArchive extends SavedData {
    public static final String GENERATION = "LiequanGeneration";
    public static final String REVISION = "LiequanRevision";
    // 只记 UUID 和失效代次。删除后不再保留姓名、主人、背包或可还原的快照。
    private static final String RETIRED_THROUGH = "RetiredThrough";
    private static final String[] INVENTORIES = {
            MaidItemManager.MAID_INVENTORY_TAG, MaidItemManager.MAID_BAUBLE_INVENTORY_TAG,
            MaidItemManager.MAID_HIDE_INVENTORY_TAG, MaidItemManager.MAID_TASK_INVENTORY_TAG
    };
    // 正常记录仍走原有的 CompoundTag 编解码器。单条类型异常不能令整份管理档案加载失败。
    private static final Codec<Tag> ROW = new Codec<>() {
        @Override
        public <T> DataResult<Pair<Tag, T>> decode(DynamicOps<T> ops, T input) {
            if (input instanceof Tag tag) return DataResult.success(Pair.of(LegacyRecord.retainIndex(tag), ops.empty()));
            return ExtraCodecs.NBT.decode(ops, input).map(pair -> pair.mapFirst(Tag::copy));
        }

        @Override
        public <T> DataResult<T> encode(Tag tag, DynamicOps<T> ops, T prefix) {
            return tag instanceof CompoundTag record ? CompoundTag.CODEC.encode(record, ops, prefix)
                    : ExtraCodecs.NBT.encode(tag.copy(), ops, prefix);
        }
    };
    private static final String UNPARSED = "LiequanUnparsedArchive";
    private static final Codec<MaidArchive> CODEC = new Codec<>() {
        private final Codec<MaidArchive> rows = ROW.listOf().xmap(MaidArchive::new, MaidArchive::savedRecords);

        @Override
        public <T> DataResult<Pair<MaidArchive, T>> decode(DynamicOps<T> ops, T input) {
            // 整张表类型损坏也不能让 SavedData 用空表覆盖原件。隔离行必须可无损地重复存取。
            if (input instanceof Tag tag && !(tag instanceof ListTag)) {
                var held = new CompoundTag();
                held.put(UNPARSED, LegacyRecord.retainIndex(tag));
                return DataResult.success(Pair.of(new MaidArchive(List.of(held)), ops.empty()));
            }
            return rows.decode(ops, input);
        }

        @Override
        public <T> DataResult<T> encode(MaidArchive value, DynamicOps<T> ops, T prefix) {
            return rows.encode(value, ops, prefix);
        }
    };
    private static final SavedDataType<MaidArchive> TYPE = new SavedDataType<>(
            IdentifierUtil.modLoc("maid_archive"), MaidArchive::new, CODEC, null);

    private final Map<UUID, CompoundTag> records = new HashMap<>();
    private final Map<UUID, Entry> index = new HashMap<>();
    // 不可辨认的记录与同 UUID 的冲突原件只随档保存，不能作为召回、删除或登记依据。
    private final List<Tag> retained = new ArrayList<>();
    private final Set<UUID> reserved = new HashSet<>();
    @Nullable private CompletableFuture<MaidDirectory> directory;
    // 首次使用归影铃时建立。只引用现有 UUID，避免普通玩家反复构建和保留全服 OP 目录。
    @Nullable private Map<UUID, List<UUID>> ownedIds;
    private Map<UUID, String> online = Map.of();
    private long legacyVersion;

    // 也涵盖已进入区段管理器但暂未跟踪的实体，不能因未跟踪而复制一份库存。
    private final Map<UUID, WeakReference<EntityMaid>> active = new HashMap<>();

    private final Set<EntityTombstone> tombstones = Collections.newSetFromMap(new WeakHashMap<>());

    public record Entry(UUID id, UUID owner, String ownerName, String name, String state, long generation, long revision) {}
    public enum Result { SUCCESS, MISSING, CHANGED, FULL, NO_POWER }

    private MaidArchive() {}

    private MaidArchive(List<Tag> data) {
        for (var raw : data) {
            if (!(raw instanceof CompoundTag record)) {
                retained.add(raw);
                continue;
            }
            boolean opaque = record.contains(UNPARSED);
            var original = opaque ? record.getCompoundOrEmpty(UNPARSED) : record;
            boolean retired = original.contains(RETIRED_THROUGH) && !original.contains("Maid");
            var tag = retired ? original : original.getCompoundOrEmpty("Maid");
            var id = LegacyRecord.uuid(tag, Entity.TAG_UUID);
            var owner = LegacyRecord.uuid(tag, "Owner");
            boolean invalid = opaque || id == null || id.equals(Util.NIL_UUID) || records.containsKey(id) || reserved.contains(id)
                    || !LegacyRecord.counter(record, RETIRED_THROUGH)
                    || !retired && (owner == null || owner.equals(Util.NIL_UUID)
                    || !MaidItemStorageHelper.isStoredMaid(tag) || !LegacyRecord.counter(tag, GENERATION)
                    || !LegacyRecord.counter(tag, REVISION) || !validHeader(record, tag));
            if (invalid) {
                if (id != null) {
                    reserved.add(id);
                    var previous = records.remove(id);
                    if (previous != null) retained.add(previous);
                    index.remove(id);
                }
                retained.add(record);
            } else if (retired) {
                records.put(id, record);
            } else {
                index(id, owner, record, tag);
            }
        }
        if (!retained.isEmpty()) {
            TouhouLittleMaid.LOGGER.warn("Liequan kept {} unreadable or conflicting archive records, reserved {} maid IDs",
                    retained.size(), reserved.size());
        }
    }

    private static boolean validHeader(CompoundTag record, CompoundTag snapshot) {
        if (!LegacyRecord.safeText(record.getStringOr("Name", "")) || !LegacyRecord.safeText(record.getStringOr("OwnerName", ""))) {
            return false;
        }
        if (record.contains("State") && !switch (record.getStringOr("State", "")) {
            case "active", "unloaded", "photo", "slab", "film", "stored" -> true;
            default -> false;
        }) return false;
        if (!record.contains("Deleted")) return true;
        if (!(record.get("Deleted") instanceof CompoundTag deleted)) return false;
        long revision = snapshot.getLongOr(REVISION, 0);
        for (var entry : deleted.entrySet()) {
            if (!LegacyRecord.integer(entry.getValue(), 1, revision)) return false;
        }
        return true;
    }

    private List<Tag> savedRecords() {
        if (retained.isEmpty()) return List.copyOf(records.values());
        List<Tag> all = new ArrayList<>(records.size() + retained.size());
        all.addAll(records.values());
        all.addAll(retained);
        return all;
    }

    private boolean known(UUID id) {
        return records.containsKey(id) || reserved.contains(id);
    }

    public boolean heldWrite(UUID id) {
        var record = records.get(id);
        return record != null && record.contains(LegacyRecord.WRITE_FAILURE);
    }

    public static MaidArchive get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    public static SavedDataType<MaidArchive> factory() {
        return TYPE;
    }

    private static CompoundTag snapshot(EntityMaid maid) {
        var tag = MaidSnapshot.capture(maid, false);
        tag.remove(Entity.TAG_PASSENGERS);
        return tag;
    }

    private void put(EntityMaid maid, CompoundTag data, String state, CompoundTag changes) {
        var owner = maid.getOwnerReference();
        if (owner == null || !owner.getUUID().equals(LegacyRecord.uuid(data, "Owner"))) return;
        var level = (ServerLevel) maid.level();
        var player = level.getServer().getPlayerList().getPlayer(owner.getUUID());
        var old = find(maid.getUUID());
        var record = new CompoundTag();
        var previous = records.get(maid.getUUID());
        if (previous != null && previous.contains(RETIRED_THROUGH)) {
            record.putLong(RETIRED_THROUGH, previous.getLongOr(RETIRED_THROUGH, 0));
        }
        record.putString("OwnerName", player != null ? player.getGameProfile().name()
                : old != null && old.owner.equals(owner.getUUID()) ? old.ownerName : "");
        String name = maid.getName().getString(32768);
        record.putString("Name", LegacyRecord.safeText(name) ? name : maid.getUUID().toString());
        record.putString("State", state);
        record.put("Maid", data);
        record.put("Deleted", changes);
        index(maid.getUUID(), owner.getUUID(), record, data);
        setDirty();
    }

    private void index(UUID id, UUID owner, CompoundTag record, CompoundTag tag) {
        var entry = new Entry(id, owner, record.getStringOr("OwnerName", ""), record.getStringOr("Name", ""),
                record.getStringOr("State", "stored"), tag.getLongOr(GENERATION, 0), tag.getLongOr(REVISION, 0));
        shareEmptySlots(tag);
        records.put(id, record);
        var old = index.put(id, entry);
        if (ownedIds != null && (old == null || !owner.equals(old.owner))) {
            if (old != null) removeOwned(old);
            ownedIds.computeIfAbsent(owner, key -> new ArrayList<>(2)).add(id);
        }
        // 普通周期备份和仅变动物品的更新不需要重新排序、构建名字索引。
        if (old == null || !old.owner.equals(owner) || !old.name.equals(entry.name)
                || !old.ownerName.equals(entry.ownerName) || !old.state.equals(entry.state)) directory = null;
    }

    // 入档后整份快照只读，更新时整条替换。view 和 CompoundTag.CODEC 都会逐槽深拷贝。
    // 只在同一条私有快照内复用空占位，保留原始槽号、非空标签和嵌套内容。
    private static void shareEmptySlots(CompoundTag tag) {
        CompoundTag empty = null;
        for (String key : INVENTORIES) {
            if (!(tag.get(key) instanceof CompoundTag bag)
                    || !(bag.get(StacksResourceHandler.VALUE_IO_KEY) instanceof ListTag slots)) continue;
            for (int i = 0; i < slots.size(); i++) {
                if (!(slots.get(i) instanceof CompoundTag slot) || !slot.isEmpty()) continue;
                if (empty == null) empty = slot;
                else slots.set(i, empty);
            }
        }
    }

    @Nullable
    public Entry find(UUID id) {
        return index.get(id);
    }

    @Nullable
    private static MaidWorldData legacy(ServerLevel level) {
        // 只读访问不应创建区块索引或把它标为需要保存。
        return level.getServer().overworld().getDataStorage().get(MaidWorldData.factory());
    }

    private boolean playersChanged(List<ServerPlayer> players) {
        if (players.size() != online.size()) return true;
        for (var player : players) {
            if (!player.getGameProfile().name().equals(online.get(player.getUUID()))) return true;
        }
        return false;
    }

    CompletableFuture<MaidDirectory> directory(ServerLevel level) {
        var legacy = legacy(level);
        long version = legacy == null ? -1 : legacy.indexVersion();
        var players = level.getServer().getPlayerList().getPlayers();
        if (directory == null || directory.isCompletedExceptionally() || version != legacyVersion || playersChanged(players)) {
            legacyVersion = version;
            var names = new HashMap<UUID, String>();
            for (var player : players) names.put(player.getUUID(), player.getGameProfile().name());
            online = names;
            var rows = copyEntries(legacy);
            // 所有正在打开的管理页共用同一个构建任务。只传不可变 Entry，不复制背包和 NBT。
            directory = CompletableFuture.supplyAsync(() -> new MaidDirectory(rows, names), Util.backgroundExecutor());
        }
        return directory;
    }

    private void removeOwned(Entry entry) {
        if (ownedIds == null) return;
        var ids = ownedIds.get(entry.owner);
        if (ids != null && ids.remove(entry.id) && ids.isEmpty()) ownedIds.remove(entry.owner);
    }

    CompletableFuture<MaidDirectory> ownerDirectory(ServerLevel level, UUID owner, String name) {
        if (ownedIds == null) {
            ownedIds = new HashMap<>();
            for (var entry : index.values()) {
                ownedIds.computeIfAbsent(entry.owner, key -> new ArrayList<>(2)).add(entry.id);
            }
        }
        var ids = ownedIds.getOrDefault(owner, List.of());
        var rows = new ArrayList<Entry>(ids.size());
        for (var id : ids) {
            var entry = find(id);
            if (entry != null && owner.equals(entry.owner)) rows.add(entry);
        }
        var legacy = legacy(level);
        var old = legacy == null ? null : legacy.getInfos(owner);
        if (old != null) {
            for (var info : old) {
                if (owner.equals(info.ownerId()) && !known(info.entityId())
                        && legacy.uniqueOwner(owner, info.entityId())) {
                    rows.add(new Entry(info.entityId(), owner, "", info.name().getString(), "legacy", 0, 0));
                }
            }
        }
        return CompletableFuture.supplyAsync(() -> new MaidDirectory(rows, Map.of(owner, name)), Util.backgroundExecutor());
    }

    private List<Entry> copyEntries(@Nullable MaidWorldData legacy) {
        List<Entry> result = new ArrayList<>(index.values());
        if (legacy != null) {
            legacy.allMaidInfos().filter(info -> !known(info.entityId())).forEach(info ->
                    result.add(new Entry(info.entityId(), info.ownerId(), "", info.name().getString(), "legacy", 0, 0)));
        }
        return result;
    }

    public List<Entry> entries(ServerLevel level) {
        var result = copyEntries(legacy(level));
        MaidDirectory.sort(result);
        return result;
    }

    private CompoundTag changes(UUID id) {
        var record = records.get(id);
        return record == null ? new CompoundTag() : record.getCompoundOrEmpty("Deleted");
    }

    /** 区段加载和物品放出共用原版入口。遇到同 UUID 的独立旧实体，保留原件供核对。 */
    public boolean admit(EntityMaid maid) {
        if (reserved.contains(maid.getUUID())) return maid.legacyBlocked() || maid.blockConflictingLegacy();
        var entry = find(maid.getUUID());
        if (maid.heldAfterWriteFailure()) {
            // 实体区块和档案分开落盘。即使档案还没来得及标记，也不能用旧物品生成一张新照片。
            if (entry != null && (entry.state.equals("active") || entry.state.equals("unloaded"))
                    && maid.failedWriteMatches(entry)) {
                markFailed(records.get(entry.id));
            } else if (known(maid.getUUID())) {
                // 所有者或代次不同的残片不得占用另一只女仆的 UUID。
                maid.holdDuplicate();
            }
            return true;
        }
        // 同代次的旧照片可能早已交付，区块和位置索引又可能尚未加载。
        // 只有真正从区块读回且身份完整相符的活体才能解除暂时性保存故障。
        if (entry != null && heldWrite(entry.id) && !maid.legacyBlocked() && !maid.hasMatchingWorldData(entry)) {
            if (!maid.blockConflictingLegacy()) return false;
            maid.holdDuplicate();
            return true;
        }
        if (entry != null && entry.generation == 0 && maid.archiveGeneration == 0 && maid.isAlive()
                && !maid.legacyBlocked()) {
            boolean converted = records.get(entry.id).getCompoundOrEmpty("Maid").contains(LegacyEncounter.CONVERTED);
            boolean sameOwner = maid.getOwnerReference() != null && entry.owner.equals(maid.getOwnerReference().getUUID());
            if (converted && (!maid.fromConvertedCarrier() || !sameOwner)
                    || !converted && maid.fromConvertedCarrier()) {
                if (!maid.blockConflictingLegacy()) return false;
                TouhouLittleMaid.LOGGER.warn("Liequan kept conflicting legacy entity {} separate from its carrier", entry.id);
                return true;
            }
        }
        return prepare(maid);
    }

    // 在原版登记 UUID 之前拒绝过期实体，避免激活 AI、产生掉落或覆盖当前代次。
    public boolean prepare(EntityMaid maid) {
        var entry = find(maid.getUUID());
        if (entry == null) return !known(maid.getUUID());
        if (maid.legacyBlocked()) return true;
        if (maid.archiveGeneration != entry.generation) return false;
        // 原服存档可能处在死亡动画中，已经交付过胶片的残影不能触发第二次死亡掉落。
        if (maid.isDeadOrDying() && entry.state.equals("film") && maid.getOwnerReference() != null
                && entry.owner.equals(maid.getOwnerReference().getUUID())) return false;
        if (maid.archiveRevision < entry.revision) {
            var deleted = changes(entry.id);
            for (var slot : MaidSlots.items(maid)) {
                if (deleted.getLongOr(slot.key(), 0) > maid.archiveRevision && !MaidSlots.clear(maid, slot)) return false;
            }
            maid.archiveRevision = entry.revision;
        }
        return true;
    }

    public void track(EntityMaid maid, boolean hidden) {
        if (!maid.isAlive() || maid.legacyBlocked() || maid.getOwnerReference() == null || !prepare(maid)) return;
        // 旧载体第一次真正放出才换代。失败的放置不换代，旧备份或复制的旧栈以后不能再领一次背包。
        if (maid.archiveGeneration == 0 && maid.fromConvertedCarrier()) {
            var previous = records.get(maid.getUUID());
            if (previous != null && previous.getCompoundOrEmpty("Maid").contains(LegacyEncounter.CONVERTED)) {
                maid.archiveGeneration = 1;
            }
        }
        try {
            put(maid, snapshot(maid), hidden ? "unloaded" : "active", changes(maid.getUUID()));
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            LegacyEncounter.snapshotFailed(maid, failure);
            // 从世界恢复的原件尚未释放，首次序列化失败时保留原记录。运行中失败不覆盖上次成功的快照。
            if (maid.blockConflictingLegacy()) return;
        }
        // 已在场的实体仍然占用身份，并沿用 600 刻的错峰周期。不能因为一次失败逐刻重试。
        active.put(maid.getUUID(), new WeakReference<>(maid));
    }

    public void tick(EntityMaid maid) {
        if (maid.getOwnerReference() == null || !maid.isAlive()) return;
        var ref = active.get(maid.getUUID());
        if (ref == null || ref.get() != maid || Math.floorMod(maid.tickCount + maid.getId(), 600) == 0) {
            track(maid, false);
        }
    }

    public void stored(EntityMaid maid, ItemStack carrier, CompoundTag data) {
        if (maid.legacyBlocked() || maid.getOwnerReference() == null) return;
        var current = find(maid.getUUID());
        if (current == null ? known(maid.getUUID()) : current.generation != maid.archiveGeneration) return;
        String state = carrier.is(InitItems.FILM) ? "film" : carrier.is(InitItems.PHOTO) ? "photo" : "slab";
        active.remove(maid.getUUID());
        put(maid, data.copy(), state, changes(maid.getUUID()));
    }

    private void markFailed(CompoundTag record) {
        if (record.contains(LegacyRecord.WRITE_FAILURE)) return;
        record.putBoolean(LegacyRecord.WRITE_FAILURE, true);
        setDirty();
    }

    /** 最近档案只供离线比对。先核对身份及版本，再随出错的区块记录保存一份，不能充当当前库存。 */
    public void holdFailedWrite(EntityMaid maid, CompoundTag held) {
        if (maid.getOwnerReference() == null) return;
        var entry = find(maid.getUUID());
        if (entry == null || !entry.state.equals("active") && !entry.state.equals("unloaded")
                || entry.generation != maid.archiveGeneration || entry.revision != maid.archiveRevision
                || !entry.owner.equals(maid.getOwnerReference().getUUID())) return;
        var record = records.get(entry.id);
        markFailed(record);
        var last = record.getCompoundOrEmpty("Maid");
        if (LegacyRecord.bounded(last)) held.put("LastGood", last.copy());
    }

    /** 实体本身无法再次序列化时，只从同一身份和代次的最近活体记录取回胶片资料，不复用旧库存。 */
    public ItemStack fallbackFilm(EntityMaid maid) {
        if (!(maid.level() instanceof ServerLevel level) || maid.legacyBlocked() || maid.getOwnerReference() == null) {
            return ItemStack.EMPTY;
        }
        var entry = find(maid.getUUID());
        if (entry == null || !entry.state.equals("active") || entry.generation != maid.archiveGeneration
                || entry.revision != maid.archiveRevision || !entry.owner.equals(maid.getOwnerReference().getUUID())) {
            return ItemStack.EMPTY;
        }
        var saved = records.get(entry.id).getCompoundOrEmpty("Maid");
        if (!LegacyRecord.bounded(saved)) return ItemStack.EMPTY;
        var raw = saved.copy();
        raw.remove(MaidItemManager.MAID_INVENTORY_TAG);
        raw.remove(MaidItemManager.MAID_BAUBLE_INVENTORY_TAG);
        raw.remove(MaidItemManager.MAID_TASK_INVENTORY_TAG);
        raw.remove(MaidItemManager.MAID_HIDE_INVENTORY_TAG);
        MaidItemStorageHelper.sanitizeFilmMaidData(raw);
        if (!LegacyEncounter.validSnapshot(level, raw, true)) return ItemStack.EMPTY;
        var film = new ItemStack(InitItems.FILM);
        film.set(InitDataComponent.MAID_INFO, CustomData.of(raw));
        stored(maid, film, raw);
        TouhouLittleMaid.LOGGER.warn("Recovered film for {} from its last active snapshot, inventory excluded", entry.id);
        return film;
    }

    /** 旧服的实体、手持物和嵌套物品分别出现。只有身份、代次和旧位置都明确时才新建档案。 */
    public enum LegacyClaim { AVAILABLE, SAME, CONFLICT, LOCATION }

    /** 只对首次转出的物品补齐分文件保存造成的缺口。已召回、删除或重新收容的旧副本无权补档。 */
    public boolean needsEncounter(ServerLevel level, UUID id) {
        var record = records.get(id);
        if (record == null) return true;
        if (!record.getCompoundOrEmpty("Maid").contains(LegacyEncounter.CONVERTED)) return false;
        var old = legacy(level);
        return old != null && old.containsMaid(id);
    }

    public LegacyClaim claim(ServerLevel level, UUID id, UUID owner, String state, CompoundTag snapshot) {
        if (reserved.contains(id)) return LegacyClaim.CONFLICT;
        var record = records.get(id);
        if (record != null) {
            // 区块、玩家档案和 SavedData 并非一个原子文件。只允许补做完全相同的初次迁移。
            var prior = find(id);
            if (prior == null || !prior.owner.equals(owner) || !prior.state.equals(state)
                    || prior.generation != 0 || prior.revision != 0 || !snapshot.equals(record.get("Maid"))) {
                return LegacyClaim.CONFLICT;
            }
        }
        for (var dimension : level.getServer().getAllLevels()) {
            if (!dimension.entityManager.isLoaded(id)) continue;
            // 1.0.24 的死亡动画可能与实际墓碑一起保存，两者只交付一次。
            if (!state.equals("film") || !(dimension.getEntity(id) instanceof EntityMaid body)
                    || !body.isDeadOrDying() || body.getOwnerReference() == null
                    || !owner.equals(body.getOwnerReference().getUUID())) return LegacyClaim.CONFLICT;
        }
        var old = legacy(level);
        if (old != null && old.containsMaid(id)) {
            if (!old.uniqueOwner(owner, id)) return LegacyClaim.CONFLICT;
            if (!old.canRetireLocation(level, owner, id)) return LegacyClaim.LOCATION;
        }
        return record == null ? LegacyClaim.AVAILABLE : LegacyClaim.SAME;
    }

    /** 调用方在同一服务端线程内对整组快照预检后才提交。绝不借用物品内可写的标签。 */
    public void encounter(ServerLevel level, UUID id, UUID owner, String state, String name, CompoundTag snapshot) {
        var old = legacy(level);
        if (old != null) old.removeInfo(id);
        if (records.containsKey(id)) return;
        var record = new CompoundTag();
        var player = level.getServer().getPlayerList().getPlayer(owner);
        var previous = snapshot.getCompoundOrEmpty("MaidAIChat").getStringOr("OwnerName", "");
        record.putString("OwnerName", player != null ? player.getGameProfile().name() : previous.length() <= 64 ? previous : "");
        record.putString("Name", name);
        record.putString("State", state);
        record.put("Maid", snapshot);
        record.put("Deleted", new CompoundTag());
        index(id, owner, record, snapshot);
        setDirty();
    }

    /** 仅由 OP 显式登记升级前已有的手持载体，绝不覆盖新档案或用空壳推造库存。 */
    public Result register(ServerPlayer operator) {
        var stack = operator.getMainHandItem();
        if (!stack.is(InitItems.FILM) && !stack.is(InitItems.PHOTO) && !stack.is(InitItems.SMART_SLAB_HAS_MAID)) {
            return Result.MISSING;
        }
        var info = stack.get(InitDataComponent.MAID_INFO);
        if (info == null) return Result.MISSING;
        var raw = LegacyRecord.source(info);
        if (!MaidItemStorageHelper.isStoredMaid(raw) || LegacyRecord.uuid(raw, "Owner") == null) return Result.MISSING;
        var id = LegacyRecord.uuid(raw, Entity.TAG_UUID);
        if (known(id)) return Result.CHANGED;
        var level = operator.level();
        if (!LegacyEncounter.ready(level, stack, operator)) return Result.CHANGED;
        if (records.containsKey(id)) return Result.SUCCESS;
        var old = legacy(level);
        if (old != null && old.containsMaid(id)) return Result.CHANGED;
        for (var dimension : level.getServer().getAllLevels()) {
            if (dimension.entityManager.isLoaded(id)) return Result.CHANGED;
        }
        var tag = stack.get(InitDataComponent.MAID_INFO).copyTag();
        if (stack.is(InitItems.FILM)) MaidItemStorageHelper.sanitizeFilmMaidData(tag);
        try {
            var maid = new EntityMaid(level);
            maid.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
            if (!maid.isAlive() || maid.getOwnerReference() == null || !id.equals(maid.getUUID())) return Result.MISSING;
            stored(maid, stack, tag);
            return records.containsKey(id) ? Result.SUCCESS : Result.MISSING;
        } catch (RuntimeException | LinkageError | StackOverflowError exception) {
            TouhouLittleMaid.LOGGER.warn("Invalid stored maid {} ({})", id, exception.getClass().getSimpleName());
            return Result.MISSING;
        }
    }

    public void beforeDiscard(EntityMaid maid) {
        var ref = active.remove(maid.getUUID());
        if (ref != null && ref.get() == maid && maid.isAlive() && prepare(maid)) {
            try {
                put(maid, snapshot(maid), "stored", changes(maid.getUUID()));
            } catch (RuntimeException | LinkageError | StackOverflowError failure) {
                LegacyEncounter.snapshotFailed(maid, failure);
            }
        }
    }

    @Nullable
    EntityMaid live(UUID id) {
        var ref = active.get(id);
        var maid = ref == null ? null : ref.get();
        if (maid == null || maid.isRemoved() || !maid.isAlive()) {
            active.remove(id);
            return null;
        }
        return maid;
    }

    private boolean current(Entry entry) {
        return current(entry, false);
    }

    /** 预览和撤下都要复核女仆名。离线主人上线后补齐的显示名不改变归属，归属以 UUID 为准。 */
    boolean currentForAppearance(Entry entry) {
        return current(entry, true);
    }

    private boolean current(Entry entry, boolean checkMaidName) {
        var now = find(entry.id);
        if (now == null || records.get(entry.id).contains(LegacyRecord.WRITE_FAILURE)) return false;
        if (now == entry) return true;
        return now.owner.equals(entry.owner) && now.generation == entry.generation
                && now.revision == entry.revision && now.state.equals(entry.state)
                && (!checkMaidName || now.name.equals(entry.name));
    }

    @Nullable
    EntityMaid view(ServerLevel level, Entry entry) {
        if (!current(entry)) return null;
        var maid = live(entry.id);
        if (maid == null) {
            var raw = records.get(entry.id).getCompoundOrEmpty("Maid");
            if (!LegacyEncounter.validSnapshot(level, raw, entry.state.equals("film"))) return null;
            try {
                var tag = raw.copy();
                maid = new EntityMaid(level);
                maid.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
            } catch (RuntimeException | LinkageError | StackOverflowError exception) {
                TouhouLittleMaid.LOGGER.warn("Invalid archived maid {} ({})", entry.id, exception.getClass().getSimpleName());
                return null;
            }
        }
        return maid.getOwnerReference() != null && maid.getOwnerReference().getUUID().equals(entry.owner)
                && maid.getUUID().equals(entry.id) && maid.isAlive() ? maid : null;
    }

    public List<MaidSlots.Slot> items(ServerLevel level, Entry entry) {
        var maid = view(level, entry);
        return maid == null ? List.of() : MaidSlots.items(maid);
    }

    private static void closeMenus(ServerLevel level, EntityMaid maid) {
        for (var player : level.getServer().getPlayerList().getPlayers()) {
            if (player.containerMenu instanceof AbstractMaidContainer menu && menu.getMaid() == maid) {
                player.closeContainer();
            }
        }
    }

    public Result delete(ServerLevel level, Entry entry, MaidSlots.Slot expected) {
        if (!current(entry) || entry.revision == Long.MAX_VALUE) return Result.CHANGED;
        var maid = view(level, entry);
        if (maid == null) return Result.MISSING;
        closeMenus(level, maid);
        if (!MaidSlots.unchanged(maid, expected)) return Result.CHANGED;
        // 先在不入场的副本试删并完成序列化。联动附件写出失败时，实物和修订号不能抢先改变。
        CompoundTag data;
        long revision = entry.revision + 1;
        try {
            var draft = new EntityMaid(level);
            draft.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), snapshot(maid)));
            if (!MaidSlots.unchanged(draft, expected) || !MaidSlots.clear(draft, expected)) return Result.CHANGED;
            draft.archiveRevision = revision;
            data = snapshot(draft);
            if (entry.state.equals("film")) MaidItemStorageHelper.sanitizeFilmMaidData(data);
            if (!entry.id.equals(LegacyRecord.uuid(data, Entity.TAG_UUID)) || !entry.owner.equals(LegacyRecord.uuid(data, "Owner"))
                    || !LegacyEncounter.validSnapshot(level, data, entry.state.equals("film"))) return Result.CHANGED;
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            LegacyEncounter.snapshotFailed(maid, failure);
            return Result.CHANGED;
        }
        if (!current(entry) || !MaidSlots.unchanged(maid, expected) || !MaidSlots.clear(maid, expected)) return Result.CHANGED;
        var deleted = changes(entry.id).copy();
        deleted.putLong(expected.key(), revision);
        maid.archiveRevision = revision;
        put(maid, data, entry.state, deleted);
        return Result.SUCCESS;
    }

    @Nullable
    Entry legacyEntry(ServerLevel level, UUID owner, UUID id) {
        var world = legacy(level);
        if (world == null || known(id) || !world.uniqueOwner(owner, id)) return null;
        var rows = world.getInfos(owner);
        if (rows == null) return null;
        for (var row : rows) {
            if (row.entityId().equals(id)) return new Entry(id, owner, "", row.name().getString(), "legacy", 0, 0);
        }
        return null;
    }

    /** 只在 OP 二次确认时执行。销毁不用 kill，不触发死亡、掉落、胶片或自动备份。 */
    public Result purge(ServerPlayer operator, Entry entry, List<MaidSlots.Slot> expected) {
        if (!AdminPanel.allowed(operator) || entry == null || entry.generation == Long.MAX_VALUE) return Result.CHANGED;
        var level = operator.level();
        EntityMaid maid = live(entry.id);
        if (entry.state.equals("legacy")) {
            if (maid != null || !expected.isEmpty() || !entry.equals(legacyEntry(level, entry.owner, entry.id))) {
                return Result.CHANGED;
            }
            for (var dimension : level.getServer().getAllLevels()) {
                if (dimension.entityManager.isLoaded(entry.id)) return Result.CHANGED;
            }
        } else {
            if (!entry.equals(find(entry.id))) return Result.CHANGED;
            if (maid != null) closeMenus(level, maid);
            var preview = view(level, entry);
            if (preview == null || !entry.name.equals(preview.getName().getString())
                    || preview.archiveGeneration != entry.generation || preview.archiveRevision != entry.revision
                    || !MaidSlots.unchanged(preview, expected)) return Result.CHANGED;
        }
        // 只在女仆与库存复核后撤销关联发布。保存失败时保留女仆，允许 OP 重试。
        if (!YsmMaidLooks.retire(operator, entry.id)) return Result.CHANGED;
        var retired = new CompoundTag();
        retired.store(Entity.TAG_UUID, UUIDUtil.CODEC, entry.id);
        retired.putLong(RETIRED_THROUGH, entry.generation);
        records.put(entry.id, retired);
        index.remove(entry.id);
        removeOwned(entry);
        active.remove(entry.id);
        directory = null;
        setDirty();
        if (maid != null) maid.discard();
        // 单次遍历在服墓碑，不查区块。未加载的旧副本由入场检查处理。
        for (var tombstone : tombstones) {
            if (!tombstone.isRemoved() && entry.id.equals(tombstone.maidId())) tombstone.discard();
        }
        var world = legacy(level);
        if (world != null) {
            world.removeInfo(entry.id);
            world.removeMaidTombstones(entry.id);
        }
        TouhouLittleMaid.LOGGER.info("Operator {} deleted maid {} through generation {}", operator.getUUID(), entry.id, entry.generation);
        return Result.SUCCESS;
    }

    public boolean prepare(EntityTombstone tombstone) {
        var id = tombstone.maidId();
        if (id == null) return true;
        var record = records.get(id);
        if (record != null && record.contains(RETIRED_THROUGH)
                && tombstone.maidGeneration() <= record.getLongOr(RETIRED_THROUGH, 0)) {
            var world = legacy((ServerLevel) tombstone.level());
            if (world != null) world.removeTombstones(tombstone);
            return false;
        }
        tombstones.add(tombstone);
        return true;
    }

    /** 命令已核对磁盘文件、主人、UUID 和空位。仅主动取回已删除女仆才签发新代次。 */
    public ItemStack backupPhoto(ServerPlayer player, UUID id, CompoundTag backup) {
        if (reserved.contains(id) || !id.equals(LegacyRecord.uuid(backup, Entity.TAG_UUID))
                || !player.getUUID().equals(LegacyRecord.uuid(backup, "Owner"))) return ItemStack.EMPTY;
        var level = player.level();
        var record = records.get(id);
        if (record != null && record.contains(LegacyRecord.WRITE_FAILURE)) return ItemStack.EMPTY;
        if (record == null || !record.contains(RETIRED_THROUGH)) {
            return MaidItemStorageHelper.createMaidPhoto(level, backup);
        }
        long last = record.getLongOr(RETIRED_THROUGH, 0);
        if (last == Long.MAX_VALUE) return ItemStack.EMPTY;
        if (!LegacyEncounter.validSnapshot(level, backup, false)) return ItemStack.EMPTY;
        if (backup.getLongOr(GENERATION, 0) <= last) {
            backup = backup.copy();
            backup.putLong(GENERATION, last + 1);
            backup.putLong(REVISION, 0);
        }
        var photo = MaidItemStorageHelper.createMaidPhoto(level, backup);
        // 正常取回不覆盖正在使用的档案，入场时仍要核对代次、槽位变更与重复 UUID。
        if (find(id) != null) return photo;
        var info = photo.get(InitDataComponent.MAID_INFO);
        if (info == null) return ItemStack.EMPTY;
        var tag = info.copyTag();
        if (!id.equals(LegacyRecord.uuid(tag, Entity.TAG_UUID))
                || !player.getUUID().equals(LegacyRecord.uuid(tag, "Owner"))
                || tag.getLongOr(GENERATION, 0) != last + 1) return ItemStack.EMPTY;
        var maid = new EntityMaid(level);
        try {
            maid.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            LegacyEncounter.failed(tag, failure);
            return ItemStack.EMPTY;
        }
        if (!maid.isAlive() || !id.equals(maid.getUUID()) || maid.getOwnerReference() == null
                || !player.getUUID().equals(maid.getOwnerReference().getUUID())) return ItemStack.EMPTY;
        put(maid, tag, "photo", new CompoundTag());
        return photo;
    }

    public Result recall(ServerPlayer operator, Entry entry) {
        return recall(operator, entry, null);
    }

    // 归影铃与管理召回共用快照、代次及联动事件，只有授权和照片交付方式不同。
    Result recall(ServerPlayer player, Entry entry, @Nullable ItemRecallBell.Use bell) {
        if (entry == null || entry.generation == Long.MAX_VALUE || !current(entry)) return Result.CHANGED;
        if (bell != null) {
            if (!player.getUUID().equals(entry.owner) || !bell.heldBy(player)) return Result.CHANGED;
            if (PowerAttachment.afterPayment(player, PowerAttachment.maximum(player)) == null) return Result.NO_POWER;
        }
        var inventory = player.getInventory();
        var held = player.getMainHandItem();
        boolean moveHeld = bell == null && !held.isEmpty();
        int free = moveHeld ? inventory.getFreeSlot() : -1;
        if (moveHeld && free < 0) return Result.FULL;
        var level = player.level();
        for (var dimension : level.getServer().getAllLevels()) {
            if (dimension.getEntity(entry.id) instanceof EntityMaid entity && entity.legacyBlocked()) return Result.CHANGED;
        }
        var maid = view(level, entry);
        if (maid == null) return Result.MISSING;
        closeMenus(level, maid);
        ItemStack photo;
        try {
            var data = snapshot(maid);
            if (entry.state.equals("film")) MaidItemStorageHelper.sanitizeFilmMaidData(data);
            data.putLong(GENERATION, entry.generation + 1);
            data.putLong(REVISION, 0);
            photo = MaidItemStorageHelper.createMaidPhoto(level, data);
        } catch (RuntimeException | LinkageError | StackOverflowError exception) {
            TouhouLittleMaid.LOGGER.warn("Cannot restore archived maid {} ({})", entry.id, exception.getClass().getSimpleName());
            return Result.MISSING;
        }
        var info = photo.get(InitDataComponent.MAID_INFO);
        if (info == null || !photo.is(InitItems.PHOTO) || photo.getCount() != 1) return Result.MISSING;
        var tag = info.copyTag();
        if (!entry.id.equals(LegacyRecord.uuid(tag, Entity.TAG_UUID))
                || !entry.owner.equals(LegacyRecord.uuid(tag, "Owner"))
                || tag.getLongOr(GENERATION, 0) != entry.generation + 1) return Result.MISSING;
        // 关闭容器和转换物品时可能触发扩展回调，回到提交点再核对一次。
        if (!current(entry) || !maid.isAlive() || maid.getOwnerReference() == null
                || !entry.owner.equals(maid.getOwnerReference().getUUID())) return Result.CHANGED;
        PowerAttachment remaining = null;
        if (bell != null) {
            if (!bell.heldBy(player)) return Result.CHANGED;
            // 面板打开、快照转换或关闭菜单期间余额和上限都可能变化。管理召回不经此分支。
            remaining = PowerAttachment.afterPayment(player, PowerAttachment.maximum(player));
            if (remaining == null) return Result.NO_POWER;
        } else if (player.getMainHandItem() != held || moveHeld && !inventory.getItem(free).isEmpty()) {
            return Result.CHANGED;
        }
        // 完成所有可失败检查以后再提交，代次先于 discard 生效。旧的容器和离线区块无需扫描。
        put(maid, tag, "photo", new CompoundTag());
        if (bell != null) {
            player.setItemInHand(bell.hand(), photo);
            player.setAttached(PowerAttachment.TYPE, remaining);
        }
        if (live(entry.id) == maid) {
            active.remove(entry.id);
            maid.discard();
        }
        var index = legacy(level);
        if (index != null) index.removeInfo(entry.id);
        if (bell == null) {
            if (moveHeld) inventory.setItem(free, held);
            inventory.setSelectedItem(photo);
        }
        try {
            MaidAndItemTransformEvent.AFTER_RECALL.invoker().accept(maid, photo);
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            LegacyEncounter.notificationFailed(maid, failure);
        }
        inventory.setChanged();
        player.inventoryMenu.broadcastChanges();
        TouhouLittleMaid.LOGGER.info("{} {} recalled maid {} at generation {}", bell == null ? "Operator" : "Owner",
                player.getUUID(), entry.id, entry.generation + 1);
        return Result.SUCCESS;
    }
}
