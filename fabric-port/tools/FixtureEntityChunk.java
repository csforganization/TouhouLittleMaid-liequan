import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.InflaterInputStream;

/** Read a stopped fixture's local deflate chunk. Never open a world or create/repair region files. */
final class FixtureEntityChunk {
    private FixtureEntityChunk() {}

    static ListTag read(Path dimension, int x, int z) throws IOException {
        var region = dimension.resolve("entities/r." + (x >> 5) + "." + (z >> 5) + ".mca");
        try (var file = new RandomAccessFile(region.toFile(), "r")) {
            file.seek(4L * ((x & 31) + (z & 31) * 32));
            int location = file.readInt();
            if ((location >>> 8) < 2) throw new AssertionError("Missing entity chunk in " + region);
            file.seek((location >>> 8) * 4096L);
            int length = file.readInt();
            if (length <= 1 || length > (location & 255) * 4096 - 4 || file.readUnsignedByte() != 2) {
                throw new AssertionError("Expected a local deflate chunk in " + region);
            }
            byte[] data = new byte[length - 1];
            file.readFully(data);
            try (var input = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(data)))) {
                var chunk = NbtIo.read(input, NbtAccounter.create(16L << 20));
                if (!Arrays.equals(chunk.getIntArray("Position").orElseThrow(), new int[]{x, z})) {
                    throw new AssertionError("Wrong entity chunk in " + region);
                }
                return chunk.getList("Entities").orElseThrow();
            }
        }
    }
}
