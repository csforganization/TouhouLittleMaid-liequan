import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.UUID;

/** Inspect only the two test maids in the saved platform chunk, without loading the mod. */
final class CheckBubbleSave {
    public static void main(String[] args) throws IOException {
        if (!Path.of("").toRealPath().getFileName().toString().startsWith("emoji-")
                || !Files.isRegularFile(Path.of("before.log"))) throw new IllegalArgumentException("Wrong test root");
        var ids = new HashSet<>(java.util.List.of(new UUID(0, 6200), new UUID(0, 6201)));
        var overworld = switch (args[0]) {
            case "before" -> Path.of("before");
            case "after" -> Path.of("server/world/dimensions/minecraft/overworld");
            default -> throw new IllegalArgumentException("Wrong test stage");
        };
        for (var tag : FixtureEntityChunk.read(overworld, 0, 0)) {
            var maid = (CompoundTag) tag;
            if (!maid.getStringOr("id", "").equals("touhou_little_maid:maid")) continue;
            UUID uuid = maid.read("UUID", UUIDUtil.CODEC).orElseThrow();
            if (!ids.remove(uuid)) throw new AssertionError("Unexpected or duplicate maid " + uuid);
            long id = uuid.getLeastSignificantBits();
            var flags = maid.getCompoundOrEmpty("fabric:attachments").getCompoundOrEmpty("touhou_little_maid:config")
                    .getLongOr("boolean_value", -1);
            var history = maid.getList("MaidHistoryChat").orElseThrow();
            var newest = history.getCompoundOrEmpty(0);
            var oldest = history.getCompoundOrEmpty(1);
            if (flags != (id == 6200 ? 509 : 477) || history.size() != 2
                    || !newest.getStringOr("role", "").equals("assistant") || !newest.getStringOr("message", "").equals("reply" + id)
                    || !oldest.getStringOr("role", "").equals("user") || !oldest.getStringOr("message", "").equals("ask" + id)
                    || !maid.getStringOr("MaidHistorySummary", "").equals("summary" + id)
                    || maid.getIntOr("MaidLastChatTokenUsage", -1) != id - 6100) {
                throw new AssertionError("Wrong persistent state for " + uuid + " flags=" + flags + " history=" + history);
            }
            var nbt = maid.toString();
            if (nbt.contains("tlm_volatile_") || nbt.contains("tlm_test_probe:marker")) {
                throw new AssertionError("Found a transient bubble marker for " + uuid);
            }
            for (int i = 1; i < args.length; i++) {
                String deadline = args[i];
                if (nbt.contains(deadline)) throw new AssertionError("Found transient key " + deadline + " in " + uuid);
            }
            System.out.println("SAVED " + args[0] + " " + uuid + " flags=" + flags + " messages=" + history + " summary=summary" + id
                    + " tokens=" + (id - 6100) + " absentKeys=" + (args.length - 1));
        }
        if (!ids.isEmpty()) throw new AssertionError("Missing saved maid " + ids);
    }
}
