package com.github.tartaricacid.touhoulittlemaid.migration;

import cn.sh1rocu.touhoulittlemaid.mixin.accessor.CustomDataAccessor;
import cn.sh1rocu.touhoulittlemaid.mixin.accessor.TagValueInputAccessor;
import cn.sh1rocu.touhoulittlemaid.mixin.accessor.TagValueOutputAccessor;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.entity.data.BackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.data.TaskData;
import com.google.common.collect.MapMaker;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.ATTACHMENTS;
import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.NS;
import static com.github.tartaricacid.touhoulittlemaid.migration.WorldFiles.require;

/** 原版会在 readAdditionalSaveData 前处理坐标、名称和附件。先检查只读原件，失败时仅恢复定位所需的信息。 */
public final class LegacyRecord {
    private LegacyRecord() {}

    public static final String DUPLICATE = "LiequanDuplicate";
    public static final String WRITE_FAILURE = "LiequanWriteFailure";
    private static final int MAX_TEXT = 32767;
    private static final int MAX_DEPTH = 128;
    private static final int MAX_NODES = 65536;
    private static final int MAX_BYTES = 8 << 20;
    private static final List<String> POINTS = List.of("Work", "Idle", "Sleep");

    @Nullable
    public static CompoundTag source(ValueInput input) {
        return input instanceof TagValueInputAccessor access ? access.tlm$readOnlyTag() : null;
    }

    /** 只读。允许事件或迁移修改的副本必须在通过检查后才生成。 */
    public static CompoundTag source(CustomData data) {
        return ((CustomDataAccessor) (Object) data).tlm$readOnlyTag();
    }

    @Nullable
    public static UUID uuid(CompoundTag tag, String key) {
        return uuid(tag.get(key));
    }

    @Nullable
    public static UUID uuid(@Nullable Tag value) {
        if (value instanceof IntArrayTag ints && ints.size() == 4) {
            return UUIDUtil.uuidFromIntArray(ints.getAsIntArray());
        }
        if (value instanceof ListTag list && list.size() == 4) {
            for (var part : list) if (!(part instanceof IntTag)) return null;
            return UUIDUtil.CODEC.parse(NbtOps.INSTANCE, list).result().orElse(null);
        }
        return null;
    }

    // 不先调用 copy、sizeInBytes 或编解码器。它们都会递归遍历完整子树。
    public static boolean bounded(Tag tag) {
        return new Budget().accept(tag, 0);
    }

    // 超出日常解析预算的存档仍可能是完整 NBT。仅在封存分支核对磁盘深度和 writeUTF 限制。
    static boolean writable(Tag tag) {
        return new Budget(Long.MAX_VALUE, Integer.MAX_VALUE, 512).accept(tag, 0);
    }

    // 原本勉强能读回的记录再装上载具或转进物品后，外面还会多出若干层容器。
    static boolean nestable(Tag tag) {
        return new Budget(Long.MAX_VALUE, Integer.MAX_VALUE, 256).accept(tag, 0);
    }

    /** 读取索引时防止深层原件在复制或加上隔离字段后超出限制。保留原来的主人列表结构，坏行的 UUID 仍须参与冲突检查。 */
    public static Tag retainIndex(Tag raw) {
        if (nestable(raw)) return raw.copy();
        if (raw instanceof ListTag list) {
            var kept = new ListTag();
            for (var row : list) kept.add(nestable(row) ? row.copy() : holdIndexRow(row));
            return kept;
        }
        return holdIndexRow(raw);
    }

    private static CompoundTag holdIndexRow(Tag value) {
        var raw = new CompoundTag();
        if (value instanceof CompoundTag fields) raw = fields;
        else raw.put("Original", value);
        var wrapper = new CompoundTag();
        HeldWriteData.preserve(wrapper, "Row", raw);
        var held = wrapper.getCompoundOrEmpty("Row");
        if (wrapper.contains("RowIncomplete")) held.putBoolean("LiequanIncomplete", true);
        if (held.size() == 1 && held.contains("LiequanRawNbtGzip")) {
            var locationId = uuid(raw, "MaidId");
            if (locationId != null) held.store("MaidId", UUIDUtil.CODEC, locationId);
            var snapshot = raw.contains("RetiredThrough") && !raw.contains("Maid") ? raw : raw.getCompoundOrEmpty("Maid");
            var id = uuid(snapshot, Entity.TAG_UUID);
            if (id != null) {
                var identity = new CompoundTag();
                identity.store(Entity.TAG_UUID, UUIDUtil.CODEC, id);
                held.put("Maid", identity);
            }
        }
        return held;
    }

