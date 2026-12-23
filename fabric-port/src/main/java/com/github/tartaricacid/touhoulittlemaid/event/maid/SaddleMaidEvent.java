package com.github.tartaricacid.touhoulittlemaid.event.maid;

import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.event.InteractMaidEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid.LOGGER;

public class SaddleMaidEvent {
    // 只在主人的鞍交互或同一次抱持的跨维度恢复里允许不可序列化的玩家当载具，不影响其它骑乘入口。
    private static final ScopedValue<EntityMaid> PICKING_UP = ScopedValue.newInstance();

    // 第一次离开末地时，原版先播放终末之诗，再换一个玩家对象，不经过 teleport。
    private static final AttachmentType<CreditsCarry> CREDITS_MAID = AttachmentRegistry.create(IdentifierUtil.modLoc("credits_maid"));

    private record CreditsCarry(UUID maidId, ChunkPos chunk, TicketType ticket) {
    }

    public static @Nullable EntityMaid carriedBy(ServerPlayer player) {
        return player.getFirstPassenger() instanceof EntityMaid maid && maid.isAlive() && maid.isOwnedBy(player)
                && maid.getVehicle() == player ? maid : null;
    }

    public static void beforeCredits(ServerPlayer player) {
        EntityMaid maid = carriedBy(player);
        if (maid != null) {
            // 保留出门区块直到字幕结束，单独的非持久票避免两位玩家一同返回时互相撤票。
            TicketType ticket = new TicketType(20 * 60 * 20, TicketType.FLAG_LOADING);
            ChunkPos chunk = player.chunkPosition();
            player.level().getChunkSource().addTicketWithRadius(ticket, chunk, 1);
            player.setAttached(CREDITS_MAID, new CreditsCarry(maid.getUUID(), chunk, ticket));
            maid.setPortalCooldown();
        }
    }

    public static void releaseCredits(ServerPlayer player) {
        CreditsCarry carry = player.removeAttached(CREDITS_MAID);
        if (carry != null) {
            player.level().getChunkSource().removeTicketWithRadius(carry.ticket(), carry.chunk(), 1);
        }
    }

    public static void afterRespawn(ServerPlayer previous, ServerPlayer player, boolean alive) {
        CreditsCarry carry = previous.getAttached(CREDITS_MAID);
        if (carry == null) {
            return;
        }
        // Fabric 也会把非死亡重生的临时附件复制到新玩家。
        player.removeAttached(CREDITS_MAID);
        try {
            if (alive && previous.level().getEntity(carry.maidId()) instanceof EntityMaid maid) {
                resumeCarry(player, maid);
            }
        } finally {
            releaseCredits(previous);
        }
    }

    public static void resumeCarry(ServerPlayer player, EntityMaid maid) {
        var owner = maid.getOwnerReference();
        if (owner == null || !owner.matches(player) || !maid.isAlive() || maid.isPassenger() || !maid.isRideable()
                || !player.isAlive() || player.isVehicle() || player.level() == maid.level()
                || player.level().entityManager.isLoaded(maid.getUUID())) {
            return;
        }
        // 使用玩家已经解析完的绝对落点，不重复施加相对位移或执行玩家的传送回调。
        var target = new TeleportTransition(player.level(), player.position(), Vec3.ZERO,
                player.getYRot(), 0, TeleportTransition.DO_NOTHING);
        if (maid.teleport(target) instanceof EntityMaid moved) {
            moved.setPortalCooldown();
            if (ScopedValue.where(PICKING_UP, moved).call(() -> moved.startRiding(player, false, false))) {
                player.positionRider(moved);
                moved.setOldPosAndRot();
            } else {
                LOGGER.warn("Could not restore carried maid {} after teleport of {}", moved.getUUID(), player.getUUID());
            }
        }
    }

    public static boolean isPickingUp(ServerPlayer player, EntityMaid maid) {
        return PICKING_UP.isBound() && PICKING_UP.get() == maid && maid.isOwnedBy(player);
    }

    public static void onInteract(InteractMaidEvent event) {
        if (event.isCanceled() || !event.getStack().is(Items.SADDLE)) {
            return;
        }
        EntityMaid maid = event.getMaid();
        if (maid.isVehicle() && !event.getPlayer().isVehicle()) {
            return;
        }
        event.setCanceled(true);
        if (!(event.getPlayer() instanceof ServerPlayer player) || !maid.isOwnedBy(player)) {
            return;
        }
        if (player.getFirstPassenger() instanceof EntityMaid carried) {
            carried.stopRiding();
        } else if (!player.isVehicle() && ScopedValue.where(PICKING_UP, maid).call(() -> maid.startRiding(player))) {
            if (maid.isHomeModeEnable()) {
                maid.setHomeModeEnable(false);
            }
            player.sendOverlayMessage(Component.translatable("message.touhou_little_maid.saddle.how_to_eject"));
            InitTrigger.MAID_EVENT.trigger(player, TriggerType.PICKUP_MAID);
        }
    }
}
