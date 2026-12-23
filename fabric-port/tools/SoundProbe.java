package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.api.event.PlaySoundEvent;
import cn.sh1rocu.touhoulittlemaid.api.event.PlaySoundSourceEvent;
import com.github.tartaricacid.touhoulittlemaid.client.sound.CustomSoundLoader;
import com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidSoundInstance;
import com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidSoundInstanceAtPos;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.github.tartaricacid.touhoulittlemaid.network.client.PlayMaidSoundAtPosPackageProxy;
import com.github.tartaricacid.touhoulittlemaid.network.message.PlayMaidSoundAtPosPackage;
import com.mojang.blaze3d.audio.Channel;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;

import java.nio.file.Files;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.AL11.AL_SAMPLE_OFFSET;

/** Test-only observer: read AL on the sound executor; never attach, stop or free a buffer here. */
public final class SoundProbe implements ClientModInitializer {
    private static final Map<Channel, Voice> CHANNELS = new ConcurrentHashMap<>();
    private final Map<SoundInstance, Voice> voices = new ConcurrentHashMap<>();
    private final Map<Integer, Float> health = new TreeMap<>();
    private boolean ready;
    private boolean positional;
    private CompletableFuture<Void> reload;
    private boolean reloaded;

    @Override
    public void onInitializeClient() {
        if (!"null".equals(System.getenv("ALSOFT_DRIVERS"))) throw new AssertionError("Null device required");
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        System.out.println("TLM_TEST ready");
    }

    private void tick(Minecraft mc) {
        var root = mc.gameDirectory.toPath();
        if (Files.exists(root.resolve("checked"))) {
            mc.stop();
            return;
        }
        if (mc.level == null || mc.player == null || mc.player.getBlockX() != 8 || mc.player.getBlockZ() != 10) return;
        var scene = new TreeMap<Integer, String>();
        for (var e : mc.level.entitiesForRendering()) {
            if (!(e instanceof EntityMaid maid)) continue;
            int x = maid.getBlockX();
            scene.put(x, maid.getSoundPackId() + "/" + maid.getConfigManager().getSoundFreq());
            Float last = health.put(x, maid.getHealth());
            if (last != null && last > maid.getHealth()) {
                System.out.println("TLM_AUDIO damage " + x + " hp=" + last + "->" + maid.getHealth());
            }
        }
        if (!ready && scene.size() == 6 && mc.gui.screen() == null && mc.gui.overlay() == null) {
            // Register after the mod's own frequency filter and buffer replacement listeners.
            PlaySoundEvent.CALLBACK.register(this::requested);
            PlaySoundSourceEvent.CALLBACK.register(event -> {
                var voice = voices.get(event.getSound());
                if (voice != null) voice.started(event);
            });
            ready = true;
            System.out.println("TLM_AUDIO ready driver=" + System.getenv("ALSOFT_DRIVERS") + " " + scene);
        }
        if (!positional && Files.exists(root.resolve("positional"))) {
            positional = true;
            // Explicit proxy-level check, not a simulated server packet or a parrot AI test.
            PlayMaidSoundAtPosPackageProxy.handle(new PlayMaidSoundAtPosPackage(
                    InitSounds.MAID_HURT.location(), "littlemaid_peco", 8.5, 80, 9.5, 0.7f, 1f));
        }
        if (!reloaded && reload == null && Files.exists(root.resolve("reload"))) {
            if (CHANNELS.size() != 1 || CHANNELS.values().stream().noneMatch(v -> v.tag.equals("9"))) {
                throw new AssertionError("Expected the long hurt clip to be playing before reload");
            }
            System.out.println("TLM_RELOAD begin");
            reload = mc.reloadResourcePacks();
        }
        voices.forEach((sound, voice) -> voice.sample(mc.getSoundManager().isActive(sound)));
        if (reload != null && reload.isDone() && mc.gui.overlay() == null && voices.isEmpty()) {
            reload.join();
            if (!CHANNELS.isEmpty()) throw new AssertionError("Old channel survived resource reload");
            reloaded = true;
            reload = null;
            System.out.println("TLM_RELOAD done");
        }
    }

