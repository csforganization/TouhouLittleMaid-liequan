import com.google.gson.Gson;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Cross-check the stopped fixture's white fox scroll index and actual entity storage. */
final class CheckTombIndex {
    private static final Path OVERWORLD = Path.of("server/world/dimensions/minecraft/overworld");
    private static final List<String> INVENTORIES = List.of("MaidInventory", "MaidBaubleInventory",
            "MaidHideInventory", "MaidTaskInventory");
    private static final UUID HIDDEN_STAND = new UUID(0, 5102);

    private record Expected(UUID maid, UUID owner, UUID grave, int[] pos, Map<String, Integer> items, boolean dying) {}

    private static UUID uuid(CompoundTag tag, String key) {
        return tag.read(key, UUIDUtil.CODEC).orElseThrow();
    }

    private static void checkLoot(CompoundTag tomb, Expected expected) {
        var remaining = new HashMap<>(expected.items);
        for (var entry : tomb.getCompound("TombstoneItems").orElseThrow().getList("stacks").orElseThrow()) {
            var stack = (CompoundTag) entry;
            if (stack.isEmpty()) continue;
            var id = stack.getStringOr("id", "");
            var count = remaining.remove(id);
            if (count == null || count != stack.getIntOr("count", -1)) {
                throw new AssertionError("Unexpected, duplicate or wrong count: " + id + " in " + expected.grave);
            }
            if (id.equals("touhou_little_maid:film")) {
                var film = stack.getCompoundOrEmpty("components").getCompound("touhou_little_maid:maid_info").orElseThrow();
                if (!"touhou_little_maid:maid".equals(film.getStringOr("id", ""))
                        || !expected.maid.equals(uuid(film, "UUID")) || !expected.owner.equals(uuid(film, "Owner"))
                        || film.contains("MaidTombstoneHandled") || film.contains("equipment")
                        || INVENTORIES.stream().anyMatch(film::contains)) {
                    throw new AssertionError("Wrong film identity or retained death state/inventory: " + expected.grave);
                }
            }
        }
        if (!remaining.isEmpty()) throw new AssertionError("Missing loot for " + expected.grave + ": " + remaining);
    }

    private static void checkDying(CompoundTag maid, Expected expected) {
        if (expected == null || !expected.dying || !expected.maid.equals(uuid(maid, "UUID"))
                || maid.getFloatOr("Health", Float.NaN) != 0 || !maid.getBooleanOr("MaidTombstoneHandled", false)
                || !maid.getCompoundOrEmpty("equipment").isEmpty()) {
            throw new AssertionError("Unexpected maid or incomplete death handoff: " + uuid(maid, "UUID"));
        }
        for (var key : INVENTORIES) {
            var stacks = maid.getCompound(key).orElseThrow().getList("stacks").orElseThrow();
            if (!stacks.stream().allMatch(tag -> tag instanceof CompoundTag item && item.isEmpty())) {
                throw new AssertionError("Items left in dying maid: " + key);
            }
        }
    }

    private static void checkEntities(Map<UUID, Expected> owners) throws IOException {
        var seen = new HashSet<UUID>();
        int dying = 0;
        for (var entry : FixtureEntityChunk.read(OVERWORLD, 0, 0)) {
            var entity = (CompoundTag) entry;
            switch (entity.getStringOr("id", "")) {
                case "minecraft:item" -> throw new AssertionError("Loose item on the platform");
                case "touhou_little_maid:maid" -> {
                    checkDying(entity, owners.get(uuid(entity, "Owner")));
                    dying++;
                }
                case "touhou_little_maid:tombstone" -> {
                    var owner = uuid(entity, "OwnerId");
                    var expected = owners.get(owner);
                    if (expected == null || !seen.add(owner) || !expected.grave.equals(uuid(entity, "UUID"))) {
                        throw new AssertionError("Unexpected, duplicate or changed tomb for " + owner);
                    }
                    checkLoot(entity, expected);
                }
            }
        }
        if (!seen.equals(owners.keySet()) || dying != owners.values().stream().filter(Expected::dying).count()) {
            throw new AssertionError("Wrong saved population: owners=" + seen + " dying=" + dying);
        }
        // The original occupant must survive in its untracked chunk, not just disappear from the lookup.
        long stands = FixtureEntityChunk.read(OVERWORLD, 128, 128).stream().map(CompoundTag.class::cast)
                .filter(e -> "minecraft:armor_stand".equals(e.getStringOr("id", "")) && HIDDEN_STAND.equals(uuid(e, "UUID")))
                .count();
        if (stands != 1) throw new AssertionError("Hidden UUID occupant count: " + stands);
        System.out.println("SAVED graves=" + seen.size() + " exact loot and clean films; dying=" + dying
                + " loose=0 hiddenStand=" + HIDDEN_STAND);
    }

    public static void main(String[] args) throws IOException {
        if (!Path.of("").toRealPath().getFileName().toString().startsWith("tombstone-")
                || !Files.isRegularFile(Path.of("death.log")) || args.length != 1) {
            throw new IllegalArgumentException("Run inside the stopped tombstone fixture, with expected graves as JSON");
        }
        var file = OVERWORLD.resolve("data/touhou_little_maid/world_data.dat");
        var root = NbtIo.readCompressed(file, NbtAccounter.create(16L << 20));
        var index = root.getCompound("data").orElseThrow().getCompound("MaidTombstones").orElseThrow();
        var owners = new HashMap<UUID, Expected>();
        var graves = new HashSet<UUID>();
        for (var expected : new Gson().fromJson(args[0], Expected[].class)) {
            var owner = expected.owner;
            var grave = expected.grave;
            var entries = index.getList(owner.toString()).orElseThrow();
            var row = entries.getCompoundOrEmpty(0);
            if (owners.put(owner, expected) != null || !graves.add(grave) || entries.size() != 1
                    || !owner.equals(uuid(row, "OwnerId")) || !grave.equals(uuid(row, "TombstoneId"))
                    || !Arrays.equals(expected.pos, row.getIntArray("ChunkPos").orElseThrow())
                    || !"minecraft:overworld".equals(row.getStringOr("Dimension", "")) || row.getLongOr("Timestamp", 0) <= 0) {
                throw new AssertionError("Wrong grave for " + owner + ": " + entries);
            }
        }
        if (owners.isEmpty() || owners.size() != index.keySet().size()) throw new AssertionError("Unexpected owners: " + index.keySet());
        System.out.println("INDEX " + owners.size() + " distinct owners and graves; one matching row, position and dimension each");
        checkEntities(owners);
    }
}
