package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.block.BlockMaidBed;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public class BlockEntityMaidBed extends BlockEntityBase {
    private static final String COLOR_TAG = "BedColor";
    private DyeColor color = DyeColor.PINK;

    public BlockEntityMaidBed(BlockPos blockPos, BlockState blockState) {
        super(InitBlocks.MAID_BED_BE, blockPos, blockState);
    }

    public void setColor(DyeColor color) {
        this.color = color;
        this.refresh();
    }

    @Override
    public void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store(COLOR_TAG, DyeColor.CODEC, this.color);
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        var value = input.read(COLOR_TAG, DyeColor.CODEC).orElse(null);
        if (value == null) {
            var raw = LegacyRecord.source(input);
            if (raw != null && raw.contains(COLOR_TAG)) holdFields(raw, COLOR_TAG);
            value = getBlockState().getBlock() instanceof BlockMaidBed bed ? bed.getColor() : DyeColor.PINK;
        }
        this.color = value;
    }

    public DyeColor getColor() {
        return color;
    }
}