    private void requested(PlaySoundEvent event) {
        var sound = event.getOriginalSound();
        String tag, pack;
        if (sound.getIdentifier().equals(InitSounds.GOMOKU_RESET.location())) {
            tag = "board";
            pack = "vanilla";
        } else if (sound instanceof MaidSoundInstanceAtPos at) {
            if (at.isTest()) throw new AssertionError("Positional sound was a preview");
            tag = sound.getIdentifier().equals(InitSounds.MAID_HURT.location()) ? "pos" : "parrot";
            pack = at.getId();
        } else if (sound instanceof MaidSoundInstance maid && event.getName().startsWith("maid.ai.hurt")) {
            tag = Integer.toString(maid.getMaid().getBlockX());
            pack = maid.getId();
            if (maid.isTestSound()) throw new AssertionError("Preview played instead of world sound");
        } else {
            return;
        }
        System.out.println("TLM_AUDIO request " + tag + " " + event.getName() + " " + pack
                + " accepted=" + (event.getSound() == sound));
        if (event.getSound() != null) voices.put(sound, new Voice(sound, tag, pack));
    }

    public static void released(Channel channel) {
        Voice voice = CHANNELS.remove(channel);
        if (voice == null) return;
        System.out.println("TLM_AUDIO release " + voice.tag + " src=" + voice.source + " buf=" + voice.buffer
                + " sourceLive=" + alIsSource(voice.source) + " bufferLive=" + alIsBuffer(voice.buffer)
                + " error=" + alGetError());
    }

    private static Object field(Object target, String name) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private final class Voice {
        private final SoundInstance sound;
        private final String tag;
        private final String pack;
        private volatile ChannelAccess access;
        private Channel channel;
        private int source, buffer, rate, offset;
        private boolean ended;

        Voice(SoundInstance sound, String tag, String pack) {
            this.sound = sound;
            this.tag = tag;
            this.pack = pack;
        }

        void started(PlaySoundSourceEvent event) {
            channel = event.getChannel();
            source = (int) field(channel, "source");
            buffer = alGetSourcei(source, AL_BUFFER);
            int bytes = alGetBufferi(buffer, AL_SIZE);
            rate = alGetBufferi(buffer, AL_FREQUENCY);
            int channels = alGetBufferi(buffer, AL_CHANNELS);
            int bits = alGetBufferi(buffer, AL_BITS);
            boolean playing = alGetSourcei(source, AL_SOURCE_STATE) == AL_PLAYING;
            float gain = alGetSourcef(source, AL_GAIN);
            System.out.println("TLM_AUDIO start " + tag + " src=" + source + " buf=" + buffer + " bytes=" + bytes
                    + " Hz=" + rate + " channels=" + channels + " bits=" + bits + " gain=" + gain
                    + (tag.equals("parrot") ? " pitch=" + alGetSourcef(source, AL_PITCH) : "")
                    + " playing=" + playing + " error=" + alGetError());
            if (!tag.equals("board")) {
                var candidates = CustomSoundLoader.getSoundCache(pack).buffers().get(sound.getIdentifier());
                boolean matched = candidates.stream().anyMatch(data -> {
                    var format = data.audioFormat();
                    var pcm = data.byteBuffer().asReadOnlyBuffer();
                    if (format.getSampleRate() != rate || format.getChannels() != channels
                            || format.getSampleSizeInBits() != bits || pcm.remaining() != bytes) return false;
                    while (pcm.hasRemaining()) if (pcm.get() != 0) return true;
                    return false;
                });
                System.out.println("TLM_AUDIO cache " + tag + " choices=" + candidates.size() + " match=" + matched);
            }
            CHANNELS.put(channel, this);
            access = (ChannelAccess) field(event.getEngine(), "channelAccess");
        }

        void sample(boolean active) {
            if (access == null) return;
            access.executeOnChannels(channels -> {
                if (ended) return;
                if (channels.anyMatch(c -> c == channel)) {
                    if (alGetSourcei(source, AL_SOURCE_STATE) != AL_PLAYING) return;
                    int next = alGetSourcei(source, AL_SAMPLE_OFFSET);
                    if ((offset == 0 && next > 0) || (offset < rate * 2 && next >= rate * 2)) {
                        System.out.println("TLM_AUDIO progress " + tag + " samples=" + next + " error=" + alGetError());
                    }
                    offset = Math.max(offset, next);
                } else if (!active) {
                    ended = true;
                    voices.remove(sound);
                    // isActive can lag behind release. A numeric ID now in use may represent a different clip.
                    int lateBytes = alIsBuffer(buffer) ? alGetBufferi(buffer, AL_SIZE) : -1;
                    System.out.println("TLM_AUDIO end " + tag + " samples=" + offset + " lateBytes=" + lateBytes
                            + " error=" + alGetError());
                }
            });
        }
    }
}
