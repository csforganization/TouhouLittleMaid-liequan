package cn.sh1rocu.touhoulittlemaid.mixin.client;

import com.github.tartaricacid.touhoulittlemaid.client.sound.data.SoundCache.VoiceBuffer;
import com.mojang.blaze3d.audio.Channel;
import com.mojang.blaze3d.audio.SoundBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Channel.class)
public abstract class ChannelMixin {
    @Unique
    private VoiceBuffer tlm$voice;

    @Inject(method = "attachStaticBuffer", at = @At("RETURN"))
    private void tlm$rememberVoice(SoundBuffer buffer, CallbackInfo ci) {
        // 每个语音通道用一次独占缓冲区替换占位音。原版占位音和其他共享缓存不归这里释放。
        if (buffer instanceof VoiceBuffer voice) {
            this.tlm$voice = voice;
        }
    }

    @Inject(method = "destroy", at = @At("RETURN"))
    private void tlm$releaseVoice(CallbackInfo ci) {
        // OpenAL 要求先删除仍绑定着缓冲区的音源；自然结束和主动停止都经过这里。
        if (this.tlm$voice != null) {
            this.tlm$voice.discardAlBuffer();
            this.tlm$voice = null;
        }
    }
}
