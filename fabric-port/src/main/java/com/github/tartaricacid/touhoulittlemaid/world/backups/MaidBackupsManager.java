package com.github.tartaricacid.touhoulittlemaid.world.backups;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.MaidSnapshot;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 女仆数据备份管理器
 * <p>
 * 存储结构：
 * <pre>
 * maid_backups/
 * ├── owner_uuid/
 * │    ├── index.dat                    # 索引文件，存储所有女仆的基本信息
 * │    ├── maid_uuid/
 * │    │    ├── 2025-09-08-20-25-30.dat # 女仆数据备份文件
 * │    │    ├── 2025-09-08-20-25-30_000001.dat # 同秒或本地时钟回拨后的下一份备份
 * │    │    └── ...
 * │    ├── maid_uuid/
 * │    └── ...
 * ├── owner_uuid/
 * └── ...
 * </pre>
 *
 * @author TartaricAcid
 */
public final class MaidBackupsManager {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String BACKUPS_FOLDER_NAME = "maid_backups";
    private static final String INDEX_FILE_NAME = "index.dat";
    private static final String BACKUP_FILE_EXTENSION = ".dat";
    private static final Pattern SNAPSHOT_NAME = Pattern.compile("([0-9]{4}(?:-[0-9]{2}){5})(?:_([0-9]{6}))?\\.dat");
    private static final long NBT_READ_LIMIT = 100L * 1024 * 1024;

