package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.compat.cloth.AdminConfigScreen;
import com.github.tartaricacid.touhoulittlemaid.init.registry.CompatRegistry;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record AdminSettingsPackage(UUID token, Map<String, Double> values) implements CustomPacketPayload {
    public static final Type<AdminSettingsPackage> TYPE = new Type<>(modLoc("admin_settings"));
    static final StreamCodec<ByteBuf, Map<String, Double>> VALUES = ByteBufCodecs.map(
            HashMap::new, ByteBufCodecs.stringUtf8(256), ByteBufCodecs.DOUBLE, 512);
    public static final StreamCodec<ByteBuf, AdminSettingsPackage> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, AdminSettingsPackage::token, VALUES, AdminSettingsPackage::values, AdminSettingsPackage::new);

    @Override
    public Type<AdminSettingsPackage> type() {
        return TYPE;
    }

    public static void handle(AdminSettingsPackage message, ClientPlayNetworking.Context context) {
        context.client().execute(() -> {
            if (FabricLoader.getInstance().isModLoaded(CompatRegistry.CLOTH_CONFIG)) {
                AdminConfigScreen.open(message);
            } else {
                ClientPlayNetworking.send(new AdminEditPackage(message.token(), AdminEditPackage.FALLBACK, Map.of()));
            }
        });
    }
}
