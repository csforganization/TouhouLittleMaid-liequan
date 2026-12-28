package cn.sh1rocu.touhoulittlemaid.util.transfer;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacySlots;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyStack;
import com.github.tartaricacid.touhoulittlemaid.migration.MaidSnapshot;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.EndTag;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.ArrayList;
import java.util.List;

/** 只在本模组的存档边界容错。单个失效的注册项不能使后续槽位移位。 */
public final class SafeItemStacks {
    private SafeItemStacks() {}

    // 原版 OPTIONAL_CODEC 先通过 DynamicOps 打开 Map 再判断是否为空。NBT 已经是可直接检查的 CompoundTag。
    // 每个空槽仍写独立的 {}，非空槽完整走原版 ItemStack.CODEC。其他格式保持原有编码。
    public static final Codec<ItemStack> OPTIONAL = resilient(LegacyStack.guard(new Codec<ItemStack>() {
        @Override
        public <T> DataResult<Pair<ItemStack, T>> decode(DynamicOps<T> ops, T input) {
            if (!(input instanceof CompoundTag tag)) return ItemStack.OPTIONAL_CODEC.decode(ops, input);
            return tag.isEmpty() ? DataResult.success(Pair.of(ItemStack.EMPTY, ops.empty())) : ItemStack.CODEC.decode(ops, input);
        }

        @Override
        public <T> DataResult<T> encode(ItemStack value, DynamicOps<T> ops, T prefix) {
            if (!(prefix instanceof EndTag)) return ItemStack.OPTIONAL_CODEC.encode(value, ops, prefix);
            return value.isEmpty() ? DataResult.success(ops.emptyMap()) : ItemStack.CODEC.encode(value, ops, prefix);
        }
    }), ItemStack.EMPTY);
    private static final Codec<ItemStackWithSlot> SLOTTED =
            resilient(LegacyStack.SLOTTED, new ItemStackWithSlot(-1, ItemStack.EMPTY));

    private static <S> Codec<S> resilient(Codec<S> codec, S empty) {
        return new Codec<>() {
            @Override
            public <T> DataResult<Pair<S, T>> decode(DynamicOps<T> ops, T input) {
                try {
                    var decoded = codec.decode(ops, input);
                    if (decoded.isSuccess()) {
                        return decoded;
                    }
                } catch (RuntimeException | LinkageError | StackOverflowError exception) {
                    // 第三方组件也可能直接抛异常。不要将物品的自定义数据写入日志。
                    TouhouLittleMaid.LOGGER.warn("Invalid inventory entry ({})", exception.getClass().getSimpleName());
                }
                try {
                    T repaired = recoverContents(ops, input, 0);
                    if (repaired != input) {
                        var decoded = codec.decode(ops, repaired);
                        if (decoded.isSuccess()) return decoded;
                    }
                } catch (RuntimeException | LinkageError | StackOverflowError ignored) {
                    // 单槽失败，不能阻止后续槽位加载。
                }
                return DataResult.success(Pair.of(empty, ops.empty()));
            }

            @Override
            public <T> DataResult<T> encode(S value, DynamicOps<T> ops, T prefix) {
                try {
                    var encoded = codec.encode(value, ops, prefix);
                    if (encoded.isSuccess()) {
                        return encoded;
                    }
                } catch (RuntimeException | LinkageError | StackOverflowError exception) {
                    TouhouLittleMaid.LOGGER.warn("Cannot save invalid inventory entry ({})", exception.getClass().getSimpleName());
                }
                MaidSnapshot.itemFailed();
                return DataResult.success(ops.emptyMap());
            }
        };
    }

    // 仅在解码已经失败时尝试最小修复。未知组件不猜测默认值，保留存活子物品的原始槽号。
    private static <T> T recoverContents(DynamicOps<T> ops, T stack, int depth) {
        if (depth >= 8) return stack;
        T components = ops.get(stack, "components").result().orElse(null);
        if (components == null) return stack;
        boolean changed = false;
        for (String key : List.of("minecraft:container", "minecraft:bundle_contents", "minecraft:charged_projectiles")) {
            var list = ops.get(components, key).flatMap(ops::getStream).result();
            if (list.isEmpty()) continue;
            boolean slotted = key.equals("minecraft:container");
            List<T> retained = new ArrayList<>();
            for (T entry : list.get().limit(256).toList()) {
                T item = slotted ? ops.get(entry, "item").result().orElse(null) : entry;
                if (item == null) continue;
                try {
                    T nested = recoverContents(ops, item, depth + 1);
                    if (ItemStack.CODEC.parse(ops, nested).isSuccess()) {
                        retained.add(slotted ? ops.set(entry, "item", nested) : nested);
                    }
                } catch (RuntimeException | LinkageError | StackOverflowError ignored) {
                    // 同一个容器中的其他物品仍可用。
                }
            }
            components = ops.set(components, key, ops.createList(retained.stream()));
            changed = true;
        }
        return changed ? ops.set(stack, "components", components) : stack;
    }

    public static void saveContainer(ValueOutput output, NonNullList<ItemStack> slots) {
        var items = output.list("Items", SLOTTED);
        for (int slot = 0; slot < slots.size(); slot++) {
            if (!slots.get(slot).isEmpty()) {
                items.add(new ItemStackWithSlot(slot, slots.get(slot)));
            }
        }
    }

    public static void loadContainer(ValueInput input, NonNullList<ItemStack> slots) {
        slots.clear();
        var items = LegacySlots.forList(input, "Items", slots.size());
        for (var entry : items.listOrEmpty("Items", SLOTTED)) {
            if (entry.isValidInContainer(slots.size())) {
                slots.set(entry.slot(), entry.stack());
            }
        }
    }
}
