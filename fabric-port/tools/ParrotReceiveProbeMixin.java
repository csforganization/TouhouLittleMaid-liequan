package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.network.message.PlayMaidSoundAtPosPackage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The separate local proxy fixture never enters this network receiver. */
@Mixin(PlayMaidSoundAtPosPackage.class)
public abstract class ParrotReceiveProbeMixin {
    @Inject(method = "handle", at = @At("HEAD"))
    private static void probe$received(PlayMaidSoundAtPosPackage packet, ClientPlayNetworking.Context context, CallbackInfo ci) {
        System.out.println("TLM_MIMIC received " + packet);
    }
}