    private static final ExecutorService EXECUTOR_SERVICE = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "Maid-Backups-Thread");
        thread.setDaemon(true);
        thread.setUncaughtExceptionHandler((t, e) ->
                LOGGER.error("Uncaught exception in maid backup thread: {}", t.getName(), e));
        return thread;
    });

    private static final DateTimeFormatter BACKUP_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss");

    // 私有构造函数，防止实例化
    private MaidBackupsManager() {
    }

    /**
     * 保存女仆数据备份
     *
     * @param server 服务器实例
     * @param maid   要备份的女仆实体
     */
    public static void save(@NotNull MinecraftServer server, @NotNull EntityMaid maid) {
        // 死亡动画期间仍会 tick，不能让已转移物品的死亡快照挤掉可恢复的备份。
        if (!maid.isAlive() || maid.legacyBlocked()) {
            return;
        }
        EntityReference<LivingEntity> ownerReference = maid.getOwnerReference();
        if (ownerReference == null) {
            return;
        }
        Path folder = maidFolder(server, ownerReference.getUUID(), maid.getUUID());
        if (folder == null) {
            return;
        }

        try {
            BackupData backupData = createBackupData(maid, folder);
            if (backupData != null) {
                executeBackupAsync(backupData);
            }
        } catch (Exception e) {
            LOGGER.error("Failed to initiate backup for maid: {}", maid.getStringUUID(), e);
        }
    }

    /**
     * 获取玩家的女仆索引数据
     */
    public static CompoundTag getMaidIndex(ServerPlayer player) {
        Path folder = ownerFolder(player.level().getServer(), player.getUUID());
        CompoundTag index = folder == null ? null : loadExistingIndexData(folder.resolve(INDEX_FILE_NAME));
        return index == null ? new CompoundTag() : index;
    }

    /**
     * 创建备份数据
     */
    @Nullable
    private static BackupData createBackupData(@NotNull EntityMaid maid, @NotNull Path saveFolder) {
        try {
            String saveFileName = generateBackupFileName();

            var entityData = MaidSnapshot.capture(maid, true);

            // 在服务器线程完成序列化和配置读取，停服时后台写入不再依赖世界或配置的生命周期。
            NbtUtils.addCurrentDataVersion(entityData);
            return new BackupData(saveFolder, saveFileName, entityData, createIndexData(maid),
                    maid.getStringUUID(), ServerConfig.MAID_BACKUP_MAX_COUNT.get());

        } catch (Exception | LinkageError | StackOverflowError e) {
            LOGGER.warn("Cannot create backup for maid {} ({}), retaining previous backups",
                    maid.getUUID(), e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * 创建索引数据
     */
    @NotNull
    private static CompoundTag createIndexData(@NotNull EntityMaid maid) {
        IndexData indexData = new IndexData(
                maid.getName(),
                maid.blockPosition(),
                maid.level.dimension().identifier().toString(),
                System.currentTimeMillis()
        );

        return IndexData.CODEC.encodeStart(NbtOps.INSTANCE, indexData)
                .resultOrPartial(LOGGER::error)
                .map(tag -> (CompoundTag) tag)
                .orElse(new CompoundTag());
    }

    public static Map<UUID, IndexData> getMaidIndexMap(ServerPlayer player) {
        CompoundTag indexTag = getMaidIndex(player);
        Map<UUID, IndexData> map = Maps.newHashMap();

        int rejected = 0;
        for (String key : indexTag.keySet()) {
            try {
                if (key.length() == 36 && indexTag.get(key) instanceof CompoundTag raw && LegacyRecord.indexRow(raw, "Pos")) {
                    UUID id = UUID.fromString(key);
                    var row = IndexData.CODEC.parse(NbtOps.INSTANCE, raw).result().orElse(null);
                    if (row != null && !id.equals(net.minecraft.util.Util.NIL_UUID)
                            && LegacyRecord.safeText(row.name().getString(32768))) {
                        map.put(id, row);
                        continue;
                    }
                }
            } catch (RuntimeException | LinkageError | StackOverflowError ignored) {
                // 不输出原始键、名称或编解码器可能附带的聊天内容。
            }
            rejected++;
        }
        if (rejected != 0) LOGGER.warn("Ignoring {} invalid maid backup index entries for {}", rejected, player.getUUID());
        return map;
    }

    public static List<String> getMaidBackupFiles(ServerPlayer player, UUID maidUuid) {
        List<String> backupFiles = Lists.newArrayList();
        for (File file : snapshots(maidFolder(player.level().getServer(), player.getUUID(), maidUuid))) {
            backupFiles.add(file.getName());
        }
        backupFiles.sort(Comparator.reverseOrder());
        return backupFiles;
    }

    public static CompoundTag getMaidBackFile(ServerPlayer player, UUID maidUuid, String fileName) {
        Path folder = maidFolder(player.level().getServer(), player.getUUID(), maidUuid);
        // 只接受该女仆列表里实际存在的文件名，不将命令参数当作路径。
        File file = Arrays.stream(snapshots(folder)).filter(f -> f.getName().equals(fileName)).findFirst().orElse(null);
        if (file == null) {
            return new CompoundTag();
        }
        try {
            CompoundTag data = NbtIo.readCompressed(file.toPath(), NbtAccounter.create(NBT_READ_LIMIT));
            if (!EntityMaid.ENTITY_ID.toString().equals(data.getStringOr(Entity.TAG_ID, ""))
                    || !maidUuid.equals(LegacyRecord.uuid(data, Entity.TAG_UUID))
                    || !player.getUUID().equals(LegacyRecord.uuid(data, "Owner"))) {
                LOGGER.warn("Ignoring maid backup whose identity does not match its folder: {}", file);
                return new CompoundTag();
            }
            return data;
        } catch (IOException | RuntimeException | LinkageError | StackOverflowError e) {
            LOGGER.warn("Ignoring corrupt maid backup file: {} ({})", file, e.getClass().getSimpleName());
            return new CompoundTag();
        }
    }


    /**
     * 异步执行备份
     */
    private static void executeBackupAsync(@NotNull BackupData backupData) {
        CompletableFuture
                .runAsync(() -> performBackup(backupData), EXECUTOR_SERVICE)
                .exceptionally(error -> {
                    LOGGER.error("Async backup failed for maid: {}", backupData.maidUuid, error);
                    return null;
                });
    }

    /** 停服时等待单线程队列中已提交的任务；不关闭执行器，以便整合服再次开档。 */
    public static void awaitPendingBackups() {
        try {
            // 前面的备份均已完成后，这个空任务才会执行。磁盘异常时不无限阻塞停服。
            EXECUTOR_SERVICE.submit(() -> {}).get(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Interrupted while waiting for pending maid backups", e);
        } catch (ExecutionException | TimeoutException e) {
            LOGGER.error("Could not finish pending maid backups before shutdown", e);
        }
    }

    private static void performBackup(@NotNull BackupData backupData) {
        Path indexFile = backupData.saveFolder.getParent().resolve(INDEX_FILE_NAME);
        CompoundTag index = loadExistingIndexData(indexFile);
        if (index == null) {
            return;
        }

        try {
            Files.createDirectories(backupData.saveFolder);
            index.put(backupData.maidUuid, backupData.indexData);
            // 先发布快照，成功后才更新索引；两者均写完才允许轮转旧文件。
            writeAtomically(backupData.entityData, nextSnapshot(backupData.saveFolder, backupData.saveFileName));
            writeAtomically(index, indexFile);
            removeOldBackups(backupData.saveFolder, backupData.maxBackups);
        } catch (IOException e) {
            LOGGER.error("Failed to save maid backup in {}", backupData.saveFolder, e);
        }
    }

    private static Path nextSnapshot(Path folder, String name) throws IOException {
        // 列表和轮转共用文件名字典序。时钟回拨时也要排在该女仆的最后一档之后，
        // 不能用本地时间重填已轮转的空位，否则旧聊天链接会指向新快照。
        Matcher latest = null;
        try (var paths = Files.newDirectoryStream(folder, "*" + BACKUP_FILE_EXTENSION)) {
            for (Path path : paths) {
                String existing = path.getFileName().toString();
                if (existing.compareTo(name) < 0) continue;
                Matcher candidate = SNAPSHOT_NAME.matcher(existing);
                if (candidate.matches() && (latest == null || existing.compareTo(latest.group()) > 0)) {
                    latest = candidate;
                }
            }
        }
        if (latest == null) return folder.resolve(name);
        String stamp = latest.group(1);
        int next = latest.group(2) == null ? 1 : Integer.parseInt(latest.group(2)) + 1;
        if (next > 999999) throw new IOException("Maid backup sequence exhausted for " + stamp);
        // '_' 在 '.' 之后，固定宽度维持旧列表与轮转共用的字典序。
        return folder.resolve(stamp + String.format(Locale.ROOT, "_%06d", next) + BACKUP_FILE_EXTENSION);
    }

    private static void writeAtomically(CompoundTag data, Path target) throws IOException {
        // 同目录临时文件不参与 .dat 列表或轮转。无法原子替换时保留原文件，不退回原地截断。
        Path temp = Files.createTempFile(target.getParent(), target.getFileName() + "-", ".tmp");
        try {
            NbtIo.writeCompressed(data, temp);
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * 仅在索引不存在时初始化。已存在但无法读取时返回 null，防止下次备份覆盖原索引。
     */
    @Nullable
    private static CompoundTag loadExistingIndexData(@NotNull Path indexFile) {
        if (Files.notExists(indexFile, LinkOption.NOFOLLOW_LINKS)) {
            return new CompoundTag();
        }
        if (!Files.isRegularFile(indexFile, LinkOption.NOFOLLOW_LINKS)) {
            LOGGER.warn("Ignoring non-regular maid backup index: {}", indexFile);
            return null;
        }

        try {
            return NbtIo.readCompressed(indexFile, NbtAccounter.create(NBT_READ_LIMIT));
        } catch (IOException | RuntimeException | LinkageError | StackOverflowError e) {
            LOGGER.warn("Cannot read maid backup index, leaving it unchanged: {} ({})", indexFile, e.getClass().getSimpleName());
            return null;
        }
    }

    private static void removeOldBackups(@NotNull Path backupFolder, int maxBackups) {
        try {
            // 保留手工命名的 .dat 的读取入口，但它们不应被删除或挤掉自动快照。
            File[] backupFiles = Arrays.stream(snapshots(backupFolder))
                    .filter(file -> SNAPSHOT_NAME.matcher(file.getName()).matches())
                    .toArray(File[]::new);
            if (backupFiles.length <= maxBackups) {
                return;
            }

            // 按文件名排序，文件名包含时间戳
            Arrays.sort(backupFiles, Comparator.comparing(File::getName));

            // 删除多余的备份文件
            for (int i = 0; i < backupFiles.length - maxBackups; i++) {
                if (!backupFiles[i].delete()) {
                    LOGGER.warn("Failed to delete old backup file: {}", backupFiles[i].getAbsolutePath());
                }
            }
        } catch (Exception e) {
            LOGGER.error("Error while removing old backups in folder: {}", backupFolder, e);
        }
    }

    // 主世界是全服统一的存储位置。女仆所在维度只记录在索引中，与玩家查询时的维度无关。
    @Nullable
    private static Path ownerFolder(MinecraftServer server, UUID ownerId) {
        ServerLevel overworld = server.getLevel(Level.OVERWORLD);
        if (overworld == null) {
            LOGGER.error("Cannot access overworld for maid backups of owner {}", ownerId);
            return null;
        }
        return overworld.getDataStorage().dataFolder.resolve(BACKUPS_FOLDER_NAME).resolve(ownerId.toString());
    }

    @Nullable
    private static Path maidFolder(MinecraftServer server, UUID ownerId, UUID maidId) {
        Path folder = ownerFolder(server, ownerId);
        return folder == null ? null : folder.resolve(maidId.toString());
    }

    private static File[] snapshots(@Nullable Path folder) {
        if (folder == null) {
            return new File[0];
        }
        File[] files = folder.toFile().listFiles(file -> file.getName().endsWith(BACKUP_FILE_EXTENSION)
                && Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS));
        return files == null ? new File[0] : files;
    }

    /**
     * 生成备份文件名
     */
    @NotNull
    public static String generateBackupFileName() {
        return LocalDateTime.now().format(BACKUP_TIME_FORMATTER) + BACKUP_FILE_EXTENSION;
    }

    public record IndexData(
            Component name,
            BlockPos pos,
            String dimension,
            long timestamp) {
        public static final Codec<IndexData> CODEC = RecordCodecBuilder.create(ins -> ins.group(
                ComponentSerialization.CODEC.fieldOf("Name").forGetter(IndexData::name),
                BlockPos.CODEC.fieldOf("Pos").forGetter(IndexData::pos),
                Codec.STRING.fieldOf("Dimension").forGetter(IndexData::dimension),
                Codec.LONG.fieldOf("Timestamp").forGetter(IndexData::timestamp)
        ).apply(ins, IndexData::new));
    }

    /**
     * 备份数据容器类
     */
    private record BackupData(
            Path saveFolder,
            String saveFileName,
            CompoundTag entityData,
            CompoundTag indexData,
            String maidUuid,
            int maxBackups) {
    }
}
