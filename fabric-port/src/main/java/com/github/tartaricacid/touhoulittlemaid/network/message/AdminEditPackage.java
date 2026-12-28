package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.admin.AdminPanel;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.Map;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record AdminEditPackage(UUID token, int action, Map<String, Double> changes) implements CustomPacketPayload {
    public static final int SAVE = 0, FALLBACK = 1, OWNERS = 2, REGISTER = 3;
    public static final Type<AdminEditPackage> TYPE = new Type<>(modLoc("admin_edit"));
    public static final StreamCodec<ByteBuf, AdminEditPackage> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, AdminEditPackage::token, ByteBufCodecs.VAR_INT, AdminEditPackage::action,
            AdminSettingsPackage.VALUES, AdminEditPackage::changes, AdminEditPackage::new);

    @Override
    public Type<AdminEditPackage> type() {
        return TYPE;
    }

    public static void handle(AdminEditPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> AdminPanel.handle(context.player(), message));
    }
}
