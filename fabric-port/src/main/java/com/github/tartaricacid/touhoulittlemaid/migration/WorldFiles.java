package com.github.tartaricacid.touhoulittlemaid.migration;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.BitSet;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.READ;

/** Single pass over the stopped save. Vanilla RegionFile may repair its header on open, so read sectors directly. */
final class WorldFiles extends SimpleFileVisitor<Path> {
    enum Kind { LEVEL, PLAYER, ENTITY, CHUNK, DATA, BACKUP, BACKUP_INDEX, INDEX }

    @FunctionalInterface
    interface Reader {
        void accept(Kind kind, String dimension, String location, CompoundTag root) throws IOException;
    }

    private static final int SECTOR = 4096;
    private static final long LIMIT = 128L << 20;
    private static final Pattern REGION = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    private static final Pattern PLAYER = Pattern.compile("players/data/[0-9a-f-]{36}\\.dat");
    private final Path world;
    private final Reader reader;
    private final Set<String> dimensions;
    private final Set<Path> external = new HashSet<>();
    private final Set<Path> referenced = new HashSet<>();
    private final ByteBuffer header = ByteBuffer.allocate(SECTOR);
    private final ByteBuffer prefix = ByteBuffer.allocate(5);
    private byte[] compressed = new byte[32 * 1024];
    int regions, chunks, entityChunks, players, backups, dataFiles;

    WorldFiles(Path world, Reader reader, Set<String> dimensions) {
        this.dimensions = dimensions;
        this.world = world;
        this.reader = reader;
    }

    void scan() throws IOException {
        scan(world.resolve("level.dat"));
    }

    void scan(Path originalLevel) throws IOException {
        var level = readFile(originalLevel, LIMIT);
        var data = level.getCompound("Data").orElse(level);
        require(data.getIntOr("DataVersion", -1) == 4903, "需要 Minecraft 26.2 的 level.dat");
        reader.accept(Kind.LEVEL, "minecraft:overworld", "level.dat", data);
        if (!originalLevel.equals(world.resolve("level.dat"))) {
            var current = readFile(world.resolve("level.dat"), LIMIT).getCompoundOrEmpty("Data");
            require(current.getIntOr("DataVersion", -1) == 4903 && !current.contains("Player")
                    && current.getLong("Time").equals(data.getLong("Time")), "新旧世界元数据不符");
            var selected = current.getCompoundOrEmpty("DataPacks").getListOrEmpty("Enabled");
            int order = -1;
            for (var pack : data.getCompoundOrEmpty("DataPacks").getListOrEmpty("Enabled")) {
                String id = pack.asString().orElseThrow();
                String mapped = id.equals(TouhouLittleMaid.MOD_ID) ? TouhouLittleMaid.FABRIC_ID : id;
                if (!mapped.startsWith("file/") && !mapped.equals(TouhouLittleMaid.FABRIC_ID)) continue;
                int next = selected.indexOf(net.minecraft.nbt.StringTag.valueOf(mapped));
                require(next > order, "原服自定义数据包缺失或顺序已改变 " + mapped);
                order = next;
            }
        }
        Files.walkFileTree(world, this);
        external.removeAll(referenced);
        if (!external.isEmpty()) throw new IOException("未被区域头引用的外置区块 " + relative(external.iterator().next()));
        require(regions > 0 && chunks > 0, "未找到已保存的 26.2 区块");
    }

    static void require(boolean ok, String message) throws IOException {
        if (!ok) throw new IOException(message);
    }

    private String relative(Path path) {
        return world.relativize(path).toString().replace(File.separatorChar, '/');
    }

