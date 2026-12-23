package dev.liequan.smoke.mixin;

import com.mojang.blaze3d.audio.Channel;
import com.mojang.blaze3d.audio.Library;
import dev.liequan.smoke.SoundProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe the real release before another sound can reuse the OpenAL names. */
@Mixin(Library.class)
public abstract class SoundReleaseProbeMixin {
    @Inject(method = "releaseChannel", at = @At("RETURN"))
    private void probe$released(Channel channel, CallbackInfo ci) {
        SoundProbe.released(channel);
    }
}
