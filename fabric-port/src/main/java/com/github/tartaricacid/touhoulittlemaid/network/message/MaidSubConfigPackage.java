package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.entity.data.ConfigData;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.config.MaidConfigContainer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import static com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment.CONFIG;
import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record MaidSubConfigPackage(int id, int containerId, ConfigData configData) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<MaidSubConfigPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("maid_sub_config"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MaidSubConfigPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.INT, MaidSubConfigPackage::id,
            ByteBufCodecs.VAR_INT, MaidSubConfigPackage::containerId,
            ConfigData.STREAM_CODEC, MaidSubConfigPackage::configData,
            MaidSubConfigPackage::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(MaidSubConfigPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer sender = context.player();
            if (sender.containerMenu instanceof MaidConfigContainer menu && menu.containerId == message.containerId
                    && menu.isValidFor(sender, message.id)) {
                var maid = menu.getMaid();
                maid.setAttached(CONFIG, maid.getAttachedOrCreate(CONFIG).withSubConfig(message.configData));
            }
        });
    }
}
