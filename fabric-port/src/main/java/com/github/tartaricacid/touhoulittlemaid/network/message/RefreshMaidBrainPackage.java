package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.inventory.container.task.TaskConfigContainer;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record RefreshMaidBrainPackage(int entityId, int containerId) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<RefreshMaidBrainPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("refresh_maid_brain"));
    public static final StreamCodec<ByteBuf, RefreshMaidBrainPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, RefreshMaidBrainPackage::entityId,
            ByteBufCodecs.VAR_INT, RefreshMaidBrainPackage::containerId,
            RefreshMaidBrainPackage::new
    );

    public static void handle(RefreshMaidBrainPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer sender = context.player();
            if (sender.containerMenu instanceof TaskConfigContainer menu
                    && menu.isValidFor(sender, message.entityId, message.containerId)) {
                menu.getMaid().refreshBrain(sender.level());
            }
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
