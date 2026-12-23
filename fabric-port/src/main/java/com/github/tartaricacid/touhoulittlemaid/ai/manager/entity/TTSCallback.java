package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ErrorCode;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ResponseCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ServiceType;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.TTSAudioToClientPackage;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.net.http.HttpRequest;
import java.util.function.Consumer;

public class TTSCallback implements ResponseCallback<byte[]> {
    private final EntityMaid maid;
    private final String chatText;
    private final long waitingChatBubbleId;
    private final ChatRequest request;

    public TTSCallback(EntityMaid maid, String chatText, long waitingChatBubbleId) {
        this.maid = maid;
        this.chatText = chatText;
        this.waitingChatBubbleId = waitingChatBubbleId;
        this.request = new ChatRequest(maid);
        this.request.trackWaiting(waitingChatBubbleId);
    }

    @Override
    public void onFailure(@Nullable HttpRequest request, Throwable throwable, int errorCode) {
        deliver(player -> {
            String cause = throwable.getLocalizedMessage();
            MutableComponent errorMessage = ErrorCode.getErrorMessage(ServiceType.TTS, errorCode, cause);
            player.sendSystemMessage(errorMessage.withStyle(ChatFormatting.RED));
            TouhouLittleMaid.LOGGER.error("TTS request failed: {}", throwable.getMessage());
        });
    }

    @Override
    public void onSuccess(byte[] data) {
        deliver(player -> ServerPlayNetworking.send(player, new TTSAudioToClientPackage(maid.getId(), data)));
    }

    void deliver(Consumer<ServerPlayer> response) {
        request.execute(() -> {
            ServerPlayer player = request.ownerOrCancel(waitingChatBubbleId);
            if (player != null) {
                response.accept(player);
                maid.getChatBubbleManager().addLLMChatText(chatText, request.waitingId(waitingChatBubbleId));
            }
        });
    }

    public EntityMaid getMaid() {
        return maid;
    }
}
