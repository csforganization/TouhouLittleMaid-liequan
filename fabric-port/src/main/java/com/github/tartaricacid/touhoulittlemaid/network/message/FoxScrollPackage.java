package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.network.client.FoxScrollPackageProxy;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record FoxScrollPackage(Map<String, List<FoxScrollData>> data) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<FoxScrollPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("fox_scroll"));

    private static final int MAX_ROWS = 1024;
    private static final int MAX_BYTES = 512 * 1024;

    public static final StreamCodec<RegistryFriendlyByteBuf, List<FoxScrollData>> LIST_STREAM_CODEC = ByteBufCodecs.collection(
            ArrayList::new,
            FoxScrollData.FOX_SCROLL_DATA_STREAM_CODEC,
            MAX_ROWS
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, Map<String, List<FoxScrollData>>> BYTE_BUF_MAP_STREAM_CODEC = ByteBufCodecs.map(
            HashMap::new,
            ByteBufCodecs.STRING_UTF8,
            LIST_STREAM_CODEC,
            MAX_ROWS
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, FoxScrollPackage> STREAM_CODEC = StreamCodec.composite(
            BYTE_BUF_MAP_STREAM_CODEC,
            FoxScrollPackage::data,
            FoxScrollPackage::new
    );

    public record Batch(FoxScrollPackage message, int end) {}

    /** 保持原协议。只在使用时读取一批位置，每行按组件实际编码长度和维度名预留空间。 */
    public static Batch batch(RegistryAccess access, List<MaidInfo> rows, int start) {
        Map<String, List<FoxScrollData>> data = new HashMap<>();
        int bytes = 5;
        int end = start;
        var scratch = new RegistryFriendlyByteBuf(Unpooled.buffer(256, 4096), access);
        try {
            while (end < rows.size() && end - start < MAX_ROWS) {
                var info = rows.get(end);
                if (!LegacyRecord.validId(info.dimension())) {
                    end++;
                    continue;
                }
                var name = MaidInfo.networkName(info.name(), scratch);
                int cost = 18 + scratch.readableBytes(); // BlockPos 和时间戳最多占 18 字节
                // Identifier 的合法字符均为 ASCII，两个集合长度和字符串长度都按最大 VarInt 预留。
                if (!data.containsKey(info.dimension())) cost += 10 + info.dimension().length();
                if (bytes + cost > MAX_BYTES) break;
                data.computeIfAbsent(info.dimension(), unused -> new ArrayList<>())
                        .add(new FoxScrollData(info.chunkPos(), name, info.timestamp()));
                bytes += cost;
                end++;
            }
        } finally {
            scratch.release();
        }
        return new Batch(new FoxScrollPackage(data), end);
    }

    public static void handle(FoxScrollPackage message, ClientPlayNetworking.Context context) {
        context.client().execute(() -> FoxScrollPackageProxy.handle(message));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public record FoxScrollData(BlockPos pos, Component name, long timestamp) {
        public static final StreamCodec<RegistryFriendlyByteBuf, FoxScrollData> FOX_SCROLL_DATA_STREAM_CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, FoxScrollData::pos,
                ComponentSerialization.STREAM_CODEC, FoxScrollData::name,
                ByteBufCodecs.VAR_LONG, FoxScrollData::timestamp,
                FoxScrollData::new);
    }
}
