package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.client.gui.admin.MaidBrowserScreen;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

/** 仅在 OP 主动使用拼音时发送去重后的中文名和翻译键，不包含实体 ID、归属关系和物品。 */
public record MaidNamesPackage(UUID token, List<String> names, boolean limited) implements CustomPacketPayload {
    public static final int MAX_NAMES = 32768;
    public static final int MAX_CHARS = 192 * 1024;
    public static final Type<MaidNamesPackage> TYPE = new Type<>(modLoc("maid_names"));
    public static final StreamCodec<ByteBuf, MaidNamesPackage> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, MaidNamesPackage::token,
            ByteBufCodecs.stringUtf8(96).apply(ByteBufCodecs.list(MAX_NAMES)), MaidNamesPackage::names,
            ByteBufCodecs.BOOL, MaidNamesPackage::limited, MaidNamesPackage::new);

    @Override
    public Type<MaidNamesPackage> type() {
        return TYPE;
    }

    public static void handle(MaidNamesPackage message, ClientPlayNetworking.Context context) {
        context.client().execute(() -> MaidBrowserScreen.receiveNames(message));
    }
}
