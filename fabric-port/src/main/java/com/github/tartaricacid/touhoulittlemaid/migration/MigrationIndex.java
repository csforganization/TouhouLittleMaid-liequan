package com.github.tartaricacid.touhoulittlemaid.migration;

import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.github.tartaricacid.touhoulittlemaid.world.backups.MaidBackupsManager;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;

import java.io.IOException;
import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.*;
import static com.github.tartaricacid.touhoulittlemaid.migration.WorldFiles.require;

/** Inventory locations remain authoritative. Nothing is spawned and no item is inserted or removed. */
final class MigrationIndex implements WorldFiles.Reader {
    private static final Map<String, String> CARRIERS = Map.of(
            NS + "smart_slab_has_maid", "slab", NS + "photo", "photo", NS + "film", "film");
    private static final Set<String> ITEMS = Set.of("Items", "Inventory", "EnderItems", "stacks",
            "Item", "item", "Book", "RecordItem", "BookItem", "SaddleItem", "ArmorItem", "DecorItem",
            "minecraft:bundle_contents", "minecraft:charged_projectiles");
    private static final Set<String> TEMPLATES = Set.of("SpawnData", "SpawnPotentials", "Offers", "Recipes",
            "minecraft:entity_data", "minecraft:custom_data", "minecraft:bucket_entity_data", "BlockEntityTag",
            "minecraft:use_remainder", "minecraft:container_loot", "SelectedItem");
    private static final String MAID = NS + "maid";
    private static final String TOMB = NS + "tombstone";
    private static final String KIT = NS + "garage_kit";
    private static final String STATUE = NS + "statue";
    private static final int MAX_ERRORS = 100;

    private enum Role { ROOT, ENTITY, BLOCK, ITEM, EQUIPMENT, VEHICLE, STORED, OTHER }
    private final long started = System.currentTimeMillis();
    private final Map<UUID, MaidInfo> living = new LinkedHashMap<>();
    private final Map<UUID, MaidInfo> graves = new LinkedHashMap<>();
    final Map<UUID, Grave> graveDetails = new LinkedHashMap<>();
    private final Map<UUID, Death> dying = new HashMap<>();
    private final Map<UUID, CompoundTag> filmBags = new HashMap<>();
    private final Set<UUID> buried = new HashSet<>();
    private final Map<UUID, String> wild = new HashMap<>();
    private final List<String> errors = new ArrayList<>();
    private final Set<UUID> offlinePlayers = new HashSet<>();
    private final Map<UUID, String> ownerNames = new HashMap<>();
    private final long archiveBudget = Runtime.getRuntime().maxMemory() / 6;
    private long archiveBytes, blockSections;
    private boolean historical;
    private String dimension;
    private String path;
    private int version;
    private MaidWorldData previous;
    private int unlinked, stale, displays, backupIndexes;
    final LegacyAudit audit;
    private final LegacyContainers containers;
    final Map<UUID, Candidate> entries = new LinkedHashMap<>();

    record Candidate(UUID owner, String state, CompoundTag snapshot, String name, String location) {}
    private record Death(UUID owner, CompoundTag retained, CompoundTag backpack, String location) {}
    record Grave(MaidInfo info, int films, int occupied, long units, String location) {}

    MigrationIndex(RegistryAccess registries) {
        audit = new LegacyAudit(registries);
        containers = new LegacyContainers(registries);
    }

