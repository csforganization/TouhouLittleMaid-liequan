package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidBrowser;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

/** index 仅指当前可见的行或槽位，不接受客户端提供的目标 UUID 和物品数据。 */
public record MaidBrowserAction(UUID token, int action, int index, String query, List<String> names) implements CustomPacketPayload {
    public static final int MAX_ALIASES = 24;
    public static final int SEARCH = 0, MODE = 1, PAGE = 2, SELECT = 3, STEP = 4, REFRESH = 5;
    public static final int REQUEST = 6, CANCEL = 7, CONFIRM = 8, BACK = 9, CLOSE = 10;
    public static final Type<MaidBrowserAction> TYPE = new Type<>(modLoc("maid_browser_action"));
    public static final StreamCodec<ByteBuf, MaidBrowserAction> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, MaidBrowserAction::token, ByteBufCodecs.VAR_INT, MaidBrowserAction::action,
            ByteBufCodecs.VAR_INT, MaidBrowserAction::index, ByteBufCodecs.stringUtf8(64), MaidBrowserAction::query,
            ByteBufCodecs.stringUtf8(96).apply(ByteBufCodecs.list(MAX_ALIASES)), MaidBrowserAction::names,
            MaidBrowserAction::new);

    @Override
    public Type<MaidBrowserAction> type() {
        return TYPE;
    }

    public static void handle(MaidBrowserAction message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> MaidBrowser.handle(context.player(), message));
    }
}
