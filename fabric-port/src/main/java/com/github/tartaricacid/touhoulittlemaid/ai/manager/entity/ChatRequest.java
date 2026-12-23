package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.IChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;

/** 发起请求时绑定服务端实例。相同 UUID 重连后，不再是同一次会话。 */
final class ChatRequest {
    private final EntityMaid maid;
    private final @Nullable ServerLevel level;
    private final @Nullable ServerPlayer requester;
    private @Nullable IChatBubbleData waiting;

    ChatRequest(EntityMaid maid) {
        this.maid = maid;
        this.level = maid.level instanceof ServerLevel world && world.getServer().isSameThread() ? world : null;
        this.requester = level != null && maid.getOwner() instanceof ServerPlayer player ? player : null;
    }

    boolean isOnServerThread() {
        return level != null && level.getServer().isSameThread();
    }

    // 调度和授权分开：过期的异步工具也必须能在主线程上结束 future。
    void execute(Runnable action) {
        if (level == null) return;
        var server = level.getServer();
        if (server.isSameThread()) {
            action.run();
        } else if (!server.isStopped()) {
            server.submit(() -> {
                if (server.isSameThread()) action.run();
            });
        }
    }

    private boolean hasMaid() {
        return isOnServerThread() && maid.isAlive() && maid.level == level && level.getEntity(maid.getId()) == maid;
    }

    /** 已用额度只能记在仍在线的原请求者身上，不代表可以继续操作女仆。 */
    @Nullable ServerPlayer usagePlayer() {
        return hasMaid() && requester != null && requester.level() == level
                && level.getServer().getPlayerList().getPlayer(requester.getUUID()) == requester
                && requester.connection.isAcceptingMessages() ? requester : null;
    }

    @Nullable ServerPlayer ownerOrCancel(long key) {
        ServerPlayer player = usagePlayer();
        if (player != null && maid.getOwner() == player) return player;
        if (hasMaid()) removeWaiting(key);
        return null;
    }

    void trackWaiting(long key) {
        waiting = level == null || key < 0 ? null : maid.getChatBubbleManager().getChatBubble(key);
    }

    // 到期时间可能被复用；按键删除前还要核对气泡本身。
    long waitingId(long key) {
        return waiting != null && maid.getChatBubbleManager().getChatBubble(key) == waiting ? key : -1;
    }

    void removeWaiting(long key) {
        if (waitingId(key) >= 0) maid.getChatBubbleManager().removeChatBubble(key);
    }
}
