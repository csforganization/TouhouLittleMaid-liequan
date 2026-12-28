package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.ChefMenu;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record ChefChoicePackage(UUID token, int index, int brewLevel) implements CustomPacketPayload {
    public static final int CLEAR_RECIPE = -1, CLEAR_STATION = -2, NEXT_HAT = -3, PREVIOUS_HAT = -4, REFRESH = -5, CLOSE = -6;
    public static final Type<ChefChoicePackage> TYPE = new Type<>(modLoc("chef_choice"));
    public static final StreamCodec<ByteBuf, ChefChoicePackage> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, ChefChoicePackage::token, ByteBufCodecs.VAR_INT, ChefChoicePackage::index,
            ByteBufCodecs.VAR_INT, ChefChoicePackage::brewLevel, ChefChoicePackage::new);

    public ChefChoicePackage(UUID token, int index) {
        this(token, index, 0);
    }

    @Override
    public Type<ChefChoicePackage> type() {
        return TYPE;
    }

    public static void handle(ChefChoicePackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> ChefMenu.choose(context.player(), message));
    }
}
