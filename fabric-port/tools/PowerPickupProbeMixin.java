package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import dev.liequan.smoke.AltarDomainProbe;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only in the disposable probe. Count actual call sites before the fake player's connection can discard packets. */
@Mixin(EntityPowerPoint.class)
public abstract class PowerPickupProbeMixin {
    @Inject(method = "playerTouch", at = @At(value = "INVOKE",
            target = "Lcn/sh1rocu/touhoulittlemaid/util/PacketDistributor;sendToPlayer(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V"))
    private void probe$sync(Player player, CallbackInfo ci) {
        AltarDomainProbe.syncRequests++;
    }

    @Inject(method = "playerTouch", at = @At(value = "INVOKE",
            target = "Lcom/github/tartaricacid/touhoulittlemaid/advancements/maid/MaidEventTrigger;trigger(Lnet/minecraft/server/level/ServerPlayer;Ljava/lang/String;)V"))
    private void probe$pickup(Player player, CallbackInfo ci) {
        AltarDomainProbe.pickupEvents++;
    }
}