    @Override
    public void accept(WorldFiles.Kind kind, String dimension, String location, CompoundTag root) throws IOException {
        this.dimension = dimension;
        this.path = location;
        this.version = root.getIntOr("DataVersion", -1);
        this.historical = kind == WorldFiles.Kind.BACKUP;
        try {
            switch (kind) {
                case INDEX -> {
                    require(previous == null && root.get("data") instanceof CompoundTag, "旧索引损坏");
                    previous = MaidWorldData.original(audit.ops, root.getCompoundOrEmpty("data"))
                            .orElseThrow(() -> new IOException("旧世界索引不能完整解码"));
                }
                case BACKUP_INDEX -> {
                    for (String key : root.keySet()) {
                        require(key.length() == 36 && !UUID.fromString(key).equals(net.minecraft.util.Util.NIL_UUID)
                                && root.get(key) instanceof CompoundTag raw && LegacyRecord.indexRow(raw, "Pos")
                                && MaidBackupsManager.IndexData.CODEC.parse(audit.ops, raw).result()
                                .filter(row -> LegacyRecord.safeText(row.name().getString(32768))).isPresent(),
                                "无法读取原服自动备份索引");
                    }
                    backupIndexes++;
                }
                case BACKUP -> {
                    require(MaidItemStorageHelper.isStoredMaid(root), "不是完整的原服女仆备份");
                    UUID owner = uuid(root, "Owner");
                    UUID id = uuid(root, "UUID");
                    require(location.contains("/maid_backups/" + owner + "/" + id + "/"), "自动备份路径与归属不符");
                    audit.maid(root, false);
                    walk(root, Role.ROOT, false, 0);
                }
                case PLAYER -> {
                    require(version == 4903, "离线玩家数据尚未升级到 26.2");
                    audit.player(root);
                    var id = UUID.fromString(location.substring(location.lastIndexOf('/') + 1, location.length() - 4));
                    require(offlinePlayers.add(id), "同一玩家存在多个活跃数据文件 " + id);
                    if (root.contains("UUID")) require(id.equals(uuid(root, "UUID")), "玩家身份与文件名不一致");
                    walk(root, Role.ROOT, false, 0);
                }
                case LEVEL -> {
                    // A single-player level can mirror the same inventory in both level.dat and players/data.
                    require(!root.contains("Player"), "检测到单人世界玩家镜像，需先确认唯一的玩家数据来源");
                }
                case CHUNK -> {
                    blockSections += containers.blocks(root, audit.ops);
                    walk(root, Role.ROOT, false, 0);
                }
                case ENTITY, DATA -> walk(root, Role.ROOT, kind == WorldFiles.Kind.DATA, 0);
            }
        } catch (IOException ex) {
            problem(ex.getMessage());
        } catch (RuntimeException | LinkageError | StackOverflowError ex) {
            problem("解码异常 " + ex.getClass().getSimpleName());
        }
    }

    private void problem(String issue) throws IOException {
        errors.add(path + " · " + issue);
        if (errors.size() >= MAX_ERRORS) throw new IOException("错误过多，已停止扫描");
    }

    List<String> errors() {
        return errors;
    }

