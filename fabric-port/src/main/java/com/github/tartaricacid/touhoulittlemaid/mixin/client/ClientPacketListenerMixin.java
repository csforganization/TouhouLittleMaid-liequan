package com.github.tartaricacid.touhoulittlemaid.mixin.client;

import com.github.tartaricacid.touhoulittlemaid.client.event.PendingRecipeTags;
import com.github.tartaricacid.touhoulittlemaid.client.input.DismountBroomKey;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.ScreenUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagNetworkSerialization;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.ConcurrentHashMap;

@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {
    @Shadow
    private ClientLevel level;

    @Unique
    private final ConcurrentHashMap<TagNetworkSerialization.NetworkPayload, PendingRecipeTags> tlm$recipeTags = new ConcurrentHashMap<>();

    @Inject(method = "handleUpdateTags", at = @At("HEAD"))
    private void tlm$stageRecipeTags(ClientboundUpdateTagsPacket packet, CallbackInfo ci) {
        var listener = (ClientPacketListener) (Object) this;
        if (Minecraft.getInstance().isSameThread() || listener.getConnection().isMemoryConnection()) return;
        var items = packet.getTags().get(Registries.ITEM);
        if (items != null) tlm$recipeTags.put(items, new PendingRecipeTags(listener.registryAccess(), items));
    }

    @Inject(method = "updateTags", at = @At("HEAD"), cancellable = true)
    private void tlm$reuseRecipeTags(ResourceKey<?> key, TagNetworkSerialization.NetworkPayload payload,
                                     CallbackInfoReturnable<Registry.PendingTags<?>> cir) {
        if (key != Registries.ITEM) return;
        var pending = tlm$recipeTags.get(payload);
        if (pending != null) cir.setReturnValue(pending.tags());
    }

    @Inject(method = "handleUpdateTags", at = @At("RETURN"))
    private void tlm$releaseRecipeTags(ClientboundUpdateTagsPacket packet, CallbackInfo ci) {
        var items = packet.getTags().get(Registries.ITEM);
        if (items == null) return;
        var pending = tlm$recipeTags.remove(items);
        if (pending != null) pending.applied();
    }

    @Inject(method = "handleSetEntityPassengersPacket",
            at = @At(value = "HEAD"),
            cancellable = true)
    private void tlmHandleSetEntityPassengersPacket(ClientboundSetPassengersPacket packet, CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientPacketListener listener = (ClientPacketListener) (Object) this;
        PacketUtils.ensureRunningOnSameThread(packet, listener, minecraft.packetProcessor());
        Entity vehicleEntity = this.level.getEntity(packet.getVehicle());
        LocalPlayer player = minecraft.player;
        if (!(vehicleEntity instanceof EntityBroom) || player == null) {
            return;
        }
        boolean playerWasPassenger = vehicleEntity.hasIndirectPassenger(player);
        vehicleEntity.ejectPassengers();
        for (int passengerId : packet.getPassengers()) {
            Entity passengerEntity = this.level.getEntity(passengerId);
            if (passengerEntity == null) {
                continue;
            }
            passengerEntity.startRiding(vehicleEntity, true, true);
            if (passengerEntity != player || playerWasPassenger) {
                continue;
            }
            Component mountMessage = Component.translatable("mount.onboard", DismountBroomKey.DISMOUNT_KEY.getTranslatedKeyMessage());
            ScreenUtil.setOverlayMessage(mountMessage, false);
            minecraft.getNarrator().saySystemNow(mountMessage);
        }
        ci.cancel();
    }
}
