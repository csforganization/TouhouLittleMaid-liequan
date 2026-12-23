import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Read the stopped soak fixture without opening a Minecraft world or instantiating a maid. */
final class CheckSoakSave {
    private static final Path WORLD = Path.of("server/world");
    private static final Path OVERWORLD = WORLD.resolve("dimensions/minecraft/overworld");
    private static final UUID MAID = new UUID(0, 1800);
    private static final UUID OWNER = UUID.fromString("c6de4cbd-59ca-3417-af5a-6760e70d8788");
    private static final UUID GUEST = UUID.fromString("659272d8-577c-3cc8-979c-3992c68c84f2");
    private static final long LIMIT = 16L << 20;

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static CompoundTag read(Path file) throws IOException {
        return NbtIo.readCompressed(file, NbtAccounter.create(LIMIT));
    }

    private static CompoundTag savedMaid() throws IOException {
        CompoundTag maid = null;
        for (var entry : FixtureEntityChunk.read(OVERWORLD, 0, 0)) {
            var entity = (CompoundTag) entry;
            String id = entity.getStringOr("id", "");
            require(!id.equals("minecraft:item"), "Saved a loose item in the platform chunk");
            if (id.equals("touhou_little_maid:maid")) {
                require(maid == null, "Duplicate maid");
                maid = entity;
            }
        }
        require(maid != null, "Missing saved maid");
        return maid;
    }

    private static String stack(CompoundTag tag) {
        return tag.getStringOr("id", "") + "*" + tag.getIntOr("count", -1);
    }

    private static String player(UUID id) throws IOException {
        var player = read(WORLD.resolve("players/data/" + id + ".dat"));
        require(player.read("UUID", UUIDUtil.CODEC).orElseThrow().equals(id), "Wrong player UUID: " + id);
        var items = player.getList("Inventory").orElseThrow();
        require(items.size() == 1 && items.getCompoundOrEmpty(0).getIntOr("Slot", -1) == 9,
                "Wrong player inventory: " + id + " " + items);
        return stack(items.getCompoundOrEmpty(0));
    }

    private static String inspect(CompoundTag maid) {
        require(maid.getStringOr("id", "").equals("touhou_little_maid:maid")
                && maid.read("UUID", UUIDUtil.CODEC).orElseThrow().equals(MAID)
                && maid.read("Owner", UUIDUtil.CODEC).orElseThrow().equals(OWNER), "Wrong maid or owner UUID");
        require(maid.getCompoundOrEmpty("fabric:attachments").getCompoundOrEmpty("touhou_little_maid:config")
                .getLongOr("boolean_value", -1) == 500L, "Unexpected config");
        require(maid.getCompoundOrEmpty("equipment").isEmpty(), "Unexpected equipment");
        for (String key : List.of("MaidBaubleInventory", "MaidHideInventory", "MaidTaskInventory")) {
            var items = maid.getCompound(key).orElseThrow().getList("stacks").orElseThrow();
            require(items.stream().allMatch(tag -> tag instanceof CompoundTag item && item.isEmpty()), "Items in " + key);
        }
        var items = maid.getCompoundOrEmpty("MaidInventory").getList("stacks").orElseThrow();
        require(items.size() == 36 && items.stream().skip(1).allMatch(tag -> tag instanceof CompoundTag item && item.isEmpty()),
                "Unexpected maid storage: " + items);
        return stack(items.getCompoundOrEmpty(0));
    }

    public static void main(String[] args) throws IOException {
        require(Path.of("").toRealPath().getFileName().toString().startsWith("soak-") && Files.isRegularFile(Path.of("restored.log")),
                "Run inside a completed soak fixture");
        int swaps = Integer.parseInt(args[0]);
        var stacks = List.of("minecraft:diamond*13", "minecraft:emerald*7");
        String owner = player(OWNER), guest = player(GUEST), maid = inspect(savedMaid());
        require(owner.equals(stacks.get(swaps % 2)) && maid.equals(stacks.get(1 - swaps % 2))
                && guest.equals("minecraft:lapis_lazuli*19"), "Final totals: " + List.of(owner, guest, maid));
        System.out.println("SAVED swaps=" + swaps + " owner=" + owner + " guest=" + guest + " maid=" + maid);
        Path folder = OVERWORLD.resolve("data/maid_backups/" + OWNER);
        var entry = read(folder.resolve("index.dat")).getCompound(MAID.toString()).orElseThrow();
        require(entry.getStringOr("Dimension", "").equals("minecraft:overworld")
                && Arrays.equals(entry.getIntArray("Pos").orElseThrow(), new int[]{8, 80, 8})
                && entry.getLongOr("Timestamp", 0L) > 0, "Wrong maid backup index: " + entry);
        try (var paths = Files.list(folder.resolve(MAID.toString()))) {
            var files = paths.filter(p -> p.toString().endsWith(".dat")).sorted().toList();
            require(files.size() == 3, "Retention: " + files);
            for (Path file : files) {
                String contents = inspect(read(file));
                require(stacks.contains(contents), "Bad backup: " + file + " " + contents);
                System.out.println("SAVED " + file.getFileName() + " maid=" + contents);
            }
        }
        System.out.println("PASS: offline player UUIDs and inventories, entity chunk, owner, config, four maid inventories, index position and three snapshots");
    }
}
