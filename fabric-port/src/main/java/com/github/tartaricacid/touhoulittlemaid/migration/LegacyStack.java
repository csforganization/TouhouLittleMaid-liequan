package com.github.tartaricacid.touhoulittlemaid.migration;

import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.io.IOException;
import java.util.Map;
import java.util.function.BiFunction;

import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.INFO;
import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.NS;

/** 只保护实物槽中的本模组物品、组件及其外层容器，避免原版在下次存盘删除未解出的原件。 */
public final class LegacyStack {
    private static final String SEALED = NS + "sealed_legacy_item";
    private static final String PAYLOAD = NS + "sealed_stack";
    private static final Codec<ItemStack> SINGLE = guard(ItemStack.CODEC);
    private static final Codec<ItemStack> OPTIONAL = guard(ItemStack.OPTIONAL_CODEC);
    public static final Codec<ItemStackWithSlot> SLOTTED = new Guard<>(ItemStackWithSlot.CODEC, true, ItemStackWithSlot::new);

    private LegacyStack() {}

    public static Codec<ItemStack> guard(Codec<ItemStack> original) {
        return new Guard<>(original, false, (slot, stack) -> stack);
    }

    @SuppressWarnings("unchecked")
    public static <T> Codec<T> physical(Codec<T> codec) {
        if (codec == ItemStackWithSlot.CODEC) return (Codec<T>) SLOTTED;
        if (codec == ItemStack.CODEC) return (Codec<T>) SINGLE;
        if (codec == ItemStack.OPTIONAL_CODEC) return (Codec<T>) OPTIONAL;
        return codec;
    }

    // 26.2 的副手和盔甲单独保存为 equipment，不能只保护 Inventory。保留原版键和编码方式。
    private static final Codec<EntityEquipment> EQUIPMENT = new Codec<>() {
        private final Codec<Map<EquipmentSlot, ItemStack>> slots = Codec.unboundedMap(EquipmentSlot.CODEC, SINGLE);

        @Override
        public <T> DataResult<Pair<EntityEquipment, T>> decode(DynamicOps<T> ops, T input) {
            DataResult<Pair<Map<EquipmentSlot, ItemStack>, T>> decoded;
            try {
                decoded = slots.decode(ops, input);
            } catch (RuntimeException | LinkageError | StackOverflowError failure) {
                var repaired = preserveEquipment(ops, input);
                if (repaired == null) throw failure;
                return repaired;
            }
            if (!decoded.isSuccess()) {
                var repaired = preserveEquipment(ops, input);
                if (repaired != null) return repaired;
            }
            return decoded.map(pair -> pair.mapFirst(map -> {
                var result = new EntityEquipment();
                map.forEach(result::set);
                return result;
            }));
        }

        @Override
        public <T> DataResult<T> encode(EntityEquipment value, DynamicOps<T> ops, T prefix) {
            return EntityEquipment.CODEC.encode(value, ops, prefix);
        }
    };

    // 只处理解码失败且含实物载体的装备表。保留合法装备，未知槽和用来容纳封存件的原副手一起保存。
    @SuppressWarnings("unchecked")
    private static <T> DataResult<Pair<EntityEquipment, T>> preserveEquipment(DynamicOps<T> ops, T input) {
        if (!(input instanceof CompoundTag rows)) return null;
        boolean found = false;
        for (var value : rows.values()) {
            if (value instanceof CompoundTag item && related(item)) {
                found = true;
                break;
            }
        }
        if (!found) return null;
        var result = new EntityEquipment();
        var held = new CompoundTag();
        for (var entry : rows.entrySet()) {
            var slot = EquipmentSlot.CODEC.byName(entry.getKey());
            if (slot != null && slot != EquipmentSlot.OFFHAND && entry.getValue() instanceof CompoundTag raw) {
                try {
                    var item = SINGLE.parse((DynamicOps<Tag>) ops, raw).result();
                    if (item.isPresent()) {
                        result.set(slot, item.get());
                        continue;
                    }
                } catch (RuntimeException | LinkageError | StackOverflowError ignored) {
                    // 外部组件无法解析，保留此槽的原数据。
                }
            }
            held.put(entry.getKey(), entry.getValue());
        }
        var backup = new CompoundTag();
        backup.put("LiequanEquipmentConflict", held);
        result.set(EquipmentSlot.OFFHAND, sealed(backup));
        LegacyEncounter.failed(rows, new IllegalArgumentException("Ambiguous equipment slots"));
        return DataResult.success(Pair.of(result, ops.empty()));
    }

