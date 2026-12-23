package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record ToggleTabPackage(int entityId, int containerId, int tabId) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<ToggleTabPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("toggle_tab"));
    public static final StreamCodec<ByteBuf, ToggleTabPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, ToggleTabPackage::entityId,
            ByteBufCodecs.VAR_INT, ToggleTabPackage::containerId,
            ByteBufCodecs.VAR_INT, ToggleTabPackage::tabId,
            ToggleTabPackage::new
    );

    public ToggleTabPackage(AbstractMaidContainer menu, int tabId) {
        this(menu.getMaid().getId(), menu.containerId, tabId);
    }

    public static void handle(ToggleTabPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer sender = context.player();
            if (sender.containerMenu instanceof AbstractMaidContainer menu
                    && menu.isValidFor(sender, message.entityId, message.containerId)) {
                menu.getMaid().openMaidGui(sender, message.tabId);
            }
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
