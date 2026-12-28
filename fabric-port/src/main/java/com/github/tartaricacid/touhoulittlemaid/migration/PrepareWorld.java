package com.github.tartaricacid.touhoulittlemaid.migration;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.HexFormat;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Standalone entry point in the normal distribution. This class only depends on the JDK. */
public final class PrepareWorld {
    static final String DIRECTORY = "liequan-migration";
    static final String OVERWORLD_DATA = "dimensions/minecraft/overworld/data/touhou_little_maid";
    static final String ARCHIVE = "maid_archive.dat";
    static final String REQUEST = "fabric-1.0.24-mc26.2";
    private static final long RESERVE = 512L << 20;
    static final String INDEX = "world_data.dat";
    static final List<String> REPORTS = List.of("copy.txt", "copy.sha256", "summary.txt", "maids.tsv", "graves.tsv");

    private PrepareWorld() {}

    public static void main(String[] args) {
        try {
            if (args.length == 3 && (args[0].equals("--prepare") || args[0].equals("--prepare-backup"))) {
                prepare(Path.of(args[1]), Path.of(args[2]), args[0].equals("--prepare-backup"));
            } else if (args.length == 2 && args[0].equals("--status")) {
                status(Path.of(args[1]));
            } else {
                System.out.println("""
                        车万女仆：洌泉 · 从旧 Fabric 1.0.24+mc26.2 迁移
                        停服并保留原世界、mods、配置和外部模型库的备份。
                        java -jar <洌泉.jar> --prepare <旧世界目录> <不存在的新世界目录>
                        仅对不含 session.lock 的静态备份可改用 --prepare-backup。
                        在独立测试服换用洌泉和原有联动模组，指定新世界后启动。
                        java -jar <洌泉.jar> --status <新世界目录>""");
                if (args.length > 0) System.exit(2);
            }
        } catch (IOException | RuntimeException failure) {
            System.err.println("迁移未完成 · " + failure.getMessage());
            System.exit(1);
        }
    }

    private static void prepare(Path input, Path output, boolean backup) throws IOException {
        if (Files.isSymbolicLink(input)) throw new IOException("请使用原世界的真实目录，拒绝符号链接。");
        Path source = input.toRealPath();
        Path target = output.toAbsolutePath().normalize();
        if (target.getParent() == null) throw new IOException("请指定新的世界目录。");
        Path parent = target.getParent().toRealPath();
        target = parent.resolve(target.getFileName());
        if (target.startsWith(source) || Files.exists(target, NOFOLLOW_LINKS)) {
            throw new IOException("目标必须在原世界外且尚不存在，拒绝覆盖或合并。");
        }
        if (!Files.isRegularFile(source.resolve("level.dat"), NOFOLLOW_LINKS)
                || !Files.isDirectory(source.resolve("dimensions/minecraft/overworld"), NOFOLLOW_LINKS)) {
            throw new IOException("需要完整的已停服 Minecraft 26.2 世界目录，含 level.dat 和主世界。");
        }
        Path session = source.resolve("session.lock");
        boolean withoutLock = backup && Files.notExists(session, NOFOLLOW_LINKS);
        if (!withoutLock && !Files.isRegularFile(session, NOFOLLOW_LINKS)) {
            throw new IOException("缺少 session.lock。仅对已停服并解压的静态备份使用 --prepare-backup。");
        }
        if (Files.exists(source.resolve(DIRECTORY), NOFOLLOW_LINKS)
                || Files.exists(source.resolve(OVERWORLD_DATA).resolve(ARCHIVE), NOFOLLOW_LINKS)) {
            throw new IOException("已有洌泉档案或迁移记录。请使用原始旧服备份，不能覆盖代次和删除记录。");
        }
        // Read-only shared lock excludes the game's exclusive lock. Do not reopen session.lock
        // in this process: closing a second descriptor can release process-wide POSIX locks.
        try (var channel = withoutLock ? null : FileChannel.open(session, READ, NOFOLLOW_LINKS);
             var lock = withoutLock ? null : channel.tryLock(0, Long.MAX_VALUE, true)) {
            if (!withoutLock && lock == null) throw new IOException("世界正在使用中，请先正常停服。");
            var estimate = new Copy(source, null, null);
            Files.walkFileTree(source, estimate);
            if (Files.getFileStore(parent).getUsableSpace() - RESERVE < estimate.bytes) {
                throw new IOException("目标盘空间不足，需要完整副本及额外 512 MiB 余量。");
            }
            var stage = Files.createTempDirectory(parent, ".liequan-copy-");
            try {
                var report = Files.createDirectory(stage.resolve(DIRECTORY));
                Copy copy;
                try (var manifest = Files.newBufferedWriter(report.resolve("copy.sha256"), CREATE_NEW)) {
                    copy = new Copy(source, stage, manifest);
                    Files.walkFileTree(source, copy);
                }
                if (withoutLock) {
                    // A read-only backup cannot be locked. Recheck every file and reject any change or new session.
                    var verify = new Copy(source, stage, null);
                    Files.walkFileTree(source, verify);
                    if (verify.files != copy.files || verify.bytes != copy.bytes || !Files.notExists(session, NOFOLLOW_LINKS)) {
                        throw new IOException("备份内容发生变化或正在启动。");
                    }
                }
                if (copy.bytes != estimate.bytes || copy.files != estimate.files || lock != null && !lock.isValid()) {
                    throw new IOException("复制期间源世界发生变化，请检查备份。");
                }
                Files.writeString(report.resolve("copy.txt"), "files=" + copy.files + "\nbytes=" + copy.bytes
                        + "\nsha256-verified=" + copy.files + "\n", CREATE_NEW);
                Files.writeString(report.resolve("pending"), request(report), CREATE_NEW);
                Files.move(stage, target);
                System.out.printf("已逐文件校验 %d 个文件，共 %d 字节。副本 %s%n", copy.files, copy.bytes, target);
                System.out.println("副本等待首次启动校验，尚未完成建档。请仅在隔离专服中加载副本。");
            } catch (IOException | RuntimeException failure) {
                // Keep the partial copy separate and identifiable. Never remove a caller-supplied path.
                System.err.println("临时副本未发布，请勿启动 " + stage);
                throw failure;
            }
        }
    }

