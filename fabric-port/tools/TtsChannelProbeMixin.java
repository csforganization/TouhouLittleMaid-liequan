package dev.liequan.smoke.mixin;

import com.mojang.blaze3d.audio.Channel;
import dev.liequan.smoke.TtsClientProbe;
import net.minecraft.client.sounds.AudioStream;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import java.nio.ByteBuffer;

/** Read-only observations on the audio executor. Never wrap a decoder or alter a queue. */
@Mixin(Channel.class)
public abstract class TtsChannelProbeMixin {
    @Shadow @Final private int source;
    @Shadow private AudioStream stream;
    @Unique private TtsClientProbe.Trace probe$trace;

    @Inject(method = "attachBufferStream", at = @At("HEAD"))
    private void probe$attach(AudioStream audio, CallbackInfo ci) {
        probe$trace = new TtsClientProbe.Trace((Channel) (Object) this, source, audio);
    }

    @Inject(method = "pumpBuffers", locals = LocalCapture.CAPTURE_FAILHARD,
            at = @At(value = "NEW", target = "com/mojang/blaze3d/audio/SoundBuffer"))
    private void probe$read(int count, CallbackInfo ci, int index, ByteBuffer pcm) {
        probe$trace.read(pcm);
    }

    @Inject(method = "lambda$pumpBuffers$0", at = @At("RETURN"))
    private void probe$queued(int buffer, CallbackInfo ci) {
        probe$trace.queue(buffer);
    }

    @Inject(method = "updateStream", at = @At("HEAD"))
    private void probe$progress(CallbackInfo ci) {
        if (probe$trace != null) probe$trace.sample();
    }

    @Inject(method = "removeProcessedBuffers", at = @At("RETURN"))
    private void probe$unqueued(CallbackInfoReturnable<Integer> cir) {
        probe$trace.unqueue(cir.getReturnValue());
    }

    @Inject(method = "destroy", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/sounds/AudioStream;close()V"))
    private void probe$closed(CallbackInfo ci) {
        probe$trace.closed++;
    }

    @Inject(method = "destroy", at = @At("RETURN"))
    private void probe$released(CallbackInfo ci) {
        if (probe$trace != null) probe$trace.release(stream == null);
    }
}
