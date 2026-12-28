package com.github.tartaricacid.touhoulittlemaid.migration;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** 原版读档失败会返回 null，随后 computeIfAbsent 可能拿空表覆盖原件。只预读本模组的两份表。 */
public record MaidSavedData(@Nullable MaidWorldData locations, @Nullable MaidArchive archive) {
    @Nullable
    public static MaidSavedData read(MinecraftServer server) {
        var folder = server.getWorldPath(LevelResource.ROOT).resolve(PrepareWorld.OVERWORLD_DATA);
        var file = folder.resolve(PrepareWorld.INDEX);
        try {
            var locations = read(server, file, MaidWorldData.factory());
            file = folder.resolve(PrepareWorld.ARCHIVE);
            return new MaidSavedData(locations, read(server, file, MaidArchive.factory()));
        } catch (IOException | RuntimeException | LinkageError | StackOverflowError failure) {
            TouhouLittleMaid.LOGGER.error("Liequan migration blocked: cannot read {} ({}). "
                            + "Original data kept. Check the file and restore a consistent backup before restarting.",
                    file.getFileName(), failure.getClass().getSimpleName());
            return null;
        }
    }

    @Nullable
    private static <T extends SavedData> T read(MinecraftServer server, Path file, SavedDataType<T> type) throws IOException {
        if (Files.notExists(file, NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("Invalid saved data file");
        var root = WorldFiles.readFile(file, Runtime.getRuntime().maxMemory() / 3);
        if (type.dataFixType() != null) {
            root = type.dataFixType().updateToCurrentVersion(server.getFixerUpper(), root, NbtUtils.getDataVersion(root, 1343));
        }
        var data = root.get("data");
        if (data == null) throw new IOException("Missing saved data");
        var ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        return type.codec().parse(ops, data).result().orElseThrow(() -> new IOException("Incomplete saved data"));
    }

    public void install(SavedDataStorage storage) {
        put(storage, MaidWorldData.factory(), locations);
        put(storage, MaidArchive.factory(), archive);
    }

    // SavedDataStorage.set 会强制标脏，装入已读的记录时保留原读档状态。
    private static <T extends SavedData> void put(SavedDataStorage storage, SavedDataType<T> type, @Nullable T value) {
        if (value == null) return;
        boolean dirty = value.isDirty();
        storage.set(type, value);
        value.setDirty(dirty);
    }

    @FunctionalInterface
    public interface Writer {
        void write(Path file) throws IOException;
    }

    public static void replace(Path target, Writer writer) throws IOException {
        var staging = Files.createTempFile(target.getParent(), ".liequan-", ".tmp");
        boolean committed = false;
        try {
            writer.write(staging);
            Files.move(staging, target, ATOMIC_MOVE, REPLACE_EXISTING);
            committed = true;
        } finally {
            if (!committed) Files.deleteIfExists(staging);
        }
    }
}