    private void walk(Tag value, Role role, boolean template, int depth) throws IOException {
        require(depth < 192, "嵌套深度过大，拒绝截断");
        String prefix = path;
        if (value instanceof ListTag list) {
            for (int i = 0; i < list.size(); i++) {
                var child = list.get(i);
                if (child instanceof CompoundTag || child instanceof ListTag) {
                    path = prefix + "[" + i + "]";
                    walk(child, role, template, depth + 1);
                } else if (role == Role.ENTITY || role == Role.BLOCK) {
                    throw new IOException("无效实体列表项 " + i);
                }
            }
        } else if (value instanceof CompoundTag tag && !tag.isEmpty()) {
            String id = tag.getStringOr("id", "");
            String container = "";
            boolean stored = false;
            boolean display = false;
            boolean remains = false;
            if (role == Role.ENTITY || role == Role.BLOCK) {
                var key = Identifier.tryParse(id);
                LegacyContainers.container(tag, id);
                if (role == Role.BLOCK) {
                    container = blockLabel(tag, id);
                } else {
                    require(key != null && BuiltInRegistries.ENTITY_TYPE.containsKey(key), "缺失的实体 " + id);
                    if (tag.contains(Entity.TAG_POS)) container = "{" + id + "@" + position(tag).toShortString() + "}";
                    if (MAID.equals(id) || TOMB.equals(id)) {
                        require(!template && !historical, "未知来源的女仆或墓碑实体");
                        path = prefix + container;
                        if (MAID.equals(id)) {
                            maid(tag, "unloaded");
                            remains = tag.contains("Owner") && tag.getFloatOr("Health", 20) <= 0;
                        } else {
                            grave(tag);
                        }
                    } else {
                        LegacyContainers.equipment(tag);
                    }
                }
            } else if (role != Role.STORED && role != Role.ROOT && (MAID.equals(id) || TOMB.equals(id))) {
                require(!tag.contains("UUID") && !tag.contains("Owner"), "无法确认女仆实体所在容器 " + id);
            } else if (role != Role.STORED && !id.isEmpty()
                    && (role == Role.ITEM || CARRIERS.containsKey(id)
                    || tag.getCompoundOrEmpty("components").contains(INFO)
                    || tag.contains("count") && tag.contains("components"))) {
                var components = tag.getCompoundOrEmpty("components");
                String state = CARRIERS.get(id);
                Tag info = components.get(INFO);
                int slot = tag.getIntOr("Slot", tag.getIntOr("slot", -1));
                container = "{" + id + (slot < 0 ? "" : " slot=" + slot) + "}";
                path = prefix + container;
                if (KIT.equals(id) && info instanceof CompoundTag) {
                    display = true;
                    displays++;
                } else if (info != null || state != null) {
                    require(state != null && info instanceof CompoundTag, "载体类型或 maid_info 缺失 " + id);
                    require(tag.getIntOr("count", 1) == 1, "女仆载体异常堆叠");
                    if (historical) {
                        audit.maid((CompoundTag) info, state.equals("film"));
                    } else {
                        require(!template && role == Role.ITEM, "无法确认是实物还是模板的载体 " + id);
                        maid((CompoundTag) info, state);
                    }
                    stored = true;
                }
                audit.item(tag, id);
            } else if (tag.contains(INFO)) {
                throw new IOException("检测到未知格式的女仆载体");
            }
            String base = prefix + container;
            for (var entry : tag.entrySet()) {
                String key = entry.getKey();
                Tag child = entry.getValue();
                if (!(child instanceof CompoundTag || child instanceof ListTag)) continue;
                if (key.equals("sections") && depth == 0 && tag.contains("xPos")) continue;
                if (remains && INVENTORIES.containsKey(key)) continue; // checked against the film, walk its contents only once
                if (key.equals("ExtraData") && KIT.equals(id) || key.equals("ExtraMaidData") && STATUE.equals(id)) {
                    // Chisels copy an entire photo, including its inner inventory. It is visual data only.
                    displays++;
                    continue;
                }
                if (key.equals("item") && tag.contains("slot")) {
                    path = base + "{slot=" + tag.getIntOr("slot", -1) + "}/" + key;
                } else {
                    path = base + "/" + key;
                }
                boolean sample = template || TEMPLATES.contains(key);
                if (key.equals("components") && (stored || display)) {
                    // Only maid_info is special. Other components of a carrier may themselves contain items.
                    for (var component : ((CompoundTag) child).entrySet()) {
                        String name = component.getKey();
                        if (name.equals(INFO) && display) continue;
                        path = base + "/components/" + name;
                        walk(component.getValue(), name.equals(INFO) ? Role.STORED : role(name, false, false),
                                sample || TEMPLATES.contains(name), depth + 2);
                    }
                } else {
                    Role next = role(key, depth == 0 && !template && !historical, role == Role.ENTITY);
                    if (role == Role.EQUIPMENT) next = Role.ITEM;
                    if (key.equals("Entity") && role == Role.VEHICLE) next = Role.ENTITY;
                    walk(child, next, sample, depth + 1);
                }
            }
        } else if (role == Role.BLOCK || role == Role.ENTITY) {
            throw new IOException("无效的空实体记录");
        }
        path = prefix;
    }

    private static Role role(String key, boolean root, boolean entity) {
        if (root && (key.equals("Entities") || key.equals("entities")) || entity && key.equals("Passengers")) {
            return Role.ENTITY;
        }
        if (root && key.equals("block_entities")) return Role.BLOCK;
        if (key.equals("equipment")) return Role.EQUIPMENT;
        if (root && key.equals("RootVehicle")) return Role.VEHICLE;
        return ITEMS.contains(key) ? Role.ITEM : Role.OTHER;
    }

    private static String blockLabel(CompoundTag tag, String id) {
        return "{" + id + "@" + tag.getIntOr("x", 0) + "," + tag.getIntOr("y", 0)
                + "," + tag.getIntOr("z", 0) + "}";
    }

    private static UUID uuid(CompoundTag tag, String name) throws IOException {
        var id = LegacyRecord.uuid(tag, name);
        require(id != null && !id.equals(new UUID(0, 0)), "缺失或无效 UUID " + name);
        return id;
    }

