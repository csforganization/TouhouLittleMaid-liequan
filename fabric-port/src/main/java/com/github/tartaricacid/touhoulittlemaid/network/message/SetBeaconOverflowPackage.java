package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEditorAccess;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityMaidBeacon;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record SetBeaconOverflowPackage(BlockPos pos, boolean overflowDelete) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SetBeaconOverflowPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("set_beacon_overflow"));
    public static final StreamCodec<ByteBuf, SetBeaconOverflowPackage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC,
            SetBeaconOverflowPackage::pos,
            ByteBufCodecs.BOOL,
            SetBeaconOverflowPackage::overflowDelete,
            SetBeaconOverflowPackage::new
    );

    public static void handle(SetBeaconOverflowPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            if (BlockEditorAccess.current(context.player(), message.pos) instanceof BlockEntityMaidBeacon beacon) {
                beacon.setOverflowDelete(message.overflowDelete);
            }
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