    @SuppressWarnings("unchecked")
    public static <T> Codec<T> equipment(Codec<T> codec) {
        return codec == EntityEquipment.CODEC ? (Codec<T>) EQUIPMENT : codec;
    }

    /** 创造栏会直接交回客户端的物品副本。服务端精简过的内容既不能被覆盖，也不能复制到另一槽。 */
    public static boolean displayOnly(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (hidden(stack)) return true;
        if (!stack.has(DataComponents.CONTAINER) && !stack.has(DataComponents.BUNDLE_CONTENTS)
                && !stack.has(DataComponents.CHARGED_PROJECTILES)) return false;
        return nestedDisplayOnly(stack, 0, new int[]{4096});
    }

    private static boolean hidden(ItemInstance item) {
        return LegacyRecord.displayOnly(item.get(InitDataComponent.SEALED_STACK))
                || LegacyRecord.displayOnly(item.get(InitDataComponent.MAID_INFO))
                || LegacyRecord.blockDisplayOnly(item.get(InitDataComponent.STORAGE_DATA_TAG))
                || LegacyRecord.blockDisplayOnly(item.get(InitDataComponent.TANK_BACKPACK_TAG));
    }

    private static boolean nestedDisplayOnly(ItemInstance item, int depth, int[] left) {
        if (depth > 32 || --left[0] < 0 || depth > 0 && hidden(item)) return true;
        var box = item.get(DataComponents.CONTAINER);
        if (box != null) {
            for (var child : box.nonEmptyItems()) if (nestedDisplayOnly(child, depth + 1, left)) return true;
        }
        var bundle = item.get(DataComponents.BUNDLE_CONTENTS);
        if (bundle != null) {
            for (var child : bundle.items()) if (nestedDisplayOnly(child, depth + 1, left)) return true;
        }
        var chamber = item.get(DataComponents.CHARGED_PROJECTILES);
        if (chamber != null) {
            for (var child : chamber.items()) if (nestedDisplayOnly(child, depth + 1, left)) return true;
        }
        return false;
    }

    static int slot(CompoundTag raw) {
        var value = raw.get("Slot");
        if (value == null) return 0; // 原版 ItemStackWithSlot 的缺省槽。
        if (value instanceof ByteTag index) return Byte.toUnsignedInt(index.byteValue());
        return LegacyRecord.integer(value, 0, 255) ? raw.getIntOr("Slot", -1) : -1;
    }

    private static boolean maidItem(String id) {
        return switch (id) {
            case NS + "photo", NS + "film", NS + "smart_slab_has_maid" -> true;
            default -> false;
        };
    }

    // 只沿存放物品的组件查找，不能把配方、预览、书本里的同名字段认作实物。
    private static boolean carrier(CompoundTag raw, int depth) {
        // 每层至少含 components、列表和子物品。覆盖原版允许从磁盘读回的整棵树。
        if (depth > 256) return false;
        if (raw.getStringOr("id", "").startsWith(NS)) return true;
        if (!(raw.get("components") instanceof CompoundTag parts)) return false;
        for (var field : parts.keySet()) if (field.startsWith(NS)) return true;
        return nested(parts.get("minecraft:container"), depth)
                || nested(parts.get("minecraft:bundle_contents"), depth)
                || nested(parts.get("minecraft:charged_projectiles"), depth);
    }

    private static boolean child(CompoundTag entry, int depth) {
        // 支持槽包装丢失，或列表误写成单行。此处只辨认需要保全的数据，绝不据此推测槽号。
        return entry.get("item") instanceof CompoundTag item && carrier(item, depth + 1)
                || carrier(entry, depth + 1);
    }

