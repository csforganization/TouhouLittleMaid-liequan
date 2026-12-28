package com.github.tartaricacid.touhoulittlemaid.migration;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.migration.PrepareWorld.*;
import static com.github.tartaricacid.touhoulittlemaid.migration.WorldFiles.require;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** Opt-in and synchronous before level creation. An incomplete import never opens the world to players. */
public final class LegacyMigration {
    private LegacyMigration() {}

    // 仅显式制作、已经核对的全量副本才在读档时使用预建档案。
    private static volatile WeakReference<MinecraftServer> indexed = new WeakReference<>(null);

    public static boolean onEncounter(MinecraftServer server) {
        return indexed.get() != server;
    }

    private static Path directory(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().resolve(DIRECTORY);
    }

    public static boolean start(MinecraftServer server) {
        Path report = directory(server);
        if (Files.notExists(report, NOFOLLOW_LINKS)) return true;
        if (Files.isDirectory(report, NOFOLLOW_LINKS)
                && Files.notExists(report.resolve("pending"), NOFOLLOW_LINKS)
                && Files.notExists(report.resolve("complete"), NOFOLLOW_LINKS)
                && Files.notExists(report.resolve("blocked.txt"), NOFOLLOW_LINKS)
                && Files.notExists(report.resolve("installing"), NOFOLLOW_LINKS)
                && Files.notExists(report.resolve("copy.sha256"), NOFOLLOW_LINKS)
                && Files.notExists(report.resolve("copy.txt"), NOFOLLOW_LINKS)) return true;
        if (!Files.isDirectory(report, NOFOLLOW_LINKS)) {
            TouhouLittleMaid.LOGGER.error("Liequan migration blocked: invalid report directory {}", report);
            return false;
        }
        if (Files.notExists(report.resolve("pending"), NOFOLLOW_LINKS)
                && Files.isRegularFile(report.resolve("complete"), NOFOLLOW_LINKS)
                && Files.notExists(report.resolve("installing"), NOFOLLOW_LINKS)
                && Files.notExists(report.resolve("blocked.txt"), NOFOLLOW_LINKS)) {
            var saved = report.getParent().resolve(OVERWORLD_DATA);
            if (Files.isRegularFile(saved.resolve(ARCHIVE), NOFOLLOW_LINKS)
                    && Files.isRegularFile(saved.resolve(INDEX), NOFOLLOW_LINKS)) {
                indexed = new WeakReference<>(server);
                return true;
            }
            TouhouLittleMaid.LOGGER.error("Liequan migration blocked: completed world is missing its archive, restore a full backup");
            return false;
        }
        var world = report.getParent();
        var data = world.resolve(OVERWORLD_DATA);
        var archive = data.resolve(ARCHIVE);
        var worldIndex = data.resolve(INDEX);
        MigrationIndex catalog = null;
        try {
            try (var children = Files.list(report)) {
                require(children.allMatch(p -> Files.isRegularFile(p, NOFOLLOW_LINKS)), "迁移目录中有链接或特殊文件");
            }
            require(Files.notExists(archive, NOFOLLOW_LINKS) && Files.notExists(report.resolve("complete"), NOFOLLOW_LINKS)
                    && Files.notExists(report.resolve("installing"), NOFOLLOW_LINKS)
                    && Files.notExists(report.resolve("blocked.txt"), NOFOLLOW_LINKS),
                    "发现已有档案或未完成的迁移，须从原世界重新准备副本");
            TouhouLittleMaid.LOGGER.info("Liequan migration: validating original Fabric 1.0.24 data before loading chunks");
            Path originalLevel = verifyCopy(world);
            catalog = new MigrationIndex(server.registryAccess());
            var dimensions = new HashSet<String>();
            server.getWorldGenSettings().dimensions().levels().forEach(key -> dimensions.add(key.identifier().toString()));
            var files = new WorldFiles(world, catalog, dimensions);
            files.scan(originalLevel);
            var indexRoot = catalog.worldData();
            var archiveRoot = catalog.archive();
            String summary = catalog.summary(files);
            Files.writeString(report.resolve("summary.txt"), summary);
            require(catalog.errors().isEmpty(), "发现 " + catalog.errors().size() + " 个异常，请检查 blocked.txt");
            writeRows(catalog, report.resolve("maids.tsv"));
            writeGraves(catalog, report.resolve("graves.tsv"));
            Files.writeString(report.resolve("installing"), REQUEST, CREATE_NEW);
            Files.createDirectories(data);
            if (Files.exists(worldIndex, NOFOLLOW_LINKS)) Files.copy(worldIndex, report.resolve("world_data.original.dat"));
            checkedWrite(archive, archiveRoot);
            checkedWrite(worldIndex, indexRoot);
            Files.writeString(report.resolve("ready"), receipt(report), CREATE_NEW);
            indexed = new WeakReference<>(server);
            TouhouLittleMaid.LOGGER.info("Liequan migration: {} snapshots verified on disk, checking in-game index at startup",
                    catalog.entries.size());
        } catch (IOException | RuntimeException | LinkageError | StackOverflowError error) {
            block(report, catalog == null ? List.of() : catalog.errors(), error);
            return false;
        }
        return true;
    }

