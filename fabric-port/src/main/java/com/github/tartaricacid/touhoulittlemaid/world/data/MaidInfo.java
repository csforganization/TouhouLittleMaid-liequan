package com.github.tartaricacid.touhoulittlemaid.world.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;

import java.util.Optional;
import java.util.UUID;

public record MaidInfo(String dimension, BlockPos chunkPos, UUID ownerId, UUID entityId, long timestamp,
                       Component name, Optional<UUID> maidId) {
    public MaidInfo(String dimension, BlockPos chunkPos, UUID ownerId, UUID entityId, long timestamp, Component name) {
        this(dimension, chunkPos, ownerId, entityId, timestamp, name, Optional.empty());
    }

    /** 只限制卷轴和备份列表的显示。复杂悬浮文本不能撑爆整包，存档中保留原始组件。 */
    public static Component networkName(Component original, RegistryFriendlyByteBuf scratch) {
        scratch.clear();
        String plain = "";
        try {
            plain = original.getString(129);
            if (plain.length() <= 128) {
                ComponentSerialization.STREAM_CODEC.encode(scratch, original);
                return original;
            }
        } catch (RuntimeException | LinkageError | StackOverflowError ignored) {
            // 超出缓冲区或组件的编解码器不可用。丢弃部分编码，继续处理其他行。
        }
        if (plain.length() > 128) {
            int end = Character.isHighSurrogate(plain.charAt(126)) ? 126 : 127;
            plain = plain.substring(0, end) + "…";
        }
        var fallback = Component.literal(plain.isEmpty() ? "?" : plain);
        scratch.clear();
        ComponentSerialization.STREAM_CODEC.encode(scratch, fallback);
        return fallback;
    }

    public static final Codec<MaidInfo> MAID_INFO_CODEC = RecordCodecBuilder.create(ins -> ins.group(
            Codec.STRING.fieldOf("Dimension").forGetter(o -> o.dimension),
            BlockPos.CODEC.fieldOf("ChunkPos").forGetter(o -> o.chunkPos),
            UUIDUtil.CODEC.fieldOf("OwnerId").forGetter(o -> o.ownerId),
            UUIDUtil.CODEC.fieldOf("MaidId").forGetter(o -> o.entityId),
            Codec.LONG.fieldOf("Timestamp").forGetter(o -> o.timestamp),
            ComponentSerialization.CODEC.fieldOf("Name").forGetter(o -> o.name)
    ).apply(ins, MaidInfo::new));
    public static final Codec<MaidInfo> TOMBS_STONE_CODEC = RecordCodecBuilder.create(ins -> ins.group(
            Codec.STRING.fieldOf("Dimension").forGetter(o -> o.dimension),
            BlockPos.CODEC.fieldOf("ChunkPos").forGetter(o -> o.chunkPos),
            UUIDUtil.CODEC.fieldOf("OwnerId").forGetter(o -> o.ownerId),
            UUIDUtil.CODEC.fieldOf("TombstoneId").forGetter(o -> o.entityId),
            Codec.LONG.fieldOf("Timestamp").forGetter(o -> o.timestamp),
            ComponentSerialization.CODEC.fieldOf("Name").forGetter(o -> o.name),
            UUIDUtil.CODEC.optionalFieldOf("MaidId").forGetter(MaidInfo::maidId)
    ).apply(ins, MaidInfo::new));

}
