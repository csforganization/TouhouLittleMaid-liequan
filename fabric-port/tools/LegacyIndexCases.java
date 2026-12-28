package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.world.backups.MaidBackupsManager;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import com.github.tartaricacid.touhoulittlemaid.network.message.FoxScrollPackage;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.UUID;

import static dev.liequan.smoke.LegacyWorldProbe.*;

/** Test-only. Persist damaged rows alongside real location data and recoverable records in a disposable world. */
final class LegacyIndexCases {
    private static final UUID OWNER = new UUID(8, 320);
    private static final String KEY = OWNER.toString();
    private static final String MARKER = "fixture-private-marker";
    private static final String DIMENSION = "minecraft:overworld";
    private static final BlockPos POS = new BlockPos(10, 80, 10);

    @SuppressWarnings("unchecked")
    static void run(ServerLevel level, boolean restart) throws Exception {
        var ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
        var store = level.getDataStorage();
        var locations = MaidWorldData.factory();
        var field = MaidArchive.class.getDeclaredField("TYPE");
        field.setAccessible(true);
        var archiveType = (SavedDataType<MaidArchive>) field.get(null);
        var photo = ((Container) level.getBlockEntity(new BlockPos(6, 80, 6))).getItem(19);
        var known = record(photo, 330);
        var ambiguous = record(photo, 331);
        var other = ambiguous.copy();
        other.getCompoundOrEmpty("Maid").store("Owner", UUIDUtil.CODEC, OWNER);
        var bad = record(photo, 332);
        bad.getCompoundOrEmpty("Maid").putString("Owner", MARKER);
        var badState = record(photo, 333);
        badState.putString("State", MARKER);
        var badDeleted = record(photo, 334);
        var deletions = new CompoundTag();
        deletions.putLong("slot", -7L);
        badDeleted.put("Deleted", deletions);
        var unknown = new CompoundTag();
        unknown.putString("opaque", MARKER);
        var opaque = StringTag.valueOf(MARKER);
        var healthy = new MaidInfo(DIMENSION, POS, OWNER, id(320), 22, Component.literal("good"));
        var good = (CompoundTag) MaidInfo.MAID_INFO_CODEC.encodeStart(ops, healthy).getOrThrow();
        var broken = good.copy();
        broken.store("MaidId", UUIDUtil.CODEC, id(321));
        broken.putString("Dimension", MARKER + " bad");
        var wrong = good.copy();
        wrong.store("MaidId", UUIDUtil.CODEC, id(322));
        wrong.store("OwnerId", UUIDUtil.CODEC, id(909));
        var grave = (CompoundTag) MaidInfo.TOMBS_STONE_CODEC.encodeStart(ops, healthy).getOrThrow();
        var badGrave = grave.copy();
        badGrave.putString("TombstoneId", MARKER);
        if (!restart) {
            roots(ops, locations, archiveType, photo);
            deepRoots(level, ops, locations, archiveType, photo);
            var index = (CompoundTag) locations.codec().encodeStart(ops, MaidWorldData.get(level)).getOrThrow();
            var excess = new ListTag();
            excess.add(StringTag.valueOf(MARKER));
            excess.add(unknown.copy());
            index.put("LiequanUnparsedIndex", excess);
            var alive = new ListTag();
            alive.add(broken.copy());
            alive.add(good);
            alive.add(wrong.copy());
            index.getCompoundOrEmpty("MaidInfos").put(KEY, alive);
            index.getCompoundOrEmpty("MaidInfos").putInt(MARKER, 123);
            var dead = new ListTag();
            dead.add(badGrave.copy());
            dead.add(grave);
            index.getCompoundOrEmpty("MaidTombstones").put(KEY, dead);
            check(!MaidWorldData.CODEC.parse(ops, index).isSuccess(), "strict preflight accepted bad rows");
            check(MaidWorldData.original(ops, index).isEmpty(), "preflight accepted ambiguous index");
            var mixed = locations.codec().parse(ops, index).getOrThrow();
            store.set(locations, mixed);
            mixed.setDirty();
            var archive = (ListTag) archiveType.codec().encodeStart(ops, MaidArchive.get(level)).getOrThrow();
            for (var entry : List.of(known, ambiguous, other, bad, badState, badDeleted, unknown, opaque)) archive.add(entry.copy());
            var restored = archiveType.codec().parse(ops, archive).getOrThrow();
            store.set(archiveType, restored);
            restored.setDirty();
        }
        var current = MaidWorldData.get(level);
        check(current.getInfos(OWNER).equals(List.of(healthy)) && current.getTombstones(OWNER).equals(List.of(healthy)),
                "valid rows were hidden or bad rows became accessible");
        check(current.containsMaid(id(321)) && !current.uniqueOwner(OWNER, id(321))
                && current.containsMaid(id(322)) && !current.uniqueOwner(OWNER, id(322)), "unreadable ID not reserved");
        var after = (CompoundTag) locations.codec().encodeStart(ops, current).getOrThrow();
        var excess = after.getListOrEmpty("LiequanUnparsedIndex");
        check(excess.size() == 2 && opaque.equals(excess.get(0)) && unknown.equals(excess.get(1)), "overflow changed");
        var living = after.getCompoundOrEmpty("MaidInfos").getListOrEmpty(KEY);
        var graves = after.getCompoundOrEmpty("MaidTombstones").getListOrEmpty(KEY);
        check(living.size() == 3 && living.get(0).equals(broken) && living.get(1).equals(good) && living.get(2).equals(wrong)
                && after.getCompoundOrEmpty("MaidInfos").getIntOr(MARKER, 0) == 123, "location data lost");
        check(graves.size() == 2 && graves.get(0).equals(badGrave) && graves.get(1).equals(grave), "grave data lost");
        var archive = MaidArchive.get(level);
        check(archive.find(id(330)) != null && !archive.items(level, archive.find(id(330))).isEmpty()
                && archive.find(id(331)) == null && archive.find(id(332)) == null, "archive isolation");
        for (int n : List.of(321, 322, 331, 332, 333, 334)) {
            var candidate = alternate(photo, n);
            var original = candidate.copy();
            check(!use(owner(level), candidate, 7) && ItemStack.matches(candidate, original)
                    && archive.find(id(n)) == null, "reserved UUID redeemed " + n);
        }
        var output = (ListTag) archiveType.codec().encodeStart(ops, archive).getOrThrow();
        for (var entry : List.of(known, ambiguous, other, bad, badState, badDeleted, unknown, opaque)) {
            check(output.stream().filter(entry::equals).count() == 1, "missing or duplicated archive data");
        }
        backups(level, photo, restart);
        if (!restart) scroll(level);
        System.out.println("TLM_PROBE CHECK mixed indexes: live and grave valid rows, 6 reserved IDs, 7 retained archive records,"
                + " malformed backup listing skipped, healthy snapshot readable, restart=" + restart);
    }

