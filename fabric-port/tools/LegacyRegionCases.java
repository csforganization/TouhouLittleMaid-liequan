package com.github.tartaricacid.touhoulittlemaid.migration;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** Exercise the actual sector reader with all vanilla codecs and internal/external storage. */
final class LegacyRegionCases {
    private static final Set<String> LEVELS = Set.of("minecraft:overworld");
    private static final int SECTOR = 4096;
    private final Path world;
    private final Path region;
    private final Path external;
    private final CompoundTag data;

    LegacyRegionCases(Path source, CompoundTag data) throws IOException {
        this.data = data;
        world = Files.createTempDirectory(source.getParent(), "region-cases-");
        Files.copy(source.resolve("level.dat"), world.resolve("level.dat"));
        var dir = Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"));
        region = dir.resolve("r.4.-4.mca");
        external = dir.resolve("c.128.-128.mcc");
    }

    private void read(String failure) throws IOException {
        var scan = new WorldFiles(world, (kind, dimension, path, root) -> {
            if (kind == WorldFiles.Kind.CHUNK && !data.equals(root)) throw new AssertionError("changed block contents");
        }, LEVELS);
        try {
            scan.scan();
            if (failure != null || scan.chunks != 1) throw new AssertionError("expected refusal " + failure);
        } catch (IOException error) {
            if (failure == null || !error.getMessage().contains(failure)) throw error;
        }
    }

    private byte[] payload(RegionFileVersion version) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(version.wrap(bytes))) {
            NbtIo.write(data, out);
        }
        return bytes.toByteArray();
    }

    private ByteBuffer sectors(int type, byte[] data, boolean outside) {
        int bytes = outside ? 0 : data.length;
        int sectors = (bytes + 5 + SECTOR - 1) / SECTOR;
        var out = ByteBuffer.allocate((sectors + 2) * SECTOR);
        out.putInt(2 << 8 | sectors);
        out.position(2 * SECTOR);
        out.putInt(bytes + 1).put((byte) (type | (outside ? 128 : 0)));
        if (!outside) out.put(data);
        return out;
    }

    void test() throws IOException {
        for (var version : List.of(RegionFileVersion.VERSION_GZIP, RegionFileVersion.VERSION_DEFLATE,
                RegionFileVersion.VERSION_NONE, RegionFileVersion.VERSION_LZ4)) {
            var data = payload(version);
            Files.write(region, sectors(version.getId(), data, false).array());
            read(null);
            Files.write(region, sectors(version.getId(), data, true).array());
            Files.write(external, data);
            read(null);
            Files.delete(external);
        }
        read("无法完整读取区块");
        var version = RegionFileVersion.VERSION_DEFLATE;
        var bytes = payload(version);
        var source = sectors(version.getId(), bytes, false);
        Files.write(region, source.array());
        Files.write(external, bytes);
        read("未被区域头引用");
        Files.delete(external);
        source.putInt(4, source.getInt(0));
        Files.write(region, source.array());
        read("区域扇区越界或重叠");
        source.putInt(4, 0);
        source.putInt(2 * SECTOR, Integer.MAX_VALUE);
        Files.write(region, source.array());
        read("无法完整读取区块");
        bytes[bytes.length - 1] ^= 127;
        Files.write(region, sectors(version.getId(), bytes, false).array());
        read("无法完整读取区块");
        Files.write(region, sectors(126, bytes, false).array());
        read("无法完整读取区块");
        Files.write(region, sectors(3, new byte[]{10, 0, 0, 0}, false).array());
        read("区块位置异常");
        Files.write(region, new byte[4096]);
        read("区域头不完整");
        System.out.println("TLM_PROBE CHECK 4 compression formats, 8 internal/external combinations, 8 malformed regions");
    }
}
