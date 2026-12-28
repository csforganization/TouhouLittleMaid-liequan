package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;

import static net.minecraft.world.item.component.CustomData.COMPOUND_TAG_CODEC;

public class BlockEntityStatue extends BlockEntityBase {
    private static final String STATUE_SIZE_TAG = "StatueSize";
    private static final String CORE_BLOCK_TAG = "CoreBlock";
    private static final String CORE_BLOCK_POS_TAG = "CoreBlockPos";
    private static final String ALL_BLOCKS_TAG = "AllBlocks";
    private static final String EXTRA_MAID_DATA = "ExtraMaidData";

    private Size size = Size.SMALL;
    private boolean isCoreBlock = false;
    private BlockPos coreBlockPos = BlockPos.ZERO;
    private List<BlockPos> allBlocks = List.of();
    @Nullable private Tag invalidBlocks;
    private @Nullable CompoundTag extraMaidData = null;

    public BlockEntityStatue(BlockPos blockPos, BlockState blockState) {
        super(InitBlocks.STATUE_BE, blockPos, blockState);
    }

    public void setAllData(Size size, boolean isCoreBlock, BlockPos coreBlockPos,
                           List<BlockPos> allBlocks, @Nullable CompoundTag extraData) {
        this.size = size;
        this.isCoreBlock = isCoreBlock;
        this.coreBlockPos = coreBlockPos;
        this.allBlocks = List.copyOf(allBlocks);
        this.invalidBlocks = null;
        this.extraMaidData = extraData;
        this.refresh();
    }

    @Override
    public void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store(STATUE_SIZE_TAG, Size.CODEC, size);
        output.putBoolean(CORE_BLOCK_TAG, isCoreBlock);
        output.store(CORE_BLOCK_POS_TAG, BlockPos.CODEC, coreBlockPos);
        if (invalidBlocks != null) output.store(ALL_BLOCKS_TAG, ExtraCodecs.NBT, invalidBlocks.copy());
        else output.store(ALL_BLOCKS_TAG, BlockPos.CODEC.listOf(), allBlocks);
        if (extraMaidData != null) {
            output.store(EXTRA_MAID_DATA, COMPOUND_TAG_CODEC, extraMaidData);
        }
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        var source = LegacyRecord.source(input);
        var decodedSize = input.read(STATUE_SIZE_TAG, Size.CODEC).orElse(null);
        var center = source == null ? input.read(CORE_BLOCK_POS_TAG, BlockPos.CODEC).orElse(null)
                : LegacyRecord.point(source.get(CORE_BLOCK_POS_TAG));
        boolean valid = source == null || (!source.contains(STATUE_SIZE_TAG) || decodedSize != null)
                && (!source.contains(CORE_BLOCK_TAG) || LegacyRecord.integer(source.get(CORE_BLOCK_TAG), 0, 1))
                && (!source.contains(CORE_BLOCK_POS_TAG) || center != null);
        if (!valid) holdFields(source, STATUE_SIZE_TAG, CORE_BLOCK_TAG, CORE_BLOCK_POS_TAG);
        this.size = decodedSize == null ? Size.SMALL : decodedSize;
        this.isCoreBlock = valid && center != null && input.getBooleanOr(CORE_BLOCK_TAG, false);
        this.coreBlockPos = valid && center != null ? center : worldPosition;
        var raw = source == null ? null : source.get(ALL_BLOCKS_TAG);
        // 先判断长度，禁止为错误列表创建大量 BlockPos。原列表仍按原类型写回存档。
        this.invalidBlocks = raw != null && (!(raw instanceof ListTag list) || list.size() > size.volume()
                || !list.stream().allMatch(LegacyRecord::validPoint)) ? raw : null;
        this.allBlocks = invalidBlocks != null ? List.of()
                : input.read(ALL_BLOCKS_TAG, BlockPos.CODEC.listOf(0, size.volume())).orElse(List.of());
        this.extraMaidData = readPreview(input, EXTRA_MAID_DATA);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        // 拆除完全由服务端决定。损坏的坐标表、超大外观数据不能使区块同步失败。
        if (invalidBlocks == null && (extraMaidData == null || LegacyRecord.networkable(extraMaidData))) {
            return super.getUpdateTag(registries);
        }
        var result = new CompoundTag();
        result.putString(STATUE_SIZE_TAG, size.getSerializedName());
        result.putBoolean(CORE_BLOCK_TAG, isCoreBlock);
        result.store(CORE_BLOCK_POS_TAG, BlockPos.CODEC, coreBlockPos);
        if (invalidBlocks == null) result.store(ALL_BLOCKS_TAG, BlockPos.CODEC.listOf(), allBlocks);
        if (extraMaidData != null && LegacyRecord.networkable(extraMaidData)) {
            result.put(EXTRA_MAID_DATA, extraMaidData.copy());
        }
        return result;
    }

    public Size getSize() {
        return size;
    }

    public boolean isCoreBlock() {
        return isCoreBlock;
    }

    public BlockPos getCoreBlockPos() {
        return coreBlockPos;
    }

    public List<BlockPos> getAllBlocks() {
        return allBlocks;
    }

    @Nullable
    public CompoundTag getExtraMaidData() {
        return extraMaidData;
    }

    public enum Size implements StringRepresentable {
        // 雕像的尺寸
        TINY(0.5f, new Vec3i(1, 1, 1)),
        SMALL(1.0f, new Vec3i(1, 2, 1)),
        MIDDLE(2.0f, new Vec3i(2, 4, 2)),
        BIG(3.0f, new Vec3i(3, 6, 3));

        public static final Codec<Size> CODEC = StringRepresentable.fromEnum(Size::values);

        private final float scale;
        private final Vec3i dimension;

        Size(float scale, Vec3i dimension) {
            this.scale = scale;
            this.dimension = dimension;
        }

        public int volume() {
            return dimension.getX() * dimension.getY() * dimension.getZ();
        }

        // 与 ItemChisel.checkBlocks 的四个朝向一致。原始坐标不可信，差值必须先提升到 long。
        public boolean contains(BlockPos origin, BlockPos target, Direction facing) {
            long dx = (long) target.getX() - origin.getX();
            long dy = (long) target.getY() - origin.getY();
            long dz = (long) target.getZ() - origin.getZ();
            if (facing == Direction.NORTH || facing == Direction.EAST) dx = -dx;
            if (facing == Direction.SOUTH || facing == Direction.EAST) dz = -dz;
            return dx >= 0 && dx < dimension.getX() && dy >= 0 && dy < dimension.getY()
                    && dz >= 0 && dz < dimension.getZ();
        }

        public float getScale() {
            return scale;
        }

        public Vec3i getDimension() {
            return dimension;
        }

        @Override
        public String getSerializedName() {
            return this.name().toLowerCase(Locale.ENGLISH);
        }
    }
}
