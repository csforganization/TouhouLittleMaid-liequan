package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.migration.HeldFields;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import javax.annotation.Nullable;

public abstract class BlockEntityBase extends BlockEntity {
    private @Nullable CompoundTag heldData;

    public BlockEntityBase(BlockEntityType<?> type, BlockPos worldPosition, BlockState blockState) {
        super(type, worldPosition, blockState);
    }

    public void refresh() {
        this.setChanged();
        if (level != null) {
            BlockState state = level.getBlockState(worldPosition);
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        loadHeldData(LegacyRecord.source(input));
    }

    protected final void loadHeldData(@Nullable CompoundTag data) {
        heldData = HeldFields.read(data, LegacyRecord.HELD_BLOCK);
    }

    protected final void holdFields(CompoundTag data, String... keys) {
        heldData = HeldFields.keep(heldData, data, keys);
    }

    /** 旧手办和雕像既可能保存为复合标签，也可能是原版支持的 SNBT 文本。 */
    protected final @Nullable CompoundTag readPreview(ValueInput input, String key) {
        var raw = LegacyRecord.source(input);
        if (raw == null) return input.read(key, CustomData.COMPOUND_TAG_CODEC).orElse(null);
        var value = raw.get(key);
        if (value == null) return null;
        try {
            var parsed = CustomData.COMPOUND_TAG_CODEC.parse(NbtOps.INSTANCE, value).result().orElse(null);
            if (parsed != null) return parsed;
        } catch (RuntimeException | StackOverflowError ignored) {
            // 解析失败的原字段留在服务端，不能把它传给外观渲染器。
        }
        holdFields(raw, key);
        return null;
    }

    protected final void saveHeldFields(ItemStack item) {
        HeldFields.saveItem(item, heldData);
    }

    protected final void restoreHeldFields(ItemStack item) {
        heldData = HeldFields.fromItem(item);
    }

    protected final void copyHeldFields(BlockEntityBase source) {
        heldData = source.heldData == null ? null : source.heldData.copy();
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (heldData != null) output.store(LegacyRecord.HELD_BLOCK, CompoundTag.CODEC, heldData);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = this.saveCustomOnly(registries);
        tag.remove(LegacyRecord.HELD_BLOCK);
        // 神龛、野餐垫和祭坛的更新使用整份方块 NBT，不经过物品的网络编解码器。
        if (tag.get("StorageItem") instanceof CompoundTag storage) {
            var rows = storage.getListOrEmpty("stacks");
            int remaining = 192 * 1024;
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.getCompoundOrEmpty(i);
                if (row.isEmpty()) continue;
                int after = displayBudget(row, remaining);
                if (after >= 0) {
                    remaining = after;
                    continue;
                }
                var display = new CompoundTag();
                String id = row.getStringOr("id", "");
                if (LegacyRecord.validId(id)) {
                    display.putString("id", id);
                    display.putInt("count", row.getIntOr("count", 1));
                }
                rows.set(i, display);
            }
        }
        return tag;
    }

    private static int displayBudget(CompoundTag row, int remaining) {
        if (!row.contains("components")) return remaining - row.sizeInBytes();
        var fields = row.getCompoundOrEmpty("components");
        if (fields.contains("touhou_little_maid:sealed_stack")
                || fields.get("touhou_little_maid:storage_data") instanceof CompoundTag data
                && data.contains(LegacyRecord.HELD_BLOCK)) return -1;
        return LegacyRecord.remainingBytes(row, remaining);
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
