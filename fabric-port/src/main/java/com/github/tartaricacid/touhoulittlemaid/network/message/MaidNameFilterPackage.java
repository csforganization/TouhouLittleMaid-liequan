package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidBrowser;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

/** 空查询请求本次目录的名称表。其余查询每个名称只占一位，不接受操作目标或背包内容。 */
public record MaidNameFilterPackage(UUID token, String query, byte[] matches) implements CustomPacketPayload {
    public static final Type<MaidNameFilterPackage> TYPE = new Type<>(modLoc("maid_name_filter"));
    public static final StreamCodec<ByteBuf, MaidNameFilterPackage> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, MaidNameFilterPackage::token, ByteBufCodecs.stringUtf8(64), MaidNameFilterPackage::query,
            ByteBufCodecs.byteArray(MaidNamesPackage.MAX_NAMES / 8), MaidNameFilterPackage::matches, MaidNameFilterPackage::new);

    @Override
    public Type<MaidNameFilterPackage> type() {
        return TYPE;
    }

    public static void handle(MaidNameFilterPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> MaidBrowser.search(context.player(), message));
    }
}
