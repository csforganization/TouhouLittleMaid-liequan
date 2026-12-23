package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.network.message.PlayMaidSoundAtPosPackage;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.parrot.Parrot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe dispatch before the radius filter, even when no players are connected. */
@Mixin(NetworkHandler.class)
public abstract class ParrotSendProbeMixin {
    @Inject(method = "sendToNearby(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;I)V",
            at = @At("HEAD"))
    private static void probe$dispatch(Entity center, CustomPacketPayload payload, int radius, CallbackInfo ci) {
        if (payload instanceof PlayMaidSoundAtPosPackage packet) {
            System.out.println("TLM_MIMIC dispatch parrot=" + (center instanceof Parrot) + " radius=" + radius + " " + packet);
        }
    }
}