    private static void roots(RegistryOps<Tag> ops, SavedDataType<MaidWorldData> locations,
                              SavedDataType<MaidArchive> archive, ItemStack photo) {
        for (var root : List.<Tag>of(StringTag.valueOf(MARKER), IntTag.valueOf(11), record(photo, 339))) {
            var index = locations.codec().parse(ops, root).getOrThrow();
            var held = (CompoundTag) locations.codec().encodeStart(ops, index).getOrThrow();
            check(held.getListOrEmpty("LiequanUnparsedIndex").getCompoundOrEmpty(0)
                    .get("LiequanUnparsedRoot").equals(root) && MaidWorldData.original(ops, held).isEmpty(), "index root");
            var a = archive.codec().parse(ops, root).getOrThrow();
            check(a.find(id(339)) == null, "bad root registered");
            var records = (ListTag) archive.codec().encodeStart(ops, a).getOrThrow();
            check(records.size() == 1 && root.equals(records.getCompoundOrEmpty(0).get("LiequanUnparsedArchive")),
                    "archive root lost");
            for (int i = 0; i < 3; i++) {
                var live = locations.codec().parse(ops, held.copy()).getOrThrow();
                var restored = archive.codec().parse(ops, records.copy()).getOrThrow();
                check(held.equals(locations.codec().encodeStart(ops, live).getOrThrow())
                        && records.equals(archive.codec().encodeStart(ops, restored).getOrThrow()), "growing quarantine");
            }
        }
        System.out.println("TLM_PROBE CHECK malformed roots preserved, 2 tables x 3 root types x 3 repeat saves");
    }

