package com.github.tartaricacid.touhoulittlemaid.blockentity;

import cn.sh1rocu.touhoulittlemaid.util.neoforge.ValueInputUtil;
import cn.sh1rocu.touhoulittlemaid.util.neoforge.ValueOutputUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipeSerializer;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.inventory.handler.AltarItemHandler;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacySlots;
import com.github.tartaricacid.touhoulittlemaid.util.PosListData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import javax.annotation.Nullable;

public class BlockEntityAltar extends BlockEntityBase {
    private static final String STORAGE_ITEM = "StorageItem";
    private static final String IS_RENDER = "IsRender";
    private static final String CAN_PLACE_ITEM = "CanPlaceItem";
    private static final String STORAGE_STATE_ID = "StorageBlockStateId";
    private static final String DIRECTION = "Direction";
    private static final String STORAGE_BLOCK_LIST = "StorageBlockList";
    private static final String CAN_PLACE_ITEM_POS_LIST = "CanPlaceItemPosList";

    public final ItemStacksResourceHandler handler = new AltarItemHandler();

    private boolean isRender = false;
    private boolean canPlaceItem = false;
    private BlockState storageState = Blocks.AIR.defaultBlockState();
    private PosListData blockPosList = new PosListData();
    private PosListData canPlaceItemPosList = new PosListData();
    private Direction direction = Direction.SOUTH;

    public BlockEntityAltar(BlockPos blockPos, BlockState blockState) {
        super(InitBlocks.ALTAR_BE, blockPos, blockState);
    }

    public void setData(
            BlockState storageState, boolean isRender,
            boolean canPlaceItem, Direction direction,
            PosListData blockPosList, PosListData canPlaceItemPosList
    ) {
        this.isRender = isRender;
        this.canPlaceItem = canPlaceItem;
        this.storageState = storageState;
        this.direction = direction;
        this.blockPosList = blockPosList;
        this.canPlaceItemPosList = canPlaceItemPosList;
        refresh();
    }