    @Override
    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attr) {
        return dir.equals(world.resolve(PrepareWorld.DIRECTORY)) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult visitFile(Path file, BasicFileAttributes attr) throws IOException {
        String name = relative(file);
        require(attr.isRegularFile(), "拒绝链接或特殊文件 " + name);
        if (name.equals("level.dat") || name.equals("session.lock")) return FileVisitResult.CONTINUE;
        var directory = file.getParent();
        String group = directory.getFileName().toString();
        boolean region = group.equals("region") || group.equals("entities");
        String prefix = region ? relative(directory.getParent()) : "";
        if (region && (name.endsWith(".mca") || name.endsWith(".mcc"))) {
            require(prefix.startsWith("dimensions/"), "非 26.2 目录布局，请先用原服完成世界升级 " + name);
            String dimension = prefix.substring("dimensions/".length()).replaceFirst("/", ":");
            require(dimensions.contains(dimension), "目标服务器缺少存档维度 " + dimension);
            if (name.endsWith(".mcc")) {
                external.add(file);
            } else {
                scanRegion(file, group.equals("entities") ? Kind.ENTITY : Kind.CHUNK, dimension);
            }
        } else if (PLAYER.matcher(name).matches()) {
            var tag = readFile(file, LIMIT);
            reader.accept(Kind.PLAYER, tag.getStringOr("Dimension", "minecraft:overworld"), name, tag);
            players++;
        } else if (name.endsWith(".dat") && (name.startsWith("playerdata/") || name.startsWith("players/data/"))) {
            throw new IOException("非 26.2 玩家目录或文件名，请先在原服检查 " + name);
        } else if (name.endsWith(".dat") && (name.startsWith("data/") ||
                name.startsWith("dimensions/") && name.contains("/data/"))) {
            boolean backup = name.startsWith("dimensions/minecraft/overworld/data/maid_backups/");
            if (backup && name.endsWith("/index.dat")) {
                reader.accept(Kind.BACKUP_INDEX, "", name, readFile(file, 100L << 20));
                return FileVisitResult.CONTINUE;
            }
            Kind kind = backup ? Kind.BACKUP : name.equals(PrepareWorld.OVERWORLD_DATA + "/world_data.dat")
                    ? Kind.INDEX : Kind.DATA;
            if (backup) backups++;
            else dataFiles++;
            reader.accept(kind, "", name, readFile(file, backup ? 100L << 20 : LIMIT));
        }
        return FileVisitResult.CONTINUE;
    }

    static CompoundTag readFile(Path path, long budget) throws IOException {
        try (var raw = new BufferedInputStream(Files.newInputStream(path, READ, NOFOLLOW_LINKS))) {
            raw.mark(2);
            boolean gzip = raw.read() == 31 && raw.read() == 139;
            raw.reset();
            return decode(gzip ? new GZIPInputStream(raw) : raw, budget);
        } catch (IOException | RuntimeException ex) {
            throw new IOException("无法完整读取存档文件 " + path.getFileName() + " (" + ex.getClass().getSimpleName() + ")");
        }
    }

    private static CompoundTag decode(InputStream stream, long budget) throws IOException {
        try (var input = new DataInputStream(new BufferedInputStream(stream))) {
            CompoundTag tag = NbtIo.read(input, NbtAccounter.create(budget));
            // Reach EOF to force trailer / checksum checks as well as tag decoding.
            require(input.read() == -1, "NBT 后存在多余数据");
            return tag;
        }
    }

    private void scanRegion(Path file, Kind kind, String dimension) throws IOException {
        var matcher = REGION.matcher(file.getFileName().toString());
        String name = relative(file);
        require(matcher.matches(), "无法解析区域文件名 " + name);
        int baseX = Math.multiplyExact(Integer.parseInt(matcher.group(1)), 32);
        int baseZ = Math.multiplyExact(Integer.parseInt(matcher.group(2)), 32);
        if (++regions % 100 == 0) {
            TouhouLittleMaid.LOGGER.info("Liequan migration: {} regions, {} chunks, {} entity chunks", regions, chunks, entityChunks);
        }
        try (var in = FileChannel.open(file, READ, NOFOLLOW_LINKS)) {
            long bytes = in.size();
            if (bytes == 0) return; // Vanilla also creates zero-length region placeholders.
            require(bytes >= 2 * SECTOR, "区域头不完整 " + name);
            var occupied = new BitSet();
            occupied.set(0, 2);
            readAt(in, header, 0);
            for (int i = 0; i < 1024; i++) {
                int offset = header.getInt();
                if (offset == 0) continue;
                int start = offset >>> 8;
                int count = offset & 255;
                int x = baseX + i % 32;
                int z = baseZ + i / 32;
                String location = name + " [" + x + "," + z + "]";
                int taken = occupied.nextSetBit(start);
                require(count > 0 && (long) (start + count) * SECTOR <= bytes && (taken < 0 || taken >= start + count),
                        "区域扇区越界或重叠 " + location);
                occupied.set(start, start + count);
                var root = readChunk(in, file, (long) start * SECTOR, count, x, z, location);
                if (kind == Kind.ENTITY) {
                    int[] pos = root.getIntArray("Position").orElse(null);
                    require(pos != null && pos.length == 2 && pos[0] == x && pos[1] == z && root.getList("Entities").isPresent(),
                            "实体区块位置或列表异常 " + location);
                    entityChunks++;
                } else {
                    require(root.getIntOr("xPos", Integer.MIN_VALUE) == x && root.getIntOr("zPos", Integer.MIN_VALUE) == z,
                            "区块位置异常 " + location);
                    chunks++;
                }
                reader.accept(kind, dimension, location, root);
            }
        }
    }

    private CompoundTag readChunk(FileChannel in, Path file, long offset, int count, int x, int z, String location)
            throws IOException {
        try {
            readAt(in, prefix, offset);
            int length = prefix.getInt() - 1;
            int flags = Byte.toUnsignedInt(prefix.get());
            var version = RegionFileVersion.fromId(flags & 127);
            require(version != null && version != RegionFileVersion.VERSION_CUSTOM, "未知区块压缩");
            if ((flags & 128) != 0) {
                require(length == 0, "外置区块长度错误");
                var path = file.resolveSibling("c." + x + "." + z + ".mcc");
                require(referenced.add(path) && Files.isRegularFile(path, NOFOLLOW_LINKS), "外置区块缺失");
                try (var raw = Files.newInputStream(path, READ, NOFOLLOW_LINKS)) {
                    return decode(version.wrap(raw), LIMIT);
                }
            }
            require(length > 0 && length <= count * SECTOR - 5, "内部区块长度错误");
            if (compressed.length < length) compressed = new byte[length];
            readAt(in, ByteBuffer.wrap(compressed, 0, length), offset + 5);
            return decode(version.wrap(new ByteArrayInputStream(compressed, 0, length)), LIMIT);
        } catch (IOException | RuntimeException ex) {
            throw new IOException("无法完整读取区块 " + location + " (" + ex.getClass().getSimpleName() + ")");
        }
    }

    private static void readAt(FileChannel file, ByteBuffer dest, long position) throws IOException {
        dest.rewind();
        while (dest.hasRemaining()) {
            if (file.read(dest, position + dest.position()) <= 0) throw new EOFException();
        }
        dest.flip();
    }
}
