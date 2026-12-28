package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.item.ItemGarageKit;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import static net.minecraft.world.item.component.CustomData.COMPOUND_TAG_CODEC;

public class BlockEntityGarageKit extends BlockEntityBase {
    private static final String EXTRA_DATA = "ExtraData";

    private CompoundTag extraData = new CompoundTag();

    public BlockEntityGarageKit(BlockPos blockPos, BlockState blockState) {
        super(InitBlocks.GARAGE_KIT_BE, blockPos, blockState);
    }

    @Override
    public void saveAdditional(ValueOutput output) {
        output.store(EXTRA_DATA, COMPOUND_TAG_CODEC, extraData);
        super.saveAdditional(output);
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        var data = readPreview(input, EXTRA_DATA);
        extraData = data == null ? new CompoundTag() : data;
    }

    @Override
    protected void applyImplicitComponents(DataComponentGetter components) {
        super.applyImplicitComponents(components);
        components.get(InitDataComponent.MAID_INFO);
        components.get(InitDataComponent.STORAGE_DATA_TAG);
    }

    public void storeIn(ItemStack item) {
        item.set(InitDataComponent.MAID_INFO, CustomData.of(extraData));
        saveHeldFields(item);
    }

    public void loadFrom(ItemStack item) {
        restoreHeldFields(item);
        setExtraData(ItemGarageKit.getMaidData(item).copyTag());
    }

    public void firedFrom(BlockEntityStatue statue) {
        copyHeldFields(statue);
        var data = statue.getExtraMaidData();
        if (data != null) setExtraData(data);
        else setChanged();
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return LegacyRecord.networkable(extraData) ? super.getUpdateTag(registries) : new CompoundTag();
    }

    public void setExtraData(CompoundTag extraData) {
        this.extraData = extraData;
        this.refresh();
    }

    public CompoundTag getExtraData() {
        return extraData;
    }
}