    private static Tag savedData(Tag data) throws Exception {
        var file = new CompoundTag();
        file.put("data", data);
        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(file, bytes);
        return NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()),
                NbtAccounter.create(4L << 20)).get("data");
    }

    private static CompoundTag deep(CompoundTag raw, int layers) {
        var next = raw;
        for (int i = 0; i < layers; i++) {
            var child = new CompoundTag();
            next.put("Nested", child);
            next = child;
        }
        next.putInt("IndexMarker", 291);
        return raw;
    }

    private static void deepRoots(ServerLevel level, RegistryOps<Tag> ops, SavedDataType<MaidWorldData> locations,
                                  SavedDataType<MaidArchive> archive, ItemStack photo) throws Exception {
        var problems = new ArrayList<String>();
        var broken = (CompoundTag) savedData(deep(record(photo, 339), 509));
        var candidate = new EntityMaid(level);
        candidate.setUUID(id(339));
        for (boolean position : List.of(true, false)) {
            String label = position ? "location" : "archive";
            try {
                Tag before = broken;
                for (int round = 0; round < 3; round++) {
                    Tag stored;
                    CompoundTag payload;
                    if (position) {
                        var parsed = locations.codec().parse(ops, before).getOrThrow();
                        stored = savedData(locations.codec().encodeStart(ops, parsed).getOrThrow());
                        payload = ((CompoundTag) stored).getListOrEmpty("LiequanUnparsedIndex")
                                .getCompoundOrEmpty(0).getCompoundOrEmpty("LiequanUnparsedRoot");
                    } else {
                        var parsed = archive.codec().parse(ops, before).getOrThrow();
                        if (parsed.prepare(candidate)) problems.add(label + "-unreserved");
                        stored = savedData(archive.codec().encodeStart(ops, parsed).getOrThrow());
                        payload = ((ListTag) stored).getCompoundOrEmpty(0).getCompoundOrEmpty("LiequanUnparsedArchive");
                    }
                    if (payload.contains("LiequanRawNbtGzip")) {
                        var gzip = payload.getByteArray("LiequanRawNbtGzip").orElseThrow();
                        payload = NbtIo.readCompressed(new ByteArrayInputStream(gzip), NbtAccounter.create(4L << 20));
                    }
                    if (!payload.equals(broken)) problems.add(label + "-original");
                    if (round > 0 && !before.equals(stored)) problems.add(label + "-changed");
                    before = stored;
                }
            } catch (Exception | StackOverflowError failure) {
                problems.add(label + "-" + failure.getClass().getSimpleName());
            }
        }
        // A section saved as a list instead of an owner map is wrapped on save. Its UUID must stay reserved.
        var live = new CompoundTag();
        var list = new ListTag();
        var row = deep(new CompoundTag(), 507);
        row.store("MaidId", UUIDUtil.CODEC, id(337));
        list.add(row);
        live.put("MaidInfos", list);
        Tag input = savedData(live);
        try {
            for (int i = 0; i < 3; i++) {
                var parsed = locations.codec().parse(ops, input).getOrThrow();
                if (!parsed.containsMaid(id(337))) problems.add("group-unreserved");
                var output = (CompoundTag) savedData(locations.codec().encodeStart(ops, parsed).getOrThrow());
                var retained = output.getListOrEmpty("LiequanUnparsedIndex")
                        .getCompoundOrEmpty(0).getListOrEmpty("MaidInfos").getCompoundOrEmpty(0);
                if (retained.contains("LiequanRawNbtGzip")) {
                    var bytes = retained.getByteArray("LiequanRawNbtGzip").orElseThrow();
                    retained = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.create(4L << 20));
                }
                if (!row.equals(retained)) problems.add("group-original");
                if (i > 0 && !output.equals(input)) problems.add("group-changed");
                input = output;
            }
        } catch (Exception | StackOverflowError failure) {
            problems.add("group-" + failure.getClass().getSimpleName());
        }
        System.out.println("TLM_PROBE CHECK 511-layer archive and location roots, three disk round trips " + problems);
        check(problems.isEmpty(), "deep index " + problems);
    }

    private static void scroll(ServerLevel level) {
        var rows = new ArrayList<MaidInfo>();
        var ordinary = Component.translatable("entity.touhou_little_maid.maid");
        var longName = Component.literal("玉".repeat(1600));
        var largeHover = Component.literal("small").withStyle(style -> style.withHoverEvent(
                new HoverEvent.ShowText(Component.literal("X".repeat(8192)))));
        for (int i = 0; i < 2501; i++) {
            String dim = i < 1800 ? DIMENSION : "example:dim_" + i + "_" + "d".repeat(1900);
            var name = i % 3 == 0 ? ordinary : i % 3 == 1 ? longName : largeHover;
            rows.add(new MaidInfo(dim, POS, OWNER, id(i + 7000), i, name));
        }
        var seen = new BitSet();
        int offset = 0, pages = 0, maxBytes = 0;
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        try {
            while (offset < rows.size()) {
                var batch = FoxScrollPackage.batch(level.registryAccess(), rows, offset);
                check(batch.end() > offset && batch.end() - offset <= 1024, "scroll page progress");
                buf.clear();
                FoxScrollPackage.STREAM_CODEC.encode(buf, batch.message());
                check(buf.readableBytes() <= 512 * 1024, "scroll payload too large");
                maxBytes = Math.max(maxBytes, buf.readableBytes());
                var received = FoxScrollPackage.STREAM_CODEC.decode(buf);
                check(!buf.isReadable(), "scroll trailing bytes");
                for (var group : received.data().entrySet()) {
                    for (var row : group.getValue()) {
                        int i = Math.toIntExact(row.timestamp());
                        check(i >= offset && i < batch.end() && !seen.get(i)
                                && rows.get(i).dimension().equals(group.getKey()), "lost or duplicate scroll row");
                        seen.set(i);
                        check(i % 3 == 0 ? ordinary.equals(row.name()) : i % 3 == 1 ? row.name().getString().length() == 128
                                : row.name().getString().equals("small") && row.name().getStyle().getHoverEvent() == null,
                                "scroll name projection " + i);
                    }
                }
                offset = batch.end();
                pages++;
            }
        } finally {
            buf.release();
        }
        check(seen.cardinality() == rows.size() && pages >= 4 && longName.getString().length() == 1600
                && largeHover.getStyle().getHoverEvent() != null, "scroll snapshot changed");
        System.out.println("TLM_PROBE CHECK fox scroll encoded and decoded " + rows.size() + " rows without loss, batches="
                + pages + " maximum=" + maxBytes + " bytes");
    }

    private static CompoundTag record(ItemStack photo, int n) {
        var record = new CompoundTag();
        record.putString("Name", "row-" + n);
        record.putString("State", "photo");
        record.put("Maid", alternate(photo, n).get(InitDataComponent.MAID_INFO).copyTag());
        return record;
    }

    private static void backups(ServerLevel level, ItemStack photo, boolean restart) throws Exception {
        var server = level.getServer();
        var owner = FakePlayer.get(level, new GameProfile(OWNER, "IndexTest"));
        var path = server.getWorldPath(LevelResource.ROOT).resolve("dimensions/minecraft/overworld/data/maid_backups")
                .resolve(KEY);
        var file = path.resolve("index.dat");
        var folder = path.resolve(id(340).toString());
        var validFile = folder.resolve("healthy.dat");
        var damagedFile = folder.resolve("damaged.dat");
        if (!restart) {
            check(!Files.exists(path), "unexpected existing test player");
            Files.createDirectories(folder);
            var index = new CompoundTag();
            var data = new MaidBackupsManager.IndexData(Component.literal("good"), POS, DIMENSION, 11);
            var healthy = MaidBackupsManager.IndexData.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
            index.put(id(340).toString(), healthy);
            index.put(MARKER, healthy.copy());
            var bad = (CompoundTag) healthy.copy();
            bad.put("Name", IntTag.valueOf(1));
            index.put(id(341).toString(), bad);
            NbtIo.writeCompressed(index, file);
            var maid = record(photo, 340).getCompoundOrEmpty("Maid");
            maid.store("Owner", UUIDUtil.CODEC, OWNER);
            NbtIo.writeCompressed(maid, validFile);
            maid.getCompoundOrEmpty("MaidSchedulePos").putString("Dimension", MARKER + " bad");
            NbtIo.writeCompressed(maid, damagedFile);
        }
        var previous = Files.readAllBytes(file);
        var original = Files.readAllBytes(damagedFile);
        var parsed = MaidBackupsManager.getMaidIndexMap(owner);
        check(parsed.size() == 1 && parsed.containsKey(id(340)), "backup neighbors");
        var archive = MaidArchive.get(level);
        var bad = MaidBackupsManager.getMaidBackFile(owner, id(340), "damaged.dat");
        var good = MaidBackupsManager.getMaidBackFile(owner, id(340), "healthy.dat");
        check(!bad.isEmpty() && !good.isEmpty() && archive.backupPhoto(owner, id(340), bad).isEmpty()
                && !archive.backupPhoto(owner, id(340), good).isEmpty() && archive.find(id(340)) == null, "backup eligibility");
        check(Arrays.equals(previous, Files.readAllBytes(file)) && Arrays.equals(original, Files.readAllBytes(damagedFile)),
                "backup input changed");
    }
}
