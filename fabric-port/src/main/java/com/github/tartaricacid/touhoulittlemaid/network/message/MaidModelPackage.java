package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record MaidModelPackage(int id, int containerId, Identifier modelId, Optional<String> boundSoundId) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<MaidModelPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("maid_model"));
    public static final StreamCodec<ByteBuf, MaidModelPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT,
            MaidModelPackage::id,
            ByteBufCodecs.VAR_INT,
            MaidModelPackage::containerId,
            Identifier.STREAM_CODEC,
            MaidModelPackage::modelId,
            ByteBufCodecs.optional(ByteBufCodecs.STRING_UTF8),
            MaidModelPackage::boundSoundId,
            MaidModelPackage::new
    );

    public MaidModelPackage {
        boundSoundId = boundSoundId.filter(idString -> !idString.isBlank());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(MaidModelPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer sender = context.player();
            if (sender.containerMenu instanceof AbstractMaidContainer menu
                    && menu.isValidFor(sender, message.id, message.containerId)) {
                EntityMaid maid = menu.getMaid();
                if (sender.isCreative() || MaidConfig.MAID_CHANGE_MODEL.get()) {
                    // A pack's voice belongs to this selection, not a second, independent sound request.
                    maid.getProfileManager().setModelAndSound(message.modelId.toString(),
                            message.boundSoundId.orElseGet(maid::getSoundPackId));
                    InitTrigger.MAID_EVENT.trigger(sender, TriggerType.CHANGE_MAID_MODEL);
                    if (message.boundSoundId.isPresent()) {
                        InitTrigger.MAID_EVENT.trigger(sender, TriggerType.CHANGE_MAID_SOUND);
                    }
                } else {
                    sender.sendSystemMessage(Component.translatable("message.touhou_little_maid.change_model.disabled"));
                }
            }
        });
    }
}
