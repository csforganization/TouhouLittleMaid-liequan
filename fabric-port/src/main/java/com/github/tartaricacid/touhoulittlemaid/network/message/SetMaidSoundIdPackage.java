package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record SetMaidSoundIdPackage(int entityId, int containerId, String soundId) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SetMaidSoundIdPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("set_maid_sound_id"));
    public static final StreamCodec<ByteBuf, SetMaidSoundIdPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT,
            SetMaidSoundIdPackage::entityId,
            ByteBufCodecs.VAR_INT,
            SetMaidSoundIdPackage::containerId,
            ByteBufCodecs.STRING_UTF8,
            SetMaidSoundIdPackage::soundId,
            SetMaidSoundIdPackage::new
    );

    public static void handle(SetMaidSoundIdPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer sender = context.player();
            if (sender.containerMenu instanceof AbstractMaidContainer menu
                    && menu.isValidFor(sender, message.entityId, message.containerId)) {
                menu.getMaid().setSoundPackId(message.soundId);
                InitTrigger.MAID_EVENT.trigger(sender, TriggerType.CHANGE_MAID_SOUND);
            }
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