    private static BlockPos position(CompoundTag tag) throws IOException {
        var pos = tag.getListOrEmpty(Entity.TAG_POS);
        require(pos.size() == 3, "坐标缺失");
        double x = pos.getDoubleOr(0, Double.NaN);
        double y = pos.getDoubleOr(1, Double.NaN);
        double z = pos.getDoubleOr(2, Double.NaN);
        require(Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z), "坐标无效");
        return BlockPos.containing(x, y, z);
    }

    private Component name(CompoundTag tag, String key, String fallback) throws IOException {
        if (!tag.contains(key)) return Component.literal(fallback);
        return ComponentSerialization.CODEC.parse(audit.ops, tag.get(key)).result()
                .orElseThrow(() -> new IOException("名称无法解析"));
    }

    private void maid(CompoundTag tag, String state) throws IOException {
        require(version == 4903, "女仆数据来自其他游戏版本 " + version);
        require(MaidItemStorageHelper.isStoredMaid(tag), "无效的女仆类型或身份");
        UUID id = uuid(tag, "UUID");
        boolean live = state.equals("unloaded");
        boolean film = state.equals("film");
        audit.maid(tag, film);
        if (live && !tag.contains("Owner")) {
            require(wild.putIfAbsent(id, path) == null && !entries.containsKey(id), "无主女仆 UUID 冲突 " + id);
            return;
        }
        UUID owner = uuid(tag, "Owner");
        var oldBag = tag.getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(LegacyBackpack.KEY);
        if (live && tag.getFloatOr("Health", 20) <= 0) {
            // A shutdown between dropEquipment and removal can persist two copies of a blacklisted item.
            var retained = new CompoundTag();
            for (String field : INVENTORIES.keySet()) {
                var slots = tag.getCompoundOrEmpty(field);
                if (slots.getListOrEmpty("stacks").stream().anyMatch(s -> s instanceof CompoundTag item && !item.isEmpty())) {
                    retained.put(field, slots);
                }
            }
            require(tag.getCompoundOrEmpty("equipment").isEmpty(), "死亡过渡仍有未交接的装备 " + id);
            require(dying.putIfAbsent(id, new Death(owner, retained, oldBag, path)) == null, "重复濒死女仆 " + id);
            return;
        }
        if (film && !oldBag.isEmpty()) filmBags.put(id, oldBag);
        require(film || tag.getFloatOr("Health", 20) > 0, "无效生命值 " + id);
        var existing = entries.get(id);
        require(existing == null && !wild.containsKey(id), "女仆 UUID 重复 " + id + " 另见 "
                + (existing == null ? wild.get(id) : existing.location));
        var ownerName = tag.getCompoundOrEmpty("MaidAIChat").getStringOr("OwnerName", "");
        if (!ownerName.isBlank() && ownerName.length() <= 64) ownerNames.putIfAbsent(owner, ownerName);
        var display = name(tag, Entity.TAG_CUSTOM_NAME, "女仆");
        if (live) {
            require(!dimension.isEmpty(), "实体维度不明确");
            living.put(id, new MaidInfo(dimension, position(tag), owner, id, started, display));
        }
        archiveBytes += tag.sizeInBytes();
        require(archiveBytes < archiveBudget, "本次档案大小超出安全内存预算，请提高隔离服堆上限");
        var snapshot = tag.copy();
        snapshot.remove(Entity.TAG_PASSENGERS);
        if (film) MaidItemStorageHelper.sanitizeFilmMaidData(snapshot);
        entries.put(id, new Candidate(owner, state, snapshot, display.getString(), path));
    }

    private void grave(CompoundTag tag) throws IOException {
        require(version == 4903, "墓碑数据来自其他游戏版本 " + version);
        require(!tag.contains("MaidId") && !tag.contains("LiequanGeneration"), "墓碑已含洌泉数据");
        LegacyRecord.entity(tag, audit.ops);
        LegacyRecord.name(tag, "MaidName", audit.ops);
        UUID owner = uuid(tag, "OwnerId");
        UUID id = uuid(tag, "UUID");
        ListTag items = LegacyAudit.checkSlots(tag, "TombstoneItems", 256);
        UUID film = null;
        int count = 0;
        int occupied = 0;
        long units = 0;
        for (Tag entry : items) {
            if (entry instanceof CompoundTag item && !item.isEmpty()) {
                occupied++;
                units += item.getIntOr("count", 1);
            }
            if (entry instanceof CompoundTag item && (NS + "film").equals(item.getStringOr("id", ""))) {
                count++;
                var raw = item.getCompoundOrEmpty("components").get(INFO);
                require(raw instanceof CompoundTag, "墓碑胶片 maid_info 缺失");
                var data = (CompoundTag) raw;
                require(MaidItemStorageHelper.isStoredMaid(data) && LegacyRecord.uuid(data, "Owner") != null,
                        "墓碑胶片身份缺失");
                if (owner.equals(uuid(data, "Owner"))) film = uuid(data, "UUID");
            }
        }
        if (count != 1) film = null;
        if (film != null) buried.add(film);
        else unlinked++;
        var row = new MaidInfo(dimension, position(tag), owner, id, started, name(tag, "MaidName", "女仆"),
                Optional.ofNullable(film));
        require(graves.putIfAbsent(id, row) == null, "重复墓碑 " + id);
        graveDetails.put(id, new Grave(row, count, occupied, units, path));
    }

    CompoundTag archive() throws IOException {
        for (var row : dying.entrySet()) {
            var candidate = entries.get(row.getKey());
            var death = row.getValue();
            String source = row.getKey() + " · " + death.location;
            require(candidate != null && candidate.state.equals("film") && death.owner.equals(candidate.owner)
                    && buried.contains(row.getKey()), "死亡过渡缺少匹配的墓碑胶片 " + source);
            for (var held : death.retained.entrySet()) {
                require(held.getValue().equals(candidate.snapshot.get(held.getKey())),
                        "死亡过渡库存与胶片不符 " + held.getKey() + " " + source);
            }
            require(death.backpack.isEmpty() || death.backpack.equals(filmBags.get(row.getKey())),
                    "死亡过渡功能背包与胶片不符 " + source);
        }
        var list = new ListTag();
        for (var entry : entries.values()) {
            var record = new CompoundTag();
            record.putString("State", entry.state);
            record.putString("Name", entry.name);
            record.putString("OwnerName", ownerNames.getOrDefault(entry.owner, ""));
            record.put("Maid", entry.snapshot);
            record.put("Deleted", new CompoundTag());
            list.add(record);
        }
        var root = new CompoundTag();
        root.put("data", list);
        return NbtUtils.addCurrentDataVersion(root);
    }

    CompoundTag worldData() throws IOException {
        // Rebuild the location-only index from physical entries. A stale photo row otherwise blocks release.
        if (previous != null) {
            var maids = previous.allMaidInfos().iterator();
            while (maids.hasNext()) {
                var row = maids.next();
                var known = entries.get(row.entityId());
                if (known == null) {
                    path = "world_data.dat";
                    problem("仅有索引，缺少实体或载体 " + row.entityId());
                } else {
                    require(row.ownerId().equals(known.owner), "旧索引与实际主人不符 " + row.entityId());
                    if (!living.containsKey(row.entityId())) stale++;
                    else preserveTimestamp(living, row);
                }
            }
            var tombstones = previous.allTombstones().iterator();
            while (tombstones.hasNext()) {
                var row = tombstones.next();
                if (!graves.containsKey(row.entityId())) {
                    path = "world_data.dat";
                    problem("仅有墓碑索引，缺少实物 " + row.entityId());
                } else preserveTimestamp(graves, row);
            }
        }
        var index = MaidWorldData.factory().constructor().get();
        living.values().forEach(index::addInfo);
        graves.values().forEach(index::addTombstones);
        index.setDirty(false);
        var root = new CompoundTag();
        root.put("data", MaidWorldData.CODEC.encodeStart(audit.ops, index).getOrThrow());
        return NbtUtils.addCurrentDataVersion(root);
    }

    private static void preserveTimestamp(Map<UUID, MaidInfo> rows, MaidInfo old) throws IOException {
        var row = rows.get(old.entityId());
        require(row.ownerId().equals(old.ownerId()), "位置索引主人冲突 " + old.entityId());
        rows.put(row.entityId(), new MaidInfo(row.dimension(), row.chunkPos(), row.ownerId(), row.entityId(),
                old.timestamp(), row.name(), row.maidId()));
    }

    String summary(WorldFiles files) {
        return "regions=" + files.regions + " chunks=" + files.chunks + " entities=" + files.entityChunks
                + " players=" + files.players + " backups=" + files.backups + " backup_indexes=" + backupIndexes
                + " data=" + files.dataFiles + " displays=" + displays + " block_sections=" + blockSections
                + "\nmaids=" + entries.size() + " living=" + living.size() + " slab=" + count("slab")
                + " photo=" + count("photo") + " film=" + count("film") + " wild=" + wild.size()
                + " graves=" + graves.size() + " unlinked_graves=" + unlinked + " dying=" + dying.size()
                + "\nstacks_checked=" + audit.stacks + " units_checked=" + audit.units + " furnaces=" + audit.furnaces
                + " tanks=" + audit.tanks + " compact_tanks=" + audit.compactTanks + " old_boards=" + audit.legacyBoards
                + " balances=" + audit.playerBalances + " old_ysm=" + audit.ysm + " old_policy=" + audit.policies
                + " missing_voice=" + audit.unknownVoice + " stale_locations=" + stale + "\n";
    }

    private long count(String state) {
        return entries.values().stream().filter(e -> e.state.equals(state)).count();
    }
}
