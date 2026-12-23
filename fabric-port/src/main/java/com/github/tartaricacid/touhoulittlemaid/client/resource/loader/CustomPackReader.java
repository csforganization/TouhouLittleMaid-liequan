package com.github.tartaricacid.touhoulittlemaid.client.resource.loader;

import com.github.tartaricacid.touhoulittlemaid.client.resource.accessor.FileResourceAccessor;
import com.github.tartaricacid.touhoulittlemaid.client.resource.accessor.ZipResourceAccessor;
import com.github.tartaricacid.touhoulittlemaid.client.sound.CustomSoundLoader;
import com.github.tartaricacid.touhoulittlemaid.util.ZipFileCheck;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.MarkerManager;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import static com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid.LOGGER;

final class CustomPackReader {
    private static final Marker MARKER = MarkerManager.getMarker("CustomPackReader");

    static void readFolder(File root) {
        try {
            File[] domainFiles = root.toPath()
                    .resolve("assets")
                    .toFile()
                    .listFiles((dir, name) -> true);
            if (domainFiles == null) {
                return;
            }
            Path rootPath = root.toPath();
            var accessor = new FileResourceAccessor(rootPath);
            for (File domainDir : domainFiles) {
                if (domainDir.isDirectory()) {
                    String domain = domainDir.getName();
                    MaidPackLoader.loadPack(accessor, domain);
                    ChairPackLoader.loadPack(accessor, domain);
                    LanguageLoader.readLanguageFile(rootPath, domain);
                    CustomSoundLoader.loadSoundPack(rootPath, domain);
                }
            }
        } catch (IOException ioException) {
            LOGGER.error(MARKER, "Failed to read custom pack folder {}", root, ioException);
        }
    }

    static void readZip(File file) {
        try (ZipFile zipFile = new ZipFile(file)) {
            var accessor = new ZipResourceAccessor(file.toPath());
            for (String domain : ZipFileCheck.packDomains(zipFile)) {
                MaidPackLoader.loadPack(accessor, domain);
                ChairPackLoader.loadPack(accessor, domain);
                CustomSoundLoader.loadSoundPack(zipFile, domain);
            }
            var entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                LanguageLoader.readLanguageFile(zipFile, entries.nextElement().getName());
            }
        } catch (IOException ioException) {
            LOGGER.error(MARKER, "Failed to read custom pack zip {}", file.getName(), ioException);
        }
    }
}
