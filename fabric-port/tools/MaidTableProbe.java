package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.level.storage.SavedDataStorage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Exercise the normal async queue on scratch tables. No access to the world's data files. */
public final class MaidTableProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, reg, selection) ->
                dispatcher.register(Commands.literal("tlm_table_retry").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        var failures = new ArrayList<String>();
                        for (String mode : List.of("folder", "replace", "one", "close", "latest")) {
                            run(ctx.getSource().getLevel(), mode, failures);
                        }
                        pending(ctx.getSource().getLevel(), failures);
                        if (!failures.isEmpty()) throw new AssertionError(failures);
                        System.out.println("TLM_PROBE PASS table_retry");
                    } catch (Exception | AssertionError e) {
                        e.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + e);
                    }
                    return 1;
                })));
    }

    private static SavedDataStorage storage(Path root, ServerLevel level) {
        return new SavedDataStorage(root, level.getServer().getFixerUpper(), level.registryAccess());
    }

    private static void add(ServerLevel level, MaidWorldData index, MaidArchive archive, int number) {
        var maid = new EntityMaid(level);
        maid.setUUID(new UUID(178, number));
        maid.setOwnerReference(EntityReference.of(new UUID(178, 100)));
        maid.setTame(true, false);
        maid.snapTo(4, 80, 5, 0, 0);
        index.addInfo(maid);
        archive.track(maid, true);
    }

    private static Object fileId(Path path) throws Exception {
        return Files.readAttributes(path, BasicFileAttributes.class).fileKey();
    }

    private static void pending(ServerLevel level, List<String> failures) throws Exception {
        var root = Files.createTempDirectory(Path.of("."), "probe-tables-").toAbsolutePath().normalize();
        var folder = root.resolve("touhou_little_maid");
        var gate = new CompletableFuture<Void>();
        var queue = SavedDataStorage.class.getDeclaredField("pendingWriteFuture");
        queue.setAccessible(true);
        CompletableFuture<?> pending;
        try (var data = storage(root, level)) {
            add(level, data.computeIfAbsent(MaidWorldData.factory()), data.computeIfAbsent(MaidArchive.factory()), 1);
            queue.set(data, gate);
            pending = data.scheduleSave();
            if (pending.isDone()) throw new AssertionError("missing pending save");
            CompletableFuture.delayedExecutor(100, TimeUnit.MILLISECONDS).execute(() -> gate.complete(null));
        }
        if (!pending.isDone()) failures.add("close returned before pending writes");
        pending.get(10, TimeUnit.SECONDS);
        try (var read = storage(root, level)) {
            var id = new UUID(178, 1);
            if (!read.get(MaidWorldData.factory()).containsMaid(id) || read.get(MaidArchive.factory()).find(id) == null) {
                failures.add("pending tables");
            }
        }
        Files.delete(folder.resolve("world_data.dat"));
        Files.delete(folder.resolve("maid_archive.dat"));
        Files.delete(folder);
        Files.delete(root);
        System.out.println("TLM_PROBE CHECK table pending rows=1 failures=" + failures);
    }

    private static void run(ServerLevel level, String mode, List<String> failures) throws Exception {
        var root = Files.createTempDirectory(Path.of("."), "probe-tables-").toAbsolutePath().normalize();
        var folder = root.resolve("touhou_little_maid");
        var indexFile = folder.resolve("world_data.dat");
        var archiveFile = folder.resolve("maid_archive.dat");
        var files = List.of(indexFile, archiveFile);
        int count = mode.equals("latest") ? 3 : 2;
        try (var data = storage(root, level)) {
            var index = data.computeIfAbsent(MaidWorldData.factory());
            var archive = data.computeIfAbsent(MaidArchive.factory());
            add(level, index, archive, 1);
            data.saveAndJoin();
            var blocked = switch (mode) {
                case "folder" -> List.of(folder);
                case "one" -> List.of(archiveFile);
                default -> files;
            };
            for (var path : blocked) {
                Files.move(path, path.resolveSibling(path.getFileName() + ".original"));
                if (path.equals(folder)) Files.createFile(path);
                else Files.createDirectory(path);
            }
            add(level, index, archive, 2);
            data.scheduleSave().join();
            var healthy = mode.equals("one") ? fileId(indexFile) : null;
            for (var path : blocked) {
                Files.delete(path);
                Files.move(path.resolveSibling(path.getFileName() + ".original"), path);
            }
            if (count == 3) add(level, index, archive, 3);
            if (!mode.equals("close")) {
                data.scheduleSave().join();
                if (healthy != null && !healthy.equals(fileId(indexFile))) failures.add(mode + "-healthy-rewrite");
                var first = fileId(indexFile);
                var second = fileId(archiveFile);
                data.saveAndJoin();
                if (!first.equals(fileId(indexFile)) || !second.equals(fileId(archiveFile))) failures.add(mode + "-idle");
            }
        }
        try (var read = storage(root, level)) {
            var index = read.get(MaidWorldData.factory());
            var archive = read.get(MaidArchive.factory());
            for (int n = 1; n <= count; n++) {
                var id = new UUID(178, n);
                if (index == null || !index.containsMaid(id)) failures.add(mode + "-index-" + n);
                if (archive == null || archive.find(id) == null) failures.add(mode + "-archive-" + n);
            }
        }
        for (var file : files) Files.delete(file);
        Files.delete(folder);
        Files.delete(root);
        System.out.println("TLM_PROBE CHECK table " + mode + " rows=" + count + " failures=" + failures);
    }
}
