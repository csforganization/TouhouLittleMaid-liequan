package com.github.tartaricacid.touhoulittlemaid.entity.info;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.util.GetJarResources;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import org.apache.commons.lang3.time.StopWatch;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.MarkerManager;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeUnit;

import static com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid.LOGGER;
import static com.github.tartaricacid.touhoulittlemaid.entity.info.ServerCustomPackLoader.PACK_FOLDER;
import static com.github.tartaricacid.touhoulittlemaid.entity.info.ServerCustomPackLoader.SERVER_MAID_MODELS;

public class CommonDefaultPack {
    private static final String DEFAULT_PACK_NAME = "touhou_little_maid-1.0.0";
    private static final String DEFAULT_PACK_PATH = "/assets/" + TouhouLittleMaid.MOD_ID + "/tlm_custom_pack/" + DEFAULT_PACK_NAME;
    private static final Marker MARKER = MarkerManager.getMarker("CommonDefaultPack");

    public static void initCommonDefaultPack() {
        LOGGER.info("common default pack init start...");

        StopWatch watch = StopWatch.createStarted();
        Path folder = PACK_FOLDER.resolve(DEFAULT_PACK_NAME);
        try {
            Files.createDirectories(folder);
            if (FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER) {
                unpackServerData(folder.resolve("assets"));
            } else {
                // 单人世界和局域网主机也要使用完整的模型、贴图及声音。
                GetJarResources.copyFolder(DEFAULT_PACK_PATH, folder);
            }
        } catch (URISyntaxException | IOException e) {
            LOGGER.error(MARKER, "Failed to unpack default pack into {}", folder, e);
        }
        watch.stop();

        double time = watch.getTime(TimeUnit.MICROSECONDS) / 1000.0;
        LOGGER.info("common default pack init finished, cost time: {} ms", time);
    }

    // 与 ServerCustomPackReader.readFolder 一致，仅查看各命名空间的模型索引和第一层角色预设。
    private static void unpackServerData(Path target) throws IOException, URISyntaxException {
        var source = TouhouLittleMaid.class.getResource(DEFAULT_PACK_PATH + "/assets");
        if (source == null) throw new IOException("Missing built-in assets in " + DEFAULT_PACK_PATH);
        try (var domains = Files.newDirectoryStream(Path.of(source.toURI()))) {
            for (Path domain : domains) {
                if (!Files.isDirectory(domain)) continue;
                Path folder = target.resolve(domain.getFileName().toString());
                copyServerFile(domain.resolve(SERVER_MAID_MODELS.getJsonFileName()), folder);
                Path settings = domain.resolve("settings");
                if (!Files.isDirectory(settings)) continue;
                try (var presets = Files.newDirectoryStream(settings, "*.yml")) {
                    for (Path preset : presets) {
                        copyServerFile(preset, folder.resolve("settings"));
                    }
                }
            }
        }
    }

    private static void copyServerFile(Path source, Path folder) {
        if (!Files.isRegularFile(source)) return;
        Path target = folder.resolve(source.getFileName().toString());
        try {
            if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && Files.mismatch(source, target) == -1) return;
            Files.createDirectories(folder);
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LOGGER.error(MARKER, "Failed to update built-in server data {}", target, e);
        }
    }
}
