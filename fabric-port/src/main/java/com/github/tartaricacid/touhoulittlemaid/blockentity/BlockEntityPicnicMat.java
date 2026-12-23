package com.github.tartaricacid.touhoulittlemaid.blockentity;

import cn.sh1rocu.touhoulittlemaid.util.neoforge.ValueInputUtil;
import cn.sh1rocu.touhoulittlemaid.util.neoforge.ValueOutputUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.inventory.handler.PicnicMatItemHandler;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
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
    private BlockPos centerPos = BlockPos.ZERO;

    public BlockEntityPicnicMat(BlockPos pos, BlockState blockState) {
        super(InitBlocks.PICNIC_MAT_BE, pos, blockState);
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
        centerPos = input.read(CENTER_POS, BlockPos.CODEC).orElse(BlockPos.ZERO);
        ValueInputUtil.readChild(input, STORAGE_ITEM, this.handler);

        Arrays.fill(this.sitIds, Util.NIL_UUID);
        input.read(SIT_IDS, UUIDUtil.CODEC.listOf()).ifPresent(ids -> {
            for (int i = 0; i < ids.size() && i < this.sitIds.length; i++) {
                this.sitIds[i] = ids.get(i);
            }
        });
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
