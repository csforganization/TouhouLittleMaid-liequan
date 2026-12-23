package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Point;
import com.github.tartaricacid.touhoulittlemaid.network.client.GomokuClientPackageProxy;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record GomokuClientPackage(BlockPos pos, List<byte[]> chessData, Point point,
                                  int count, UUID requestId) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<GomokuClientPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("gomoku_to_client"));
    public static final StreamCodec<ByteBuf, List<byte[]>> BYTE_BUF_LIST_STREAM_CODEC = ByteBufCodecs.collection(
            ArrayList::new,
            ByteBufCodecs.byteArray(15),
            15
    );
    public static final StreamCodec<ByteBuf, GomokuClientPackage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC,
            GomokuClientPackage::pos,
            BYTE_BUF_LIST_STREAM_CODEC,
            GomokuClientPackage::chessData,
            Point.POINT_STREAM_CODEC,
            GomokuClientPackage::point,
            ByteBufCodecs.VAR_INT,
            GomokuClientPackage::count,
            UUIDUtil.STREAM_CODEC, GomokuClientPackage::requestId,
            GomokuClientPackage::new
    );

    public GomokuClientPackage(BlockPos pos, byte[][] chessData, Point point, int count, UUID requestId) {
        this(pos, Arrays.stream(chessData).map(byte[]::clone).toList(), point, count, requestId);
    }

    public static void handle(GomokuClientPackage message, ClientPlayNetworking.Context context) {
        context.client().execute(() -> GomokuClientPackageProxy.handle(message));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
