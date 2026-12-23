package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.api.event.PlaySoundEvent;
import com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidAISoundInstance;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.TextChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.WaitingChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.blaze3d.audio.Channel;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.network.chat.Component;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.AL11.AL_SAMPLE_OFFSET;

/** Associate a TLM request with its actual game channel, not just the next streaming sound. */
public final class TtsClientProbe implements ClientModInitializer {
    private static final Map<Channel, Trace> CHANNELS = new ConcurrentHashMap<>();
    private boolean ready, reported;
    private String loopback;
    private PlaySoundEvent request;
    private Trace trace;
    private static final List<String> VIEWS = List.of("fallback", "waiting", "clear", "mono", "vorbis",
            "between", "opus", "expired");
    private int view, stable;

    @Override
    public void onInitializeClient() {
        if (!"null".equals(System.getenv("ALSOFT_DRIVERS"))) throw new AssertionError("Null device required");
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        System.out.println("TLM_TEST ready");
    }

    private void tick(Minecraft mc) {
        if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) {
            mc.stop();
            return;
        }
        if (loopback != null && mc.level == null && mc.getConnection() == null
                && Files.exists(mc.gameDirectory.toPath().resolve("rejoin"))) {
            var server = new ServerData("TTS test", loopback, ServerData.Type.OTHER);
            ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(loopback), server, true, null);
            loopback = null;
            return;
        }
        if (!ready) {
            if (mc.level == null || mc.player == null || mc.gui.screen() != null || mc.gui.overlay() != null) return;
            var visible = new TreeSet<Integer>();
            int own = -1;
            for (var entity : mc.level.entitiesForRendering()) {
                if (entity instanceof EntityMaid maid && maid.isAlive()) {
                    visible.add(maid.getId());
                    if (maid.isOwnedBy(mc.player)) own = maid.getId();
                }
            }
            if (own < 0 || visible.size() != 2) return;
            loopback = mc.getCurrentServer().ip;
            if (!loopback.matches("127\\.0\\.0\\.1:\\d+")) throw new AssertionError("Not on the isolated server");
            PlaySoundEvent.CALLBACK.register(event -> {
                if (!(event.getOriginalSound() instanceof MaidAISoundInstance sound)) return;
                System.out.println("TLM_TTS request " + event.getName() + " accepted=" + (event.getSound() == sound)
                        + " neutral=" + (sound.getSource() == net.minecraft.sounds.SoundSource.NEUTRAL));
                if (request != null) throw new AssertionError("Overlapping requests in serial fixture");
                request = event;
            });
            System.out.println("TLM_TTS ready " + mc.player.getScoreboardName() + " own=" + own + " visible=" + visible);
            ready = true;
        }
        observeBubbles(mc);
        if (request == null) return;
        if (trace == null) {
            var handles = (Map<?, ?>) field(request.getEngine(), "instanceToChannel");
            Object handle = handles.get(request.getOriginalSound());
            if (handle == null || !(field(handle, "channel") instanceof Channel channel)) return;
            trace = CHANNELS.get(channel);
            if (trace == null) return;
        }
        int frames = trace.played;
        if (!reported && frames > trace.rate / 4) {
            System.out.println("TLM_TTS progress decoder=" + trace.decoder + " frames=" + frames);
            reported = true;
        }
        if (trace.result != null && !mc.getSoundManager().isActive(request.getOriginalSound())) {
            System.out.println("TLM_TTS end " + trace.result);
            request = null;
            trace = null;
            reported = false;
        }
    }

    // Capture both maids' synced state, not the local chat HUD. Never inject a bubble on the client.
    private void observeBubbles(Minecraft mc) {
        if (view == VIEWS.size() || mc.level == null || mc.player == null
                || mc.gui.screen() != null || mc.gui.overlay() != null) return;
        String name = VIEWS.get(view);
        if (!Files.exists(mc.gameDirectory.toPath().resolve("view-" + name))) return;
        var scene = new TreeMap<Integer, Map<Long, String>>();
        for (var entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof EntityMaid maid) || !maid.isAlive()) continue;
            var entries = new TreeMap<Long, String>();
            var data = maid.getChatBubbleManager().getChatBubbleDataCollection();
            for (var entry : data.chatBubbles().long2ObjectEntrySet()) {
                String label = switch (entry.getValue()) {
                    case TextChatBubbleData text -> ((Component) field(text, "text")).getString();
                    case WaitingChatBubbleData waiting -> "waiting";
                    default -> throw new AssertionError(entry.getValue());
                };
                entries.put(entry.getLongKey(), label);
            }
            scene.put(maid.getId(), entries);
        }
        var labels = scene.values().stream().flatMap(map -> map.values().stream()).toList();
        boolean matches = switch (name) {
            case "clear", "between", "expired" -> labels.isEmpty();
            case "waiting" -> labels.equals(List.of("waiting"));
            case "fallback" -> labels.contains("tlm_case_current");
            default -> labels.contains("tlm_test_reply_" + name);
        };
        if (scene.size() != 2 || !matches) {
            stable = 0;
            return;
        }
        if (++stable == 1) {
            mc.gui.toastManager().clear();
            mc.gui.hud.getChat().clearMessages(false);
        }
        if (stable < 10) return;
        stable = 0;
        view++;
        String result = "TLM_VIEW " + name + " now=" + System.currentTimeMillis() + " scene=" + scene;
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                ignored -> System.out.println(result));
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

    public static final class Trace {
        private record Chunk(int id, int frames) {}
        private final ArrayDeque<Chunk> pending = new ArrayDeque<>();
        private final Channel channel;
        private final int source, rate, channels;
        private final String decoder;
        private int queued, deleted, retained, decoded, consumed, nextBytes, peak, cycles, playing, nonempty;
        private boolean negative, mismatch;
        private volatile int played;
        private volatile String result;
        public int closed;

        public Trace(Channel channel, int source, AudioStream stream) {
            this.channel = channel;
            this.source = source;
            decoder = stream.getClass().getSimpleName();
            rate = (int) stream.getFormat().getSampleRate();
            channels = stream.getFormat().getChannels();
            CHANNELS.put(channel, this);
        }

        public void read(ByteBuffer pcm) {
            nextBytes = pcm.remaining();
            var samples = pcm.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            for (int i = 0; i < samples.limit(); i += channels) {
                int value = samples.get(i);
                peak = Math.max(peak, Math.abs(value));
                // Count complete cycles on the first channel with hysteresis for encoder noise.
                if (value < -128) negative = true;
                if (negative && value > 128) {
                    cycles++;
                    negative = false;
                }
            }
        }

        public void queue(int buffer) {
            int bytes = alGetBufferi(buffer, AL_SIZE);
            mismatch |= bytes != nextBytes || alGetBufferi(buffer, AL_FREQUENCY) != rate
                    || alGetBufferi(buffer, AL_CHANNELS) != channels || alGetBufferi(buffer, AL_BITS) != 16;
            int frames = bytes / (channels * 2);
            pending.addLast(new Chunk(buffer, frames));
            mismatch |= alGetSourcei(source, AL_BUFFERS_QUEUED) != pending.size();
            queued++;
            if (frames > 0) nonempty++;
            decoded += frames;
        }

        public void sample() {
            if (alGetSourcei(source, AL_SOURCE_STATE) == AL_PLAYING && alGetSourcef(source, AL_GAIN) > 0) {
                playing++;
                // AL_SAMPLE_OFFSET is relative to the head of the current queue, not the clip.
                played = Math.max(played, consumed + alGetSourcei(source, AL_SAMPLE_OFFSET));
            }
        }

        public void unqueue(int count) {
            for (int i = 0; i < count; i++) {
                Chunk chunk = pending.removeFirst();
                consumed += chunk.frames();
                if (alIsBuffer(chunk.id())) retained++;
                else deleted++;
            }
        }

        public void release(boolean detached) {
            CHANNELS.remove(channel);
            result = "decoder=" + decoder + " rate=" + rate + " channels=" + channels + " peak=" + peak
                    + " cycles=" + cycles + " decoded=" + decoded + " played=" + played + " playing=" + playing
                    + " nonempty=" + nonempty + " queued=" + queued + " deleted=" + deleted + " retained=" + retained
                    + " pending=" + pending.size() + " mismatch=" + mismatch + " closed=" + closed
                    + " detached=" + detached + " sourceLive=" + alIsSource(source) + " error=" + alGetError();
        }
    }
}
