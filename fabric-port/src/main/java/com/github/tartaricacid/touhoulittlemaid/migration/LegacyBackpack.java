package com.github.tartaricacid.touhoulittlemaid.migration;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.FurnaceBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.data.BackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidBackpackManager;
import net.minecraft.world.level.storage.TagValueInput;

import javax.annotation.Nullable;

/** 1.0.24 的背包附件只保存非空物品，熔炉用同序的 ItemSlots 表示空槽。 */
public final class LegacyBackpack {
    private LegacyBackpack() {}

    public static final String KEY = "touhou_little_maid:backpack_state";
    public static final String FURNACE = "touhou_little_maid:furnace_backpack";
    public static final String TANK = "touhou_little_maid:tank";

    /** 读档和迁移预检共用同一转换。只变更副本，物品的组件与 Fabric 流体单位原样保留。 */
    @Nullable
    static CompoundTag convert(String type, CompoundTag old) {
        boolean furnace = FURNACE.equals(type);
        if (!furnace && !TANK.equals(type)) return null;
        if (!(old.get("Items") instanceof ListTag items)) return null;
        int size = furnace ? 3 : 2;
        int[] slots = old.getIntArray("ItemSlots").orElse(null);
        if (items.size() > size || old.contains("ItemSlots") && (slots == null || slots.length != items.size())) return null;
        var result = new CompoundTag();
        var output = new ListTag();
        int used = 0;
        for (int i = 0; i < items.size(); i++) {
            // 液体背包没有记录槽号，依旧版 fromItemList 以写出顺序装回，不触发装桶动作。
            int slot = slots == null ? i : slots[i];
            if (slot < 0 || slot >= size || (used & (1 << slot)) != 0
                    || !(items.get(i) instanceof CompoundTag item) || !item.contains("id")) return null;
            used |= 1 << slot;
            var entry = item.copy();
            entry.putByte("Slot", (byte) slot);
            output.add(entry);
        }
        result.put("Items", output);
        if (furnace) {
            result.putInt("lit_time", old.getIntOr("BurnTime", 0));
            result.putInt("cooking_progress", old.getIntOr("CookTime", 0));
            result.putInt("cooking_total_time", old.getIntOr("CookTimeTotal", 200));
        } else {
            if (!(old.get("Tanks") instanceof CompoundTag fluid)) return null;
            result.put("fluid", fluid.copy());
        }
        return result;
    }

    /** 只修改已通过校验、尚未提交的载体副本，原服没有记录的燃料总时长与实体读档一致。 */
    static void upgradeCarrier(ServerLevel level, CompoundTag tag, LegacyAudit audit) {
        var data = tag.getCompoundOrEmpty(LegacyAudit.ATTACHMENTS);
        var old = data.getCompoundOrEmpty(KEY);
        if (!old.isEmpty()) {
            var type = data.getCompoundOrEmpty(BackpackData.KEY).getStringOr("type", "");
            var state = convert(type, old);
            if (state == null) throw new IllegalArgumentException("backpack");
            var updated = new CompoundTag();
            if (FURNACE.equals(type)) {
                int duration = state.getIntOr("lit_time", 0);
                for (var entry : state.getListOrEmpty("Items")) {
                    if (entry instanceof CompoundTag item && item.getIntOr("Slot", -1) == 1) {
                        var fuel = ItemStack.CODEC.parse(audit.ops, item).getOrThrow();
                        duration = Math.max(duration, level.fuelValues().burnDuration(fuel));
                    }
                }
                state.putInt("lit_duration", duration);
                updated.put("furnace", state);
            } else {
                updated.put("tank", state);
            }
            tag.put(MaidBackpackManager.STATE_TAG, updated);
        }
        data.remove(KEY);
    }

    public static void read(EntityMaid maid, boolean currentState) {
        var old = maid.getAttached(InitDataAttachment.LEGACY_BACKPACK);
        if (old == null) return;
        if (old.isEmpty()) {
            maid.removeAttached(InitDataAttachment.LEGACY_BACKPACK);
            return;
        }
        if (currentState) return;
        BackpackData backpack = maid.getAttached(InitDataAttachment.BACKPACK);
        if (backpack == null) return;
        var state = convert(backpack.type(), old);
        if (state == null) return;
        var input = TagValueInput.create(ProblemReporter.DISCARDING, maid.registryAccess(), state);
        if (backpack.type().equals(FURNACE)) {
            var furnace = maid.getBackpackManager().getFurnaceData();
            furnace.read(input);
            var data = furnace.getDataAccess();
            // 旧格式没有燃料总时长。至少等于剩余时间，即使最后一份燃料已经消耗。
            data.set(FurnaceBackpackData.DURATION, Math.max(data.get(FurnaceBackpackData.LIT),
                    maid.level().fuelValues().burnDuration(furnace.getItem(1))));
        } else {
            maid.getBackpackManager().getTankData().read(input);
        }
        maid.removeAttached(InitDataAttachment.LEGACY_BACKPACK);
    }
}
