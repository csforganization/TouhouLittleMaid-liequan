package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.network.client.ai.TTSSystemAudioToClientPackageProxy;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.TTSSystemAudioToClientPackage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe the actual decoded S2C message without invoking a system narrator. */
@Mixin(TTSSystemAudioToClientPackageProxy.class)
public abstract class LlmVoiceProbeMixin {
    @Inject(method = "handle", at = @At("HEAD"), cancellable = true, require = 1)
    private static void probe$voice(TTSSystemAudioToClientPackage message, CallbackInfo ci) {
        System.out.println("TLM_LLM voice " + message.siteName() + " " + message.chatText());
        ci.cancel();
    }
}
