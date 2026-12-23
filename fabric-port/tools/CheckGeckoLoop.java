import com.github.tartaricacid.touhoulittlemaid.geckolib3.sound.stream.AudioStreamProvider;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.sound.stream.CustomAudioStream;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.sound.stream.LoopingAudioStream;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Drive the packaged loop wrapper with short deterministic clips, without a game or audio device. */
class CheckGeckoLoop implements AudioStreamProvider {
    private static final AudioFormat FORMAT = new AudioFormat(16000, 16, 1, true, false);
    private final List<String> events = new ArrayList<>();
    private final int frames;
    private int opens;
    private IOException closeFailure;

    CheckGeckoLoop(int frames) {
        this.frames = frames;
    }

    @Override
    public CustomAudioStream openStream() {
        int id = ++opens;
        events.add("open" + id);
        return new CustomAudioStream() {
            private int frame;
            private boolean closed;

            @Override public AudioFormat getFormat() { return FORMAT; }
            @Override public boolean isClosed() { return closed; }

            @Override
            public ByteBuffer read(int size) {
                if (closed || size != 2) throw new AssertionError("Invalid read: " + events);
                if (frame == frames) return ByteBuffer.allocate(0);
                return ByteBuffer.wrap(new byte[]{(byte) id, (byte) ++frame});
            }

            @Override
            public void close() throws IOException {
                events.add("close" + id);
                closed = true;
                if (closeFailure != null) throw closeFailure;
            }
        };
    }

    public static void main(String[] args) throws Exception {
        var clips = new CheckGeckoLoop(2);
        var loop = new LoopingAudioStream(clips);
        try (loop) {
            for (int id = 1; id <= 3; id++) {
                for (int frame = 1; frame <= 2; frame++) {
                    var pcm = loop.read(2);
                    if (pcm.remaining() != 2 || pcm.get() != id || pcm.get() != frame || loop.isClosed()) {
                        throw new AssertionError("Wrong clip/frame " + id + "/" + frame + ": " + clips.events);
                    }
                }
            }
        }
        loop.close();
        if (!loop.isClosed() || loop.read(2).hasRemaining() || !clips.events.equals(List.of(
                "open1", "close1", "open2", "close2", "open3", "close3"))) {
            throw new AssertionError("Wrong rollover/stop order: " + clips.events);
        }

        var empty = new CheckGeckoLoop(0);
        try (var silent = new LoopingAudioStream(empty)) {
            if (silent.read(2).hasRemaining() || silent.read(2).hasRemaining()) {
                throw new AssertionError("Unexpected PCM from empty clip");
            }
        }
        if (!empty.events.equals(List.of("open1", "close1", "open2", "close2"))) {
            throw new AssertionError("Empty clip should retry only once: " + empty.events);
        }

        var broken = new CheckGeckoLoop(2);
        broken.closeFailure = new IOException("deliberate close failure");
        var stopped = new LoopingAudioStream(broken);
        try {
            stopped.close();
            throw new AssertionError("Lost close error");
        } catch (IOException expected) {
            if (expected != broken.closeFailure) throw expected;
        }
        stopped.close();
        if (!stopped.isClosed() || stopped.read(2).hasRemaining() || !broken.events.equals(List.of("open1", "close1"))) {
            throw new AssertionError("Failed close left a stale stream: " + broken.events);
        }
        System.out.println("Gecko loop: " + clips.events + ", empty: " + empty.events + ", failed close: " + broken.events);
    }
}
