package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.item.ItemModelSwitcher;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.google.common.collect.Lists;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

public class BlockEntityModelSwitcher extends BlockEntityBase {
    public static final String INFO_LIST = "InfoList";
    public static final String ENTITY_UUID = "EntityUuid";
    public static final String LIST_INDEX = "ListIndex";
    public static final String POWERED = "Powered";
    public static final int MAX_ROWS = 1024;
    private static final Codec<List<ModeInfo>> ROWS = ModeInfo.CODEC.listOf(0, MAX_ROWS);

    private List<ModeInfo> infoList = Lists.newArrayList();
    private boolean isPowered;
    private @Nullable UUID uuid;
    private int index;

    public BlockEntityModelSwitcher(BlockPos pWorldPosition, BlockState pBlockState) {
        super(InitBlocks.MODEL_SWITCHER_BE, pWorldPosition, pBlockState);
    }

    @Override
    protected void applyImplicitComponents(DataComponentGetter components) {
        super.applyImplicitComponents(components);
        // setPlacedBy 会把绑定与列表读入方块字段，不能再把整份旧配置挂在附加组件里。
        components.get(InitDataComponent.STORAGE_DATA_TAG);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store(INFO_LIST, ROWS, infoList);
        if (this.uuid != null) {
            output.store(ENTITY_UUID, UUIDUtil.CODEC, this.uuid);
        }
        output.putInt(LIST_INDEX, this.index);
        output.putBoolean(POWERED, this.isPowered);
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        var raw = LegacyRecord.source(input);
        uuid = raw == null ? input.read(ENTITY_UUID, UUIDUtil.CODEC).orElse(null) : LegacyRecord.uuid(raw, ENTITY_UUID);
        boolean valid = raw == null || validData(raw);
        var rows = valid ? input.read(INFO_LIST, ROWS).orElse(List.of()) : List.<ModeInfo>of();
        // 列表解码的部分结果会改变行号。保留仍有效的绑定，等待玩家重新设置，不能套用错行。
        if (raw != null && (!valid || raw.getListOrEmpty(INFO_LIST).size() != rows.size()
                || raw.contains(ENTITY_UUID) && uuid == null)) {
            holdFields(raw, INFO_LIST, LIST_INDEX, ENTITY_UUID, POWERED);
            infoList = Lists.newArrayList();
            index = 0;
        } else {
            infoList = Lists.newArrayList(rows);
            index = input.getIntOr(LIST_INDEX, 0);
        }
        this.isPowered = input.getBooleanOr(POWERED, false);
    }

    private static boolean validData(CompoundTag data) {
        if (data.contains(LIST_INDEX) && !LegacyRecord.integer(data.get(LIST_INDEX), -1, MAX_ROWS - 1)
                || data.contains(POWERED) && !LegacyRecord.integer(data.get(POWERED), 0, 1)) return false;
        if (!data.contains(INFO_LIST)) return true;
        if (!(data.get(INFO_LIST) instanceof ListTag list) || list.size() > MAX_ROWS
                || LegacyRecord.remainingBytes(list, 767 * 1024) < 0) {
            return false;
        }
        for (var entry : list) {
            if (!(entry instanceof CompoundTag row) || !LegacyRecord.validId(row.getStringOr("model_id", ""))
                    || !LegacyRecord.safeText(row.getStringOr("text", ""))) return false;
        }
        return true;
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (this.level instanceof ServerLevel serverLevel) {
            ItemStack itemStack = ItemModelSwitcher.blockEntityToItemStack(serverLevel.registryAccess(), this);
            Block.popResource(serverLevel, pos, itemStack);
        }
    }

    @Nullable
    public UUID getUuid() {
        return uuid;
    }

    public int getIndex() {
        return index;
    }

    public void setIndex(int index) {
        this.index = index;
        this.refresh();
    }

    public boolean isPowered() {
        return isPowered;
    }

    public void setPowered(boolean powered) {
        this.isPowered = powered;
        // 断电不会切换模型，但仍需记录，避免重载后漏掉下一次通电。
        this.setChanged();
    }

    @Nullable
    public ModeInfo getModelInfo() {
        if (0 <= index && index < infoList.size()) {
            return infoList.get(this.index);
        }
        return null;
    }

    public List<ModeInfo> getInfoList() {
        return infoList;
    }

    public static boolean canSave(List<ModeInfo> rows) {
        if (rows.size() > MAX_ROWS) return false;
        for (var row : rows) {
            if (!LegacyRecord.validId(row.modelId.toString()) || !LegacyRecord.safeText(row.text)) return false;
        }
        // 只在提交编辑时计算。为绑定、索引和红石状态预留空间，保证保存后可重新读入。
        return ROWS.encodeStart(NbtOps.INSTANCE, rows).result()
                .filter(tag -> LegacyRecord.remainingBytes(tag, 767 * 1024) >= 0).isPresent();
    }

    public void setInfoList(List<ModeInfo> infoList) {
        if (!canSave(infoList)) return;
        this.infoList = infoList;
        this.refresh();
    }

    public static final class ModeInfo {
        public static final Codec<ModeInfo> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("model_id").forGetter(ModeInfo::getModelId),
                Codec.STRING.fieldOf("text").forGetter(ModeInfo::getText),
                Direction.CODEC.fieldOf("direction").forGetter(ModeInfo::getDirection)
        ).apply(instance, ModeInfo::new));

        public static final StreamCodec<ByteBuf, ModeInfo> MODE_INFO_STREAM_CODEC = StreamCodec.composite(
                Identifier.STREAM_CODEC, ModeInfo::getModelId,
                ByteBufCodecs.STRING_UTF8, ModeInfo::getText,
                Direction.STREAM_CODEC, ModeInfo::getDirection,
                ModeInfo::new
        );

        private Identifier modelId;
        private String text;
        private Direction direction;

        public ModeInfo(Identifier modelId, String text, Direction direction) {
            this.modelId = modelId;
            this.text = text;
            this.direction = direction;
        }

        public Identifier getModelId() {
            return modelId;
        }

        public void setModelId(Identifier modelId) {
            this.modelId = modelId;
        }

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }

        public Direction getDirection() {
            return direction;
        }

        public void setDirection(Direction direction) {
            this.direction = direction;
        }
    }
}
