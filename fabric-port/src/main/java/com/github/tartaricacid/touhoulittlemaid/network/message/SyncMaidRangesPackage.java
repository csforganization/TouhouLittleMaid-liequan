package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MiscConfig;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

/** 仅供范围预览使用。不发送整份 COMMON 配置，也不写入客户端的单人游戏设置。 */
public record SyncMaidRangesPackage(int work, int idle, int sleep, int scarecrow) implements CustomPacketPayload {
    public static final Type<SyncMaidRangesPackage> TYPE = new Type<>(modLoc("sync_maid_ranges"));
    public static final StreamCodec<ByteBuf, SyncMaidRangesPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, SyncMaidRangesPackage::work,
            ByteBufCodecs.VAR_INT, SyncMaidRangesPackage::idle,
            ByteBufCodecs.VAR_INT, SyncMaidRangesPackage::sleep,
            ByteBufCodecs.VAR_INT, SyncMaidRangesPackage::scarecrow,
            SyncMaidRangesPackage::new);
    private static volatile @Nullable SyncMaidRangesPackage remote;

    @Override
    public Type<SyncMaidRangesPackage> type() {
        return TYPE;
    }

    public static SyncMaidRangesPackage configured() {
        return new SyncMaidRangesPackage(MaidConfig.MAID_WORK_RANGE.get(), MaidConfig.MAID_IDLE_RANGE.get(),
                MaidConfig.MAID_SLEEP_RANGE.get(), MiscConfig.SCARECROW_RANGE.get());
    }

    public void send(ServerPlayer player) {
        if (ServerPlayNetworking.canSend(player, TYPE)) ServerPlayNetworking.send(player, this);
    }

    public static void setRemote(@Nullable SyncMaidRangesPackage ranges) {
        remote = ranges;
    }

    public static SyncMaidRangesPackage display() {
        var ranges = remote;
        return ranges != null ? ranges : configured();
    }
}