    private static void writeRows(MigrationIndex index, Path file) throws IOException {
        try (var out = Files.newBufferedWriter(file)) {
            out.write("maid_uuid\towner_uuid\tstate\tlocation\n");
            for (var row : index.entries.entrySet()) {
                var data = row.getValue();
                out.write(row.getKey() + "\t" + data.owner() + "\t" + data.state() + "\t"
                        + data.location().replaceAll("[\\p{Cntrl}]", "_") + "\n");
            }
        }
    }

    private static void writeGraves(MigrationIndex index, Path file) throws IOException {
        try (var out = Files.newBufferedWriter(file)) {
            out.write("grave_uuid\towner_uuid\tmaid_uuid\tfilms\toccupied_slots\tunits\tlocation\n");
            for (var grave : index.graveDetails.values()) {
                var info = grave.info();
                out.write(info.entityId() + "\t" + info.ownerId() + "\t" + info.maidId().map(UUID::toString).orElse("")
                        + "\t" + grave.films() + "\t" + grave.occupied() + "\t" + grave.units() + "\t"
                        + grave.location().replaceAll("[\\p{Cntrl}]", "_") + "\n");
            }
        }
    }

    private static void checkedWrite(Path target, CompoundTag root) throws IOException {
        MaidSavedData.replace(target, staging -> {
            NbtIo.writeCompressed(root, staging);
            var back = WorldFiles.readFile(staging, Math.max(128L << 20, Runtime.getRuntime().maxMemory() / 3));
            require(root.equals(back), "写出后 NBT 不一致 " + target.getFileName());
        });
    }

    public static void verifyStarted(MinecraftServer server) {
        Path report = directory(server);
        if (!Files.exists(report.resolve("pending"), NOFOLLOW_LINKS)) return;
        try {
            var level = server.overworld();
            var archive = MaidArchive.get(level);
            var index = MaidWorldData.get(level);
            require(index != null, "世界位置索引未加载");
            try (var reader = Files.newBufferedReader(report.resolve("maids.tsv"))) {
                reader.readLine();
                String line;
                int count = 0;
                while ((line = reader.readLine()) != null) {
                    String[] fields = line.split("\t", 4);
                    var id = UUID.fromString(fields[0]);
                    var entry = archive.find(id);
                    require(entry != null && entry.owner().equals(UUID.fromString(fields[1])) && entry.generation() == 0
                            && entry.revision() == 0, "建档后身份校验失败 " + id);
                    if (!entry.state().equals("active")) {
                        require(entry.state().equals(fields[2]) && index.containsMaid(id) == entry.state().equals("unloaded"),
                                "建档后位置索引不一致 " + id);
                    }
                    count++;
                }
                require(archive.entries(level).size() == count, "建档后档案数量不一致");
            }
            try (var reader = Files.newBufferedReader(report.resolve("graves.tsv"))) {
                reader.readLine();
                String line;
                var expected = new HashMap<UUID, Map<UUID, Optional<UUID>>>();
                while ((line = reader.readLine()) != null) {
                    String[] fields = line.split("\\t", 4);
                    UUID grave = UUID.fromString(fields[0]);
                    UUID owner = UUID.fromString(fields[1]);
                    var byOwner = expected.get(owner);
                    if (byOwner == null) {
                        var rows = index.getTombstones(owner);
                        require(rows != null, "墓碑主人索引缺失 " + owner);
                        byOwner = new HashMap<>();
                        for (var row : rows) byOwner.put(row.entityId(), row.maidId());
                        expected.put(owner, byOwner);
                    }
                    var linked = fields[2].isEmpty() ? Optional.<UUID>empty() : Optional.of(UUID.fromString(fields[2]));
                    require(linked.equals(byOwner.get(grave)), "墓碑关联校验失败 " + grave);
                }
            }
            require(receipt(report).equals(Files.readString(report.resolve("ready"))), "建档期间报告发生变化");
            Files.move(report.resolve("ready"), report.resolve("complete"), ATOMIC_MOVE);
            Files.deleteIfExists(report.resolve("blocked.txt"));
            Files.delete(report.resolve("installing"));
            Files.delete(report.resolve("pending"));
            TouhouLittleMaid.LOGGER.info("Liequan migration: complete, see liequan-migration/maids.tsv and complete");
        } catch (IOException | RuntimeException error) {
            block(report, List.of(), error);
            server.halt(false);
        }
    }

    private static void block(Path report, List<String> errors, Throwable error) {
        // Codec exceptions can include whole stacks or chat history; never log their payloads.
        String message = error instanceof IOException ? error.getMessage() : error.getClass().getSimpleName();
        String details = message + "\n" + String.join("\n", errors);
        try {
            if (Files.isDirectory(report, NOFOLLOW_LINKS) && !Files.isSymbolicLink(report.resolve("blocked.txt"))) {
                Files.writeString(report.resolve("blocked.txt"), details);
            }
        } catch (IOException ignored) {
            TouhouLittleMaid.LOGGER.error("Liequan migration: cannot write blocked.txt");
        }
        TouhouLittleMaid.LOGGER.error("Liequan migration blocked: {} · {}", message, report);
    }
}
