import com.github.tartaricacid.touhoulittlemaid.client.sound.data.Mp3AudioStream;

import javax.sound.sampled.spi.AudioFileReader;
import javax.sound.sampled.spi.FormatConversionProvider;
import java.util.ServiceLoader;

/** Decode an MP3 supplied on stdin using only the release jar and game libraries. */
class CheckAudio {
    public static void main(String[] args) throws Exception {
        for (var type : new Class<?>[]{FormatConversionProvider.class, AudioFileReader.class}) {
            for (var p : ServiceLoader.load(type)) {
                if (p.getClass().getName().contains("touhoulittlemaid")) System.out.println(p.getClass());
            }
        }
        try (var stream = new Mp3AudioStream(System.in.readAllBytes())) {
            var pcm = stream.read(16384);
            int frames = pcm.remaining() / stream.getFormat().getFrameSize();
            int maximum = 0;
            while (pcm.hasRemaining()) maximum = Math.max(maximum, Math.abs(pcm.getShort()));
            System.out.println(stream.getFormat() + " frames=" + frames + " max=" + maximum);
            if (maximum == 0 || frames < 1024) throw new IllegalStateException("No audio signal");
        }
    }
}
