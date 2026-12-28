package com.github.tartaricacid.touhoulittlemaid.blockentity;

import cn.sh1rocu.touhoulittlemaid.util.neoforge.ValueOutputUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.block.BlockPicnicMat;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.inventory.handler.PicnicMatItemHandler;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacySlots;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.Arrays;
import java.util.UUID;

public class BlockEntityPicnicMat extends BlockEntityBase {
    private static final String CENTER_POS = "CenterPos";
    private static final String STORAGE_ITEM = "StorageItem";
    private static final String SIT_IDS = "SitIds";

    private final ItemStacksResourceHandler handler = new PicnicMatItemHandler();
    private final UUID[] sitIds = new UUID[]{
            Util.NIL_UUID, Util.NIL_UUID,
            Util.NIL_UUID, Util.NIL_UUID
    };
    private BlockPos centerPos;

    public BlockEntityPicnicMat(BlockPos pos, BlockState blockState) {
        super(InitBlocks.PICNIC_MAT_BE, pos, blockState);
        centerPos = pos;
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store(CENTER_POS, BlockPos.CODEC, centerPos);
        ValueOutputUtil.putChild(output, STORAGE_ITEM, handler);
        output.store(SIT_IDS, UUIDUtil.CODEC.listOf(), Arrays.asList(sitIds));
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        handler.deserialize(LegacySlots.blockStorage(input, STORAGE_ITEM));
        Arrays.fill(this.sitIds, Util.NIL_UUID);
        var raw = LegacyRecord.source(input);
        var center = raw == null ? input.read(CENTER_POS, BlockPos.CODEC).orElse(null)
                : LegacyRecord.point(raw.get(CENTER_POS));
        boolean local = center != null && center.getY() == worldPosition.getY()
                && Math.abs((long) center.getX() - worldPosition.getX()) <= 2
                && Math.abs((long) center.getZ() - worldPosition.getZ()) <= 2
                && (!getBlockState().getValue(BlockPicnicMat.PART).isCenter() || center.equals(worldPosition));
        centerPos = local ? center : worldPosition;
        if (raw == null) {
            input.read(SIT_IDS, UUIDUtil.CODEC.listOf(0, sitIds.length)).ifPresent(ids -> {
                for (int i = 0; i < ids.size(); i++) sitIds[i] = ids.get(i);
            });
            return;
        }
        if (!local && raw.contains(CENTER_POS)) holdFields(raw, CENTER_POS);
        if (!raw.contains(SIT_IDS)) return;
        if (raw.get(SIT_IDS) instanceof ListTag ids && ids.size() <= sitIds.length) {
            boolean valid = true;
            for (int i = 0; i < ids.size(); i++) {
                var uuid = LegacyRecord.uuid(ids.get(i));
                if (uuid != null) sitIds[i] = uuid;
                else valid = false;
            }
            if (!valid) holdFields(raw, SIT_IDS);
        } else holdFields(raw, SIT_IDS);
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        // 完整野餐垫的篮子只装中心库存。残缺旧边块若另有实物，拆下时原样掉落，不额外生成篮子。
        if (level instanceof ServerLevel server && !state.getValue(BlockPicnicMat.PART).isCenter()) {
            for (int i = 0; i < handler.size(); i++) {
                var stack = getStorageItem(i);
                if (!stack.isEmpty()) Block.popResource(server, pos, stack);
            }
        }
    }

    public void setCenterPos(BlockPos centerPos) {
        this.centerPos = centerPos;
        this.refresh();
    }

    public void setSitId(int index, UUID uuid) {
        if (index < 0 || index >= 4) {
            return;
        }
        this.sitIds[index] = uuid;
        this.refresh();
    }

    public UUID[] getSitIds() {
        return sitIds;
    }

    public BlockPos getCenterPos() {
        return centerPos;
    }

    public ItemStack getStorageItem(int slotId) {
        return ItemUtil.getStack(handler, slotId);
    }

    public boolean isEmpty(int slotId) {
        return handler.getResource(slotId).isBlank();
    }

    public void setHandler(ResourceHandler<ItemVariant> stackHandler) {
        // 格号决定摆盘位置和取食顺序。铺开篮子时不能像手动投食一样合并或补空格。
        int slots = Math.min(handler.size(), stackHandler.size());
        for (int i = 0; i < slots; i++) {
            handler.set(i, stackHandler.getResource(i), stackHandler.getAmountAsInt(i));
        }
        this.refresh();
    }

    public ItemStacksResourceHandler getHandler() {
        return handler;
    }
}
