package com.github.tartaricacid.touhoulittlemaid.client.sound.data;

import com.github.tartaricacid.touhoulittlemaid.client.sound.pojo.SoundPackInfo;
import com.mojang.blaze3d.audio.SoundBuffer;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;

import java.util.List;
import java.util.Map;

public record SoundCache(SoundPackInfo info, Map<Identifier, List<SoundData>> buffers) {
    private static final RandomSource RANDOM = SoundInstance.createUnseededRandom();

    public SoundBuffer getBuffer(Identifier soundEvent) {
        List<SoundData> soundBuffers = buffers.get(soundEvent);
        if (soundBuffers != null && !soundBuffers.isEmpty()) {
            return new VoiceBuffer(soundBuffers.get(RANDOM.nextInt(soundBuffers.size())));
        }
        return null;
    }

    /** PCM 可以复用，上传到 OpenAL 的缓冲区则由本次播放的通道独占。 */
    public static final class VoiceBuffer extends SoundBuffer {
        private VoiceBuffer(SoundData data) {
            super(data.byteBuffer(), data.audioFormat());
        }
    }
}
