package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.util.TreeSet;

/** Compare IDs exposed by each running jar, not just resource filenames. */
final class LegacyRegistries {
    private static final String NAMESPACE = "touhou_little_maid";

    static java.util.UUID ownerId() {
        return "1".equals(System.getenv("TLM_LEGACY_REAL_CLIENT"))
                ? java.util.UUID.nameUUIDFromBytes("OfflinePlayer:TlmTest".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                : new java.util.UUID(1, 800);
    }

    static void compare(ServerLevel level, boolean old) throws IOException {
        var keys = new TreeSet<String>();
        for (var registry : BuiltInRegistries.REGISTRY) {
            for (var key : registry.keySet()) {
                if (key.getNamespace().equals(NAMESPACE)) keys.add(registry.key().identifier() + " " + key);
            }
        }
        level.registryAccess().registries().forEach(entry -> {
            for (var key : entry.value().keySet()) {
                if (key.getNamespace().equals(NAMESPACE)) keys.add(entry.key().identifier() + " " + key);
            }
        });
        for (var key : TaskManager.getTaskMap().keySet()) {
            if (key.getNamespace().equals(NAMESPACE)) keys.add("maid_task " + key);
        }
        var world = level.getServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        var file = world.getParent().getParent().resolve("old-registry.txt");
        if (old) {
            if (keys.size() < 100) throw new AssertionError("Legacy registries unavailable");
            Files.write(file, keys);
            System.out.println("TLM_PROBE CHECK old registry keys=" + keys.size());
        } else {
            var missing = new TreeSet<>(Files.readAllLines(file));
            int count = missing.size();
            missing.removeAll(keys);
            Files.write(file.resolveSibling("missing-registries.txt"), missing);
            System.out.println("TLM_PROBE CHECK old registry keys=" + count + " target=" + keys.size()
                    + " missing=" + missing.size());
            if (count < 100 || !missing.isEmpty()) throw new AssertionError(missing);
        }
    }
}