    private static boolean nested(Tag tag, int depth) {
        if (tag instanceof CompoundTag single) return child(single, depth);
        if (tag instanceof ListTag items) {
            for (var entry : items) {
                if (entry instanceof CompoundTag row && child(row, depth)) return true;
            }
        }
        return false;
    }

    // fromSlots 会直接覆盖相同编号的前一项。Codec 返回成功也不能证明没有截断数量或丢掉照片。
    private static boolean intact(CompoundTag raw, int depth, DynamicOps<?> ops) throws IOException {
        if (depth > 32 || raw.contains("count") && !LegacyRecord.integer(raw.get("count"), 1, 99)) return false;
        String id = raw.getStringOr("id", "");
        if (SEALED.equals(id) && raw.getIntOr("count", 1) != 1) return false;
        if (!(raw.get("components") instanceof CompoundTag parts)) return !raw.contains("components");
        if (parts.contains(INFO) && !(parts.get(INFO) instanceof CompoundTag)) return false;
        if (parts.contains(PAYLOAD) && !(parts.get(PAYLOAD) instanceof CompoundTag)) return false;
        if (parts.contains(INFO) && maidItem(id) && raw.getIntOr("count", 1) != 1) return false;
        if (!LegacyComponents.valid(parts, ops)) return false;
        LegacyContainers.component(parts, id);
        if (parts.get("minecraft:container") instanceof ListTag rows) {
            for (var row : rows) {
                if (!intact(((CompoundTag) row).getCompoundOrEmpty("item"), depth + 1, ops)) return false;
            }
        }
        return intactList(parts.get("minecraft:bundle_contents"), depth, ops)
                && intactList(parts.get("minecraft:charged_projectiles"), depth, ops);
    }

    private static boolean intactList(Tag tag, int depth, DynamicOps<?> ops) throws IOException {
        if (tag == null) return true;
        if (!(tag instanceof ListTag items)) return false;
        for (var item : items) {
            if (!(item instanceof CompoundTag child) || !intact(child, depth + 1, ops)) return false;
        }
        return true;
    }

    static boolean related(CompoundTag raw) {
        return carrier(raw, 0);
    }

    static CompoundTag sealedRow(int slot, CompoundTag original) {
        var row = new CompoundTag();
        row.putString("id", SEALED);
        if (slot >= 0) row.putByte("Slot", (byte) slot);
        row.putInt("count", 1);
        var parts = new CompoundTag();
        parts.put(PAYLOAD, LegacyRecord.source(preserve(original)));
        row.put("components", parts);
        return row;
    }

    private static boolean eligible(CompoundTag raw) {
        return !SEALED.equals(raw.getStringOr("id", "")) && carrier(raw, 0);
    }

    private static ItemStack sealed(CompoundTag raw) {
        var held = new ItemStack(InitItems.SEALED_LEGACY_ITEM);
        held.set(InitDataComponent.SEALED_STACK, preserve(raw));
        return held;
    }

    // 超过正常处理上限的原件只封存，不再次深入其结构。二进制 NBT 避免封装后超过存档的嵌套深度。
    private static CustomData preserve(CompoundTag raw) {
        if (LegacyRecord.bounded(raw)) return CustomData.of(raw);
        var backup = new CompoundTag();
        // StringTag 在 writeUTF 失败后可能写出空串并继续，不能用“压缩成功”判断原件是否完整。
        if (HeldWriteData.compress(backup, raw)) return CustomData.of(backup);
        HeldWriteData.preserve(backup, "LiequanItemDraft", raw);
        return CustomData.of(backup);
    }

    private static boolean readable(CompoundTag raw) {
        if (LegacyRecord.portableItem(raw)) return true;
        // 封存后增加了几层包装，压缩字节本身也可能超过解析预算。只允许本模组的单一不透明组件。
        // 不能把已经封存好的原件在每次读档时再包一层。
        return SEALED.equals(raw.getStringOr("id", "")) && raw.get("components") instanceof CompoundTag parts
                && parts.size() == 1 && parts.get(PAYLOAD) instanceof CompoundTag && LegacyRecord.writable(raw);
    }