    private static final class Copy extends SimpleFileVisitor<Path> {
        final Path source;
        final Path target;
        final BufferedWriter manifest;
        final byte[] buffer = new byte[128 * 1024];
        private final Object lockKey;
        long files;
        long bytes;

        Copy(Path source, Path target, BufferedWriter manifest) throws IOException {
            var session = source.resolve("session.lock");
            lockKey = Files.notExists(session, NOFOLLOW_LINKS) ? null
                    : Files.readAttributes(session, BasicFileAttributes.class, NOFOLLOW_LINKS).fileKey();
            this.source = source;
            this.target = target;
            this.manifest = manifest;
        }

        @Override
        public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attr) throws IOException {
            if (target != null && !source.equals(dir)) {
                Path output = target.resolve(source.relativize(dir));
                if (manifest != null) Files.createDirectory(output);
                else if (!Files.isDirectory(output, NOFOLLOW_LINKS)) throw new IOException("备份目录发生变化");
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attr) throws IOException {
            if (!attr.isRegularFile()) throw new IOException("拒绝链接或特殊文件 " + source.relativize(file));
            if (file.equals(source.resolve("session.lock"))) return FileVisitResult.CONTINUE;
            if (lockKey != null && lockKey.equals(attr.fileKey())) throw new IOException("世界锁有其他硬链接，拒绝复制");
            bytes = Math.addExact(bytes, attr.size());
            files++;
            if (target == null) return FileVisitResult.CONTINUE;
            var output = target.resolve(source.relativize(file));
            if (manifest == null) {
                if (!Files.isRegularFile(output, NOFOLLOW_LINKS) || Files.mismatch(file, output) != -1) {
                    throw new IOException("备份二次核对失败 " + source.relativize(file));
                }
                return FileVisitResult.CONTINUE;
            }
            var hash = sha();
            try (var in = new DigestInputStream(Files.newInputStream(file, NOFOLLOW_LINKS), hash);
                 var out = Files.newOutputStream(output, CREATE_NEW)) {
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            }
            byte[] expected = hash.digest();
            try (var in = new DigestInputStream(Files.newInputStream(output, NOFOLLOW_LINKS), hash)) {
                while (in.read(buffer) != -1) { /* checksum */ }
            }
            var after = Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS);
            if (!after.isRegularFile() || after.size() != attr.size() || Files.size(output) != attr.size()
                    || !after.lastModifiedTime().equals(attr.lastModifiedTime()) || !Arrays.equals(expected, hash.digest())) {
                throw new IOException("文件内容变化或校验不符 " + source.relativize(file));
            }
            String name = source.relativize(file).toString().replace(File.separatorChar, '/');
            if (name.indexOf('\n') >= 0 || name.indexOf('\r') >= 0 || name.indexOf('\\') >= 0) {
                throw new IOException("文件名无法写入校验清单");
            }
            manifest.write(HexFormat.of().formatHex(expected) + "  " + name + "\n");
            Files.setLastModifiedTime(output, attr.lastModifiedTime());
            if ((files & 1023) == 0) System.out.printf("已校验 %d 个文件，%d MiB%n", files, bytes >> 20);
            return FileVisitResult.CONTINUE;
        }
    }

    private static String checksum(Path file, byte[] buffer) throws IOException {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("缺失或异常文件 " + file.getFileName());
        var hash = sha();
        try (var in = new DigestInputStream(Files.newInputStream(file, READ, NOFOLLOW_LINKS), hash)) {
            while (in.read(buffer) != -1) { /* checksum */ }
        }
        return HexFormat.of().formatHex(hash.digest());
    }

    static String request(Path report) throws IOException {
        byte[] buffer = new byte[32 * 1024];
        return REQUEST + "\n" + checksum(report.resolve("copy.sha256"), buffer)
                + "\n" + checksum(report.resolve("copy.txt"), buffer) + "\n";
    }

    private static boolean payload(String name) {
        // The config loader can create serverconfig and the game acquires its own lock before validation.
        return name.equals("level.dat") || name.startsWith("dimensions/") || name.startsWith("players/")
                || name.startsWith("data/") || name.startsWith("datapacks/") || name.startsWith("playerdata/");
    }

    static Path verifyCopy(Path world) throws IOException {
        Path originalLevel = world.resolve("level.dat");
        Path dir = world.resolve(DIRECTORY);
        var pending = dir.resolve("pending");
        if (!Files.isRegularFile(pending, NOFOLLOW_LINKS) || Files.size(pending) > 256
                || !request(dir).equals(Files.readString(pending))) throw new IOException("迁移请求或复制清单已损坏");
        var names = new HashSet<String>();
        long limit = Runtime.getRuntime().maxMemory() / 16;
        // Never use paths obtained from an unchecked text manifest to access files.
        try (var files = Files.walk(world)) {
            var walker = files.iterator();
            while (walker.hasNext()) {
                Path file = walker.next();
                if (Files.isDirectory(file, NOFOLLOW_LINKS)) continue;
                String name = world.relativize(file).toString().replace(File.separatorChar, '/');
                if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("副本含链接或特殊文件 " + name);
                if (!payload(name)) continue;
                limit -= 160L + 2L * name.length();
                if (limit < 0) throw new IOException("文件清单过大，请提高隔离服堆上限");
                names.add(name);
            }
        }
        byte[] buffer = new byte[128 * 1024];
        try (var in = Files.newBufferedReader(dir.resolve("copy.sha256"))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.length() < 67 || !line.startsWith("  ", 64)) throw new IOException("复制清单格式错误");
                String name = line.substring(66);
                if (!payload(name)) continue;
                if (!names.remove(name)) throw new IOException("准备后的副本缺少文件 " + name);
                if (!line.startsWith(checksum(world.resolve(name), buffer))) {
                    // DedicatedServer rotates level.dat before Fabric SERVER_STARTING, changing LastPlayed
                    // and the selected pack list. Only accept a byte-identical original as the rotated file.
                    Path rotated = world.resolve("level.dat_old");
                    if (!name.equals("level.dat") || !line.startsWith(checksum(rotated, buffer))) {
                        throw new IOException("准备后的副本已改变 " + name);
                    }
                    originalLevel = rotated;
                }
            }
        }
        if (!names.isEmpty()) throw new IOException("准备后的副本新增文件 " + names.iterator().next());
        return originalLevel;
    }

    static String receipt(Path dir) throws IOException {
        var out = new StringBuilder(REQUEST).append('\n');
        byte[] buffer = new byte[32 * 1024];
        for (var name : REPORTS) {
            out.append(checksum(dir.resolve(name), buffer)).append("  ").append(name).append('\n');
        }
        return out.toString();
    }

    private static void status(Path world) throws IOException {
        var dir = world.resolve(DIRECTORY);
        var data = world.resolve(OVERWORLD_DATA);
        var complete = dir.resolve("complete");
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS) || !Files.notExists(dir.resolve("pending"), NOFOLLOW_LINKS)
                || !Files.notExists(dir.resolve("installing"), NOFOLLOW_LINKS)
                || !Files.notExists(dir.resolve("blocked.txt"), NOFOLLOW_LINKS)
                || !Files.isRegularFile(complete, NOFOLLOW_LINKS) || Files.size(complete) > 4096
                || !Files.isRegularFile(data.resolve(ARCHIVE), NOFOLLOW_LINKS) || Files.size(data.resolve(ARCHIVE)) == 0
                || !Files.isRegularFile(data.resolve(INDEX), NOFOLLOW_LINKS) || Files.size(data.resolve(INDEX)) == 0) {
            throw new IOException("未完成迁移或档案缺失。请检查副本的 liequan-migration/blocked.txt 与首次启动日志。");
        }
        if (!receipt(dir).equals(Files.readString(complete))) throw new IOException("迁移报告校验不符，请重新核对原件。");
        System.out.println("首次迁移及报告校验通过。以下为首次启动时的统计，不代表当前世界状态。");
        System.out.println(Files.readString(dir.resolve("summary.txt")));
    }

    static MessageDigest sha() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