    private static final String DISPLAY_ONLY = "LiequanDisplayOnly";
    public static final String HELD_BLOCK = "LiequanHeldBlockData";

    private static final class Placeholder {
        private static final CustomData INSTANCE;

        static {
            var tag = new CompoundTag();
            tag.putBoolean(DISPLAY_ONLY, true);
            INSTANCE = CustomData.of(tag);
        }
    }

    // 同一同步包可能有数十个盒子，每个盒子又有多张照片。按实际已写字节截断后续女仆组件，
    // 给最后一条、原版槽位和其他组件留余量。单个物品独立同步时仍可正常显示。
    private static final int PACKET_THRESHOLD = 1 << 20;
    public static final StreamCodec<ByteBuf, CustomData> ITEM_DATA = StreamCodec.of(
            LegacyRecord::writeItemData, CustomData.STREAM_CODEC::decode);
    public static final StreamCodec<ByteBuf, CompoundTag> BLOCK_DATA = StreamCodec.of(
            LegacyRecord::writeBlockData, ByteBufCodecs.COMPOUND_TAG::decode);

    // ItemStack.copy 共用不可变组件。仅记录因同包其他物品而被精简过的实例，不持有玩家、背包或物品。
    // 使用弱引用和引用身份，不能把内容相同的另一件正常物品也锁住。
    private static final class Projected {
        private static final Set<CustomData> DATA = Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());
        private static final Set<CompoundTag> BLOCKS = Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());
    }

    private static boolean oversized(CustomData data) {
        var raw = source(data);
        return raw.getBooleanOr(DISPLAY_ONLY, false) || raw.contains("LiequanRawNbtGzip")
                || raw.contains("LiequanItemDraft") || !networkable(raw);
    }

    private static void writeItemData(ByteBuf out, CustomData data) {
        if (out.writerIndex() >= PACKET_THRESHOLD && !data.isEmpty()) {
            Projected.DATA.add(data);
            data = Placeholder.INSTANCE;
        } else if (oversized(data)) {
            data = Placeholder.INSTANCE;
        }
        CustomData.STREAM_CODEC.encode(out, data);
    }

    public static boolean displayOnly(@Nullable CustomData data) {
        return data != null && (oversized(data) || Projected.DATA.contains(data));
    }

    // 方块拆下的物品仍需携带原件以便放回。只给客户端看正常配置，绝不把恢复数据当成可编辑的部分。
    private static void writeBlockData(ByteBuf out, CompoundTag data) {
        var shown = data;
        if (data.contains(HELD_BLOCK)) {
            var visible = new CompoundTag();
            for (var entry : data.entrySet()) {
                if (!HELD_BLOCK.equals(entry.getKey())) visible.put(entry.getKey(), entry.getValue());
            }
            visible.putBoolean(DISPLAY_ONLY, true);
            shown = visible;
        }
        if (out.writerIndex() >= PACKET_THRESHOLD && !shown.isEmpty() || !networkable(shown)) {
            Projected.BLOCKS.add(data);
            shown = source(Placeholder.INSTANCE);
        }
        ByteBufCodecs.COMPOUND_TAG.encode(out, shown);
    }

    static boolean blockDisplayOnly(@Nullable CompoundTag data) {
        return data != null && (data.contains(HELD_BLOCK) || data.getBooleanOr(DISPLAY_ONLY, false)
                || Projected.BLOCKS.contains(data) || !networkable(data));
    }

    public static boolean networkable(Tag data) {
        return remainingBytes(data, 256 * 1024) >= 0;
    }

    // 先借用整份记录已有的大小检查。只有较大的原件才额外检查未经过本模组显示精简的组件。
    private static final int ITEM_BYTES = 512 * 1024;

    static boolean portableItem(CompoundTag raw) {
        var size = new Budget();
        return size.accept(raw, 0) && (size.bytes >= MAX_BYTES - ITEM_BYTES || new VisibleItems().item(raw));
    }

    private static final class VisibleItems {
        private final Budget left = new Budget(ITEM_BYTES);

        boolean inventory(CompoundTag entity) {
            for (var key : LegacyAudit.INVENTORIES.keySet()) {
                if (!slots(entity.getCompoundOrEmpty(key).get("stacks"), false)) return false;
            }
            for (var item : entity.getCompoundOrEmpty("equipment").values()) {
                if (!item(item)) return false;
            }
            for (var data : entity.getCompoundOrEmpty("MaidBackpackState").values()) {
                if (data instanceof CompoundTag bag && !slots(bag.get("Items"), false)) return false;
            }
            var old = entity.getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(LegacyBackpack.KEY);
            return slots(old.get("Items"), false)
                    && slots(entity.getCompoundOrEmpty("TombstoneItems").get("stacks"), false);
        }

        // 已先通过 128 层结构检查。只沿真实容器路径累加，不能把照片里的另一份女仆档案算成已展示的装备。
        private boolean slots(@Nullable Tag tag, boolean wrapped) {
            if (tag == null) return true;
            if (!(tag instanceof ListTag list)) return false;
            for (var value : list) {
                if (!(value instanceof CompoundTag row) || !item(wrapped ? row.get("item") : row)) return false;
            }
            return true;
        }

        boolean item(@Nullable Tag tag) {
            if (!(tag instanceof CompoundTag raw)) return false;
            if (!(raw.get("components") instanceof CompoundTag parts)) return !raw.contains("components");
            for (var entry : parts.entrySet()) {
                var field = entry.getKey();
                var value = entry.getValue();
                boolean fits = switch (field) {
                    case NS + "maid_info", NS + "sealed_stack", NS + "storage_data", NS + "tanks" -> true;
                    case "minecraft:container" -> slots(value, true);
                    case "minecraft:bundle_contents", "minecraft:charged_projectiles" -> slots(value, false);
                    default -> left.accept(value, 0);
                };
                if (!fits) return false;
            }
            return true;
        }
    }

    /** 返回结构预算的剩余字节，-1 表示超限。方块库存逐格扣减时无需重复递归计算大小。 */
    public static int remainingBytes(Tag data, int available) {
        var budget = new Budget(available);
        return budget.accept(data, 0) ? (int) budget.bytes : -1;
    }

    // 短文本也要为一行的三个字段计算对象开销。完整的 1024 行旧列表可能超过普通物品的显示预算。
    public static boolean switcherData(Tag data) {
        return remainingBytes(data, 768 * 1024) >= 0;
    }

    private static final class Budget implements BiConsumer<String, Tag> {
        private final int maxDepth;
        private int nodes;
        private long bytes;
        private int childDepth;

        Budget() {
            this(MAX_BYTES);
        }

        Budget(long bytes) {
            this(bytes, MAX_NODES, MAX_DEPTH);
        }

        Budget(long bytes, int nodes, int maxDepth) {
            this.bytes = bytes;
            this.nodes = nodes;
            this.maxDepth = maxDepth;
        }

        // CompoundTag.forEach 直接走底层映射，避免为每个物品槽创建一套 entrySet 和迭代器。
        @Override
        public void accept(String key, Tag value) {
            if (bytes < 0) return;
            bytes -= 2L * key.length();
            if (bytes < 0 || !fitsNbt(key) || !accept(value, childDepth)) bytes = -1;
        }

        boolean accept(Tag tag, int depth) {
            if (depth > maxDepth || --nodes < 0) return false;
            if (tag instanceof CompoundTag fields) {
                if (fields.size() > nodes) return false;
                bytes -= 48L + 64L * fields.size();
                if (bytes < 0 || fields.isEmpty()) return bytes >= 0;
                if (depth < 32 && fields.size() <= 128) {
                    int previous = childDepth;
                    childDepth = depth + 1;
                    fields.forEach(this);
                    childDepth = previous;
                } else {
                    // 深层原件减少栈帧，超大表超限立即停止。
                    for (var entry : fields.entrySet()) {
                        bytes -= 2L * entry.getKey().length();
                        if (bytes < 0 || !fitsNbt(entry.getKey()) || !accept(entry.getValue(), depth + 1)) return false;
                    }
                }
            } else if (tag instanceof ListTag list) {
                if (list.size() > nodes) return false;
                bytes -= 36L + 4L * list.size();
                if (bytes < 0) return false;
                for (int i = 0; i < list.size(); i++) if (!accept(list.get(i), depth + 1)) return false;
            } else {
                if (tag instanceof StringTag text && !fitsNbt(text.value()) || tag == null || tag instanceof EndTag) {
                    return false;
                }
                bytes -= tag.sizeInBytes();
            }
            return bytes >= 0;
        }
    }

    /** NumericTag 的宽松读取会把 NaN、带小数的数或溢出的长整数悄悄变成另一个合法值。 */
    public static boolean integer(Tag value, long min, long max) {
        if (!(value instanceof NumericTag number) || value instanceof FloatTag || value instanceof DoubleTag) return false;
        long n = number.longValue();
        return n >= min && n <= max;
    }

    public static boolean counter(CompoundTag data, String key) {
        return !data.contains(key) || integer(data.get(key), 0, Long.MAX_VALUE);
    }

    // 名称同时用在聊天组件、管理档案的单个 NBT 字符串和协议中。NBT 使用 modified UTF-8。
    public static boolean safeText(String value) {
        return value.length() <= MAX_TEXT && fitsNbt(value);
    }

    // NBT 的字段名和字符串值都用 writeUTF。普通短文本不需要逐字符统计。
    static boolean fitsNbt(String value) {
        if (value.length() <= 65535 / 3) return true;
        if (value.length() > 65535) return false;
        int bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            bytes += ch > 0 && ch <= 0x7f ? 1 : ch <= 0x7ff ? 2 : 3;
            if (bytes > 65535) return false;
        }
        return true;
    }

    static boolean position(ListTag pos) {
        return pos.size() == 3 && Math.abs(pos.getDoubleOr(0, Double.NaN)) <= 30000512
                && Math.abs(pos.getDoubleOr(1, Double.NaN)) <= 20000000
                && Math.abs(pos.getDoubleOr(2, Double.NaN)) <= 30000512;
    }

    private static void vector(CompoundTag tag, String key, int count) throws IOException {
        if (!tag.contains(key)) return;
        var values = tag.getListOrEmpty(key);
        require(values.size() == count, "向量格式异常 " + key);
        for (var value : values) {
            require(value instanceof NumericTag number && Float.isFinite(number.floatValue()), "向量数值异常 " + key);
        }
    }

    static void name(CompoundTag tag, String key, RegistryOps<Tag> ops) throws IOException {
        if (!tag.contains(key)) return;
        require(networkable(tag.get(key)), "名称或悬停内容过大 " + key);
        var component = ComponentSerialization.CODEC.parse(ops, tag.get(key)).result().orElse(null);
        require(component != null && safeText(component.getString(MAX_TEXT + 1)), "名称无法解析或过长 " + key);
    }

    static void entity(CompoundTag tag, RegistryOps<Tag> ops) throws IOException {
        require(!tag.contains(DUPLICATE), "隔离的重复实体");
        require(!tag.contains(WRITE_FAILURE), "上次写出不完整");
        var size = new Budget();
        require(size.accept(tag, 0), "实体数据超限");
        require(size.bytes >= MAX_BYTES - ITEM_BYTES || new VisibleItems().inventory(tag), "库存的同步数据超限");
        require(counter(tag, MaidArchive.GENERATION) && counter(tag, MaidArchive.REVISION), "档案代次或修订号无效");
        require(!tag.contains(Entity.TAG_POS) || position(tag.getListOrEmpty(Entity.TAG_POS)), "坐标无效");
        vector(tag, Entity.TAG_MOTION, 3);
        vector(tag, "Rotation", 2);
        name(tag, Entity.TAG_CUSTOM_NAME, ops);
        if (tag.contains(Entity.TAG_FALL_DISTANCE)) {
            require(Double.isFinite(tag.getDoubleOr(Entity.TAG_FALL_DISTANCE, Double.NaN)), "摔落距离无效");
        }
        if (tag.contains(ATTACHMENTS)) {
            require(tag.get(ATTACHMENTS) instanceof CompoundTag, "附件表损坏");
            for (String key : tag.getCompoundOrEmpty(ATTACHMENTS).keySet()) {
                require(validId(key), "附件名称无效");
            }
        }
    }

    /** 原版会跳过无法实例化的乘客并在下次保存时删掉它。只检查确实携带乘客的女仆或墓碑。 */
    static void passengers(CompoundTag root) throws IOException {
        if (!root.contains(Entity.TAG_PASSENGERS)) return;
        var seen = new HashSet<UUID>();
        seen.add(uuid(root, Entity.TAG_UUID));
        passengers(root, seen, 0);
    }

    private static void passengers(CompoundTag parent, Set<UUID> seen, int depth) throws IOException {
        if (!parent.contains(Entity.TAG_PASSENGERS)) return;
        require(depth < 32 && parent.get(Entity.TAG_PASSENGERS) instanceof ListTag, "乘客列表损坏");
        for (var value : parent.getListOrEmpty(Entity.TAG_PASSENGERS)) {
            require(value instanceof CompoundTag, "乘客记录损坏");
            var tag = (CompoundTag) value;
            var id = Identifier.tryParse(tag.getStringOr(Entity.TAG_ID, ""));
            var key = uuid(tag, Entity.TAG_UUID);
            require(id != null && BuiltInRegistries.ENTITY_TYPE.containsKey(id) && key != null
                    && !key.equals(Util.NIL_UUID) && seen.size() <= 256 && seen.add(key), "乘客类型或身份异常");
            require(position(tag.getListOrEmpty(Entity.TAG_POS)), "乘客位置异常");
            vector(tag, Entity.TAG_MOTION, 3);
            vector(tag, "Rotation", 2);
            passengers(tag, seen, depth + 1);
        }
    }

    /** 预览允许只有外观的快照，不要求主人、代次或实体 UUID。 */
    public static boolean preview(CompoundTag data, net.minecraft.core.RegistryAccess registries, boolean isMaid) {
        try {
            if (!networkable(data)) return false;
            var ops = RegistryOps.create(NbtOps.INSTANCE, registries);
            if (isMaid) maid(data, ops);
            else entity(data, ops);
            return true;
        } catch (IOException | RuntimeException | LinkageError | StackOverflowError failure) {
            return false;
        }
    }

    public static boolean validId(String value) {
        if (value.isEmpty() || value.length() > MAX_TEXT) return false;
        var id = Identifier.tryParse(value);
        return id != null && !id.getPath().isEmpty() && id.toString().length() <= MAX_TEXT;
    }

    public static boolean indexRow(CompoundTag row, String position) {
        return bounded(row) && validId(row.getStringOr("Dimension", ""))
                && integer(row.get("Timestamp"), 0, Long.MAX_VALUE) && validPoint(row.get(position));
    }

    public static boolean validPoint(@Nullable Tag tag) {
        return point(tag) != null;
    }

    @Nullable
    public static BlockPos point(@Nullable Tag tag) {
        // BlockPos 编解码器也支持列表。先核对原数值，不能让超长整数截成另一个区块坐标。
        BlockPos pos;
        if (tag instanceof IntArrayTag ints && ints.size() == 3) {
            int[] xyz = ints.getAsIntArray();
            pos = new BlockPos(xyz[0], xyz[1], xyz[2]);
        } else if (tag instanceof ListTag list && list.size() == 3) {
            for (var part : list) if (!integer(part, Integer.MIN_VALUE, Integer.MAX_VALUE)) return null;
            pos = new BlockPos(list.getIntOr(0, 0), list.getIntOr(1, 0), list.getIntOr(2, 0));
        } else return null;
        return Math.abs((long) pos.getX()) <= 30000512 && Math.abs((long) pos.getZ()) <= 30000512
                && Math.abs((long) pos.getY()) <= 20000000 ? pos : null;
    }

    private static void point(CompoundTag row, String key) throws IOException {
        require(!row.contains(key) || validPoint(row.get(key)), "日程坐标损坏 " + key);
    }

    private static void keys(CompoundTag data, String attachment, String field) throws IOException {
        if (!(data.get(NS + attachment) instanceof CompoundTag values)) return;
        var map = values.getCompoundOrEmpty(field);
        // 多个分别合法的键合起来也会撑爆一次附件同步。先检查总量，再调用附件编解码器。
        require(map.size() <= 4096 && networkable(map), "同步附件条目过多或过大 " + field);
        boolean game = attachment.equals("game");
        for (var entry : map.entrySet()) {
            require(game ? entry.getKey().length() <= MAX_TEXT : validId(entry.getKey()), "同步附件键异常 " + field);
            if (game) require(integer(entry.getValue(), 0, Integer.MAX_VALUE), "对局胜场无效");
        }
    }

    static void maid(CompoundTag tag, RegistryOps<Tag> ops) throws IOException {
        entity(tag, ops);
        require(!tag.contains(LegacyEncounter.CONVERTED) || integer(tag.get(LegacyEncounter.CONVERTED), 1, 1)
                && !tag.contains("MaidAutomation") && !tag.contains(MaidArchive.GENERATION)
                && !tag.contains(MaidArchive.REVISION), "转换版本或代次冲突");
        require(!tag.contains("MaidAutomation") || tag.get("MaidAutomation") instanceof CompoundTag, "自动化数据损坏");
        if (tag.contains("Health")) require(Float.isFinite(tag.getFloatOr("Health", Float.NaN)), "女仆生命值无效");
        if (tag.contains("AbsorptionAmount")) {
            require(Float.isFinite(tag.getFloatOr("AbsorptionAmount", Float.NaN)), "伤害吸收值无效");
        }
        if (tag.contains("MaidSchedulePos")) {
            require(tag.get("MaidSchedulePos") instanceof CompoundTag, "女仆日程损坏");
            var schedule = tag.getCompoundOrEmpty("MaidSchedulePos");
            require(!schedule.contains("Dimension") || validId(schedule.getStringOr("Dimension", "")), "日程维度无效");
            for (var key : POINTS) point(schedule, key);
        }
        require(!tag.contains("attributes") || tag.get("attributes") instanceof ListTag, "属性表损坏");
        for (var value : tag.getListOrEmpty("attributes")) {
            require(value instanceof CompoundTag, "属性记录损坏");
            var attr = (CompoundTag) value;
            require(!attr.contains("base") || Double.isFinite(attr.getDoubleOr("base", Double.NaN)), "属性基础值无效");
            require(!attr.contains("modifiers") || attr.get("modifiers") instanceof ListTag, "属性修饰符表损坏");
            for (var modifier : attr.getListOrEmpty("modifiers")) {
                require(modifier instanceof CompoundTag row && Double.isFinite(row.getDoubleOr("amount", Double.NaN)),
                        "属性修饰符无效");
            }
        }
        var data = tag.getCompoundOrEmpty(ATTACHMENTS);
        if (data.get(NS + "profile") instanceof CompoundTag profile) {
            require(validId(profile.getStringOr("model_id", "")), "女仆模型标识无效");
            require(profile.getStringOr("sound_pack_id", "").length() <= MAX_TEXT, "声音标识过长");
        }
        if (data.get(NS + "task") instanceof CompoundTag task) {
            require(integer(task.get("restrict_radius"), 0, TaskData.MAX_RADIUS), "女仆活动半径异常");
            require(validId(task.getStringOr("task_id", "")), "女仆任务标识无效");
            point(task, "restrict_center");
        }
        if (data.get(BackpackData.KEY) instanceof CompoundTag bag) {
            require(validId(bag.getStringOr("type", "")), "女仆背包标识无效");
        }
        if (data.get(NS + "stats") instanceof CompoundTag stats) {
            require(!stats.contains("experience") || integer(stats.get("experience"), 0, Integer.MAX_VALUE),
                    "女仆经验值无效");
            require(integer(stats.get("hunger"), Integer.MIN_VALUE, Integer.MAX_VALUE)
                    && integer(stats.get("favorability"), 0, Integer.MAX_VALUE), "女仆饥饿度或好感度无效");
        }
        keys(data, "game", "win_counts");
        keys(data, "attack_list", "attack_groups");
    }

    /** 仅在主线程登记磁盘实体时查询原版 UUID 集合，连尚未跟踪的区段也要查，不申请区块票。 */
    public static boolean occupied(ServerLevel level, UUID id) {
        for (var dimension : level.getServer().getAllLevels()) {
            if (dimension.entityManager.isLoaded(id)) return true;
        }
        return false;
    }

    /** 原版会拒绝登记同 UUID 的第二个实体，导致它在下一次写盘时消失。副本只占临时身份。
     * 隔离标记和原 UUID 一起保存，重启时即使加载次序颠倒，也不能再激活这份库存。 */
    public static CompoundTag holdDuplicate(Entity entity, CompoundTag raw) {
        var held = new CompoundTag();
        raw.entrySet().forEach(entry -> held.put(entry.getKey(), entry.getValue()));
        held.putBoolean(DUPLICATE, true);
        TouhouLittleMaid.LOGGER.warn("Liequan kept duplicate {} in {} at {} for offline review",
                entity.getUUID(), entity.level().dimension().identifier(), entity.blockPosition());
        entity.setUUID(UUID.randomUUID());
        hide(entity);
        return held;
    }

    private static void hide(Entity entity) {
        entity.setInvisible(true);
        entity.setSilent(true);
        entity.setNoGravity(true);
        entity.setDeltaMovement(Vec3.ZERO);
        entity.noPhysics = true;
    }

    /** 不把有问题的附件、装备或姓名交给原版，也不从非法坐标请求区块。 */
    public static CompoundTag suspend(Entity entity, CompoundTag raw) {
        var id = uuid(raw, Entity.TAG_UUID);
        if (raw.contains(DUPLICATE)) hide(entity);
        else if (id != null && !id.equals(Util.NIL_UUID)) entity.setUUID(id);
        var pos = raw.getListOrEmpty(Entity.TAG_POS);
        if (position(pos)) {
            entity.setPos(pos.getDoubleOr(0, 0), pos.getDoubleOr(1, 0), pos.getDoubleOr(2, 0));
        } else {
            entity.setPos(0.5, entity.level().getMinY() + 5, 0.5);
        }
        entity.setDeltaMovement(Vec3.ZERO);
        entity.setXRot(0);
        entity.setYRot(0);
        entity.setOldPosAndRot();
        if (nestable(raw)) return raw;

        // 联动读入后又填入的超长字符串可能不能直接写回。只在挂起时处理一次，防止二次存盘写出空串。
        var record = new CompoundTag();
        record.store(Entity.TAG_UUID, UUIDUtil.CODEC, id == null ? entity.getUUID() : id);
        record.store(Entity.TAG_POS, Vec3.CODEC, entity.position());
        if (raw.contains(DUPLICATE)) record.putBoolean(DUPLICATE, true);
        for (var key : List.of("Owner", "OwnerId")) {
            var owner = uuid(raw, key);
            if (owner != null) record.store(key, UUIDUtil.CODEC, owner);
        }
        for (var key : List.of(MaidArchive.GENERATION, MaidArchive.REVISION)) {
            if (raw.contains(key) && counter(raw, key)) record.putLong(key, raw.getLongOr(key, 0));
        }
        var held = new CompoundTag();
        HeldWriteData.preserve(held, "Partial", raw);
        record.put(WRITE_FAILURE, held);
        return record;
    }

    /** 预检时就隔离的乘客树从未进场，必须写回原件。登记阶段才发现冲突的实体使用实时骑乘关系。 */
    public static boolean save(Entity entity, ValueOutput output, CompoundTag raw, boolean heldPassengers) {
        if (!(output instanceof TagValueOutputAccessor access)) return false;
        var saved = access.tlm$getOutput();
        for (var entry : raw.entrySet()) {
            var key = entry.getKey();
            if (!key.equals(Entity.TAG_ID) && (heldPassengers || !key.equals(Entity.TAG_PASSENGERS))) {
                saved.put(key, entry.getValue().copy());
            }
        }
        if (!entity.getPassengers().isEmpty()) MaidSnapshot.saveNewPassengers(entity, saved);
        return true;
    }
}