    /** 仅接受完整的解码结果，绝不使用 resultOrPartial，也不把原槽号当作当前槽号。 */
    public static ItemStack retry(ItemStack held, ServerLevel level) {
        if (!held.is(InitItems.SEALED_LEGACY_ITEM) || held.getCount() != 1) return ItemStack.EMPTY;
        var data = held.get(InitDataComponent.SEALED_STACK);
        if (data == null) return ItemStack.EMPTY;
        return recover(LegacyRecord.source(data), RegistryOps.create(NbtOps.INSTANCE, level.registryAccess()));
    }

    @SuppressWarnings("unchecked")
    private static ItemStack recover(CompoundTag raw, DynamicOps<?> ops) {
        try {
            if (!eligible(raw) || !LegacyRecord.portableItem(raw) || !intact(raw, 0, ops)) return ItemStack.EMPTY;
            // 此处直接用原版编解码器，失败时保留原封包，不能再次套一层封包。
            return ItemStack.CODEC.parse((DynamicOps<Tag>) ops, raw.copy()).result()
                    .filter(stack -> !stack.isEmpty() && !stack.is(InitItems.SEALED_LEGACY_ITEM))
                    .orElse(ItemStack.EMPTY);
        } catch (IOException | RuntimeException | LinkageError | StackOverflowError failure) {
            LegacyEncounter.failed(raw, failure);
            return ItemStack.EMPTY;
        }
    }

    private record Guard<S>(Codec<S> original, boolean slotted, BiFunction<Integer, ItemStack, S> wrap) implements Codec<S> {
        @Override
        public <T> DataResult<Pair<S, T>> decode(DynamicOps<T> ops, T input) {
            // 空槽和普通无组件物品只调用一次原版解码器，不能为每个槽分配遍历预算。
            if (!(input instanceof CompoundTag raw) || raw.isEmpty() || !related(raw)) return original.decode(ops, input);
            boolean protect = !slotted || slot(raw) >= 0;
            DataResult<Pair<S, T>> decoded;
            try {
                if (protect && (!readable(raw) || !intact(raw, 0, ops))) {
                    return seal(ops, raw, new IllegalArgumentException("Invalid carrier structure"));
                }
                decoded = original.decode(ops, input);
            } catch (IOException failure) {
                return seal(ops, raw, failure);
            } catch (RuntimeException | LinkageError | StackOverflowError failure) {
                if (!protect) throw failure;
                return seal(ops, raw, failure);
            }
            if (!decoded.isSuccess()) {
                return protect ? seal(ops, raw, new IllegalArgumentException("Incomplete carrier stack")) : decoded;
            }
            var value = decoded.result().orElseThrow().getFirst();
            var stack = value instanceof ItemStackWithSlot row ? row.stack() : (ItemStack) value;
            if (!stack.is(InitItems.SEALED_LEGACY_ITEM) || stack.getCount() != 1 || slotted && slot(raw) < 0) return decoded;
            var data = stack.get(InitDataComponent.SEALED_STACK);
            if (data == null) return decoded;
            var restored = recover(LegacyRecord.source(data), ops);
            return restored.isEmpty() ? decoded : result(ops, raw, restored);
        }

        private <T> DataResult<Pair<S, T>> seal(DynamicOps<T> ops, CompoundTag raw, Throwable reason) {
            LegacyEncounter.failed(raw, reason);
            return result(ops, raw, sealed(raw));
        }

        private <T> DataResult<Pair<S, T>> result(DynamicOps<T> ops, CompoundTag raw, ItemStack item) {
            return DataResult.success(Pair.of(wrap.apply(slotted ? slot(raw) : 0, item), ops.empty()));
        }

        @Override
        public <T> DataResult<T> encode(S value, DynamicOps<T> ops, T prefix) {
            return original.encode(value, ops, prefix);
        }
    }
}