    @Override
    public void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putBoolean(IS_RENDER, isRender);
        output.putBoolean(CAN_PLACE_ITEM, canPlaceItem);
        output.store(STORAGE_STATE_ID, BlockState.CODEC, storageState);
        ValueOutputUtil.putChild(output, STORAGE_ITEM, handler);
        output.store(DIRECTION, Direction.CODEC, direction);
        ValueOutputUtil.putChild(output, STORAGE_BLOCK_LIST, blockPosList);
        ValueOutputUtil.putChild(output, CAN_PLACE_ITEM_POS_LIST, canPlaceItemPosList);
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        handler.deserialize(LegacySlots.blockStorage(input, STORAGE_ITEM));
        // 建造时多个祭坛方块共用两张位置表。读档或 /data 修改其中一个方块时不能清空相邻方块的表。
        blockPosList = new PosListData();
        canPlaceItemPosList = new PosListData();
        var raw = LegacyRecord.source(input);
        var material = readMaterial(input, raw);
        var facing = input.read(DIRECTION, Direction.CODEC).orElse(null);
        boolean flags = raw == null || (!raw.contains(DIRECTION) || facing != null)
                && (!raw.contains(IS_RENDER) || LegacyRecord.integer(raw.get(IS_RENDER), 0, 1))
                && (!raw.contains(CAN_PLACE_ITEM) || LegacyRecord.integer(raw.get(CAN_PLACE_ITEM), 0, 1));
        boolean valid = flags && material != null && (facing == null || facing.getAxis().isHorizontal())
                && readStructure(input, raw);
        storageState = material == null ? Blocks.AIR.defaultBlockState() : material;
        direction = valid && facing != null ? facing : Direction.SOUTH;
        isRender = valid && input.getBooleanOr(IS_RENDER, false);
        canPlaceItem = valid && input.getBooleanOr(CAN_PLACE_ITEM, false);
        if (!valid) {
            blockPosList.getData().clear();
            canPlaceItemPosList.getData().clear();
            if (raw != null) holdFields(raw, IS_RENDER, CAN_PLACE_ITEM, STORAGE_STATE_ID, DIRECTION,
                    STORAGE_BLOCK_LIST, CAN_PLACE_ITEM_POS_LIST);
        }
    }

    private static @Nullable BlockState readMaterial(ValueInput input, @Nullable CompoundTag raw) {
        if (raw != null && !raw.contains(STORAGE_STATE_ID)) return Blocks.AIR.defaultBlockState();
        if (raw != null && (!(raw.get(STORAGE_STATE_ID) instanceof CompoundTag state)
                || !LegacyRecord.validId(state.getStringOr("Name", "")) || !LegacyRecord.networkable(state))) return null;
        try {
            var state = input.read(STORAGE_STATE_ID, BlockState.CODEC).orElse(null);
            if (state == null || state.hasBlockEntity()) return null;
            if (raw != null) {
                var material = raw.getCompoundOrEmpty(STORAGE_STATE_ID);
                var id = Identifier.tryParse(material.getStringOr("Name", ""));
                if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).equals(id)) return null;
                if (material.contains("Properties")) {
                    if (!(material.get("Properties") instanceof CompoundTag properties)) return null;
                    for (var field : properties.entrySet()) {
                        var key = state.getBlock().getStateDefinition().getProperty(field.getKey());
                        if (key == null || !(field.getValue() instanceof StringTag text)
                                || !state.getValue(key).equals(key.getValue(text.value()).orElse(null))) return null;
                    }
                }
            }
            return state;
        } catch (RuntimeException | LinkageError | StackOverflowError unreadable) {
            return null;
        }
    }

    private boolean readStructure(ValueInput input, @Nullable CompoundTag raw) {
        if (raw == null) {
            ValueInputUtil.readChild(input, STORAGE_BLOCK_LIST, blockPosList);
            ValueInputUtil.readChild(input, CAN_PLACE_ITEM_POS_LIST, canPlaceItemPosList);
        } else if (!blockPosList.readPositions(raw.get(STORAGE_BLOCK_LIST), PosListData.MAX_SIZE)
                || !canPlaceItemPosList.readPositions(raw.get(CAN_PLACE_ITEM_POS_LIST), AltarRecipeSerializer.MAX_INGREDIENTS)) {
            return false;
        }
        var blocks = blockPosList.getData();
        var posts = canPlaceItemPosList.getData();
        if (blocks.isEmpty() && posts.isEmpty()) return true;
        if (!blocks.contains(worldPosition) || posts.size() != AltarRecipeSerializer.MAX_INGREDIENTS
                || !blocks.containsAll(posts)) return false;
        int y = posts.getFirst().getY();
        for (var post : posts) if (post.getY() != y) return false;
        int bases = 0;
        for (var pos : blocks) if (pos.getY() == y - 2) bases++;
        return bases == 8 && input.getBooleanOr(CAN_PLACE_ITEM, false) == posts.contains(worldPosition);
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        ItemStack stack = ItemUtil.getStack(handler, 0);
        if (!stack.isEmpty() && this.level != null) {
            Block.popResource(this.level, pos.offset(0, 1, 0), stack);
        }
    }

    public boolean isRender() {
        return isRender;
    }

    public boolean isCanPlaceItem() {
        return canPlaceItem;
    }

    public BlockState getStorageState() {
        return storageState;
    }

    public PosListData getBlockPosList() {
        return blockPosList;
    }

    public PosListData getCanPlaceItemPosList() {
        return canPlaceItemPosList;
    }

    public ItemStack getStorageItem() {
        if (canPlaceItem) {
            return ItemUtil.getStack(handler, 0);
        }
        return ItemStack.EMPTY;
    }

    public Direction getDirection() {
        return direction;
    }
}
