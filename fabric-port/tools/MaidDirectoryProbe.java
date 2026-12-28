package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidSlots;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.*;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidNameFilterPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidNamesPackage;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.*;

/** Synthetic directory only. Never persist the synthetic records or spawn entities in chunks. */
public final class MaidDirectoryProbe implements DedicatedServerModInitializer {
    private static final int SIZE = 10_000;
    private static final int OWNERS_COUNT = 1_000;
    private static Method filter;
    private static Method directory;
    private static Method ownerDirectory;

    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String cmd : List.of("tlm_directory", "tlm_integer1", "tlm_integer2")) {
                dispatcher.register(Commands.literal(cmd).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        double reduction = ServerConfig.GOHEI_QUICK_CHARGE.get();
                        double expected = cmd.endsWith("1") ? 1 : cmd.endsWith("2") ? 2 : 0.5;
                        check(reduction == expected, "config was " + reduction + ", expected " + expected);
                        boolean offhand = ServerConfig.GOHEI_OFFHAND.get();
                        check(offhand == !cmd.equals("tlm_integer2"), "unexpected offhand setting " + offhand);
                        double spread = ServerConfig.GOHEI_SPREAD.get();
                        boolean fair = ServerConfig.HANETSUKI_FAIR.get();
                        check(spread == (offhand ? 1 : 0) && fair == offhand, "spread/fair persistence");
                        check(ServerConfig.playerPowerLimit() == (offhand ? 5 : 20), "integer server limit");
                        if (cmd.equals("tlm_directory")) test(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS " + cmd + " quick=" + reduction + " offhand=" + offhand
                                + " spread=" + spread + " fair=" + fair + " limit=" + ServerConfig.playerPowerLimit());
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                }));
            }
        });
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    @FunctionalInterface private interface Sample { int run(int i) throws Exception; }

    // Do not print until after timing the completion of the asynchronous result.
    private record Submission(long cpu, long bytes) {
        private static final com.sun.management.ThreadMXBean THREAD =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

        static Submission sample() {
            return new Submission(THREAD.getCurrentThreadCpuTime(), THREAD.getCurrentThreadAllocatedBytes());
        }

        void report(String label, Submission end, long elapsed) {
            check(cpu >= 0 && bytes >= 0 && end.cpu >= cpu && end.bytes >= bytes, "thread metrics");
            System.out.printf(Locale.ROOT, "TLM_METRIC %s n=1 cpuUs=%.3f bytes=%d wallUs=%.3f%n",
                    label, (end.cpu - cpu) / 1e3, end.bytes - bytes, elapsed / 1e3);
        }
    }

    private static void measure(String label, int count, Sample operation) throws Exception {
        long sum = 0;
        long[] ns = new long[count];
        for (int i = 0; i < Math.min(count, 20); i++) operation.run(i);
        var metrics = new ServerMetrics();
        metrics.start();
        for (int i = 0; i < count; i++) {
            long start = System.nanoTime();
            sum += operation.run(i);
            ns[i] = System.nanoTime() - start;
        }
        metrics.finish("directory_" + label, count);
        Arrays.sort(ns);
        System.out.printf(Locale.ROOT, "TLM_PROBE %s n=%d p50=%.4fms p95=%.4fms max=%.4fms sum=%d%n",
                label, count, ns[count / 2] / 1e6, ns[(int) (count * 0.95)] / 1e6, ns[count - 1] / 1e6, sum);
    }

    @SuppressWarnings("unchecked")
    private static List<Row> rows(Object index, boolean owners, UUID family, String search) throws Exception {
        return (List<Row>) filter.invoke(index, owners, family, search, Set.of());
    }

    @SuppressWarnings("unchecked")
    private static void nameIndex(Object catalog, RegistryFriendlyByteBuf buf, UUID family) throws Exception {
        var request = catalog.getClass().getDeclaredMethod("names", boolean.class, UUID.class);
        request.setAccessible(true);
        var pending = (CompletableFuture<?>) request.invoke(catalog, false, null);
        check(request.invoke(catalog, false, null) == pending, "name table rebuilt");
        var table = pending.get(10, TimeUnit.SECONDS);
        var labels = table.getClass().getDeclaredMethod("labels");
        var limited = table.getClass().getDeclaredMethod("limited");
        var collect = table.getClass().getDeclaredMethod("collect", List.class);
        labels.setAccessible(true);
        limited.setAccessible(true);
        collect.setAccessible(true);
        var names = (List<String>) labels.invoke(table);
        check(!(boolean) limited.invoke(table) && names.size() == SIZE / 2 + 1, "deduplication " + names.size());
        check(names.stream().noneMatch(s -> s.startsWith("Owner-") || s.equals("Anchor")), "non-Chinese name included");
        var familyTable = ((CompletableFuture<?>) request.invoke(catalog, false, family)).get(10, TimeUnit.SECONDS);
        check(((List<?>) labels.invoke(familyTable)).size() == 1, "family aliases");
        var ownerTable = ((CompletableFuture<?>) request.invoke(catalog, true, null)).get(10, TimeUnit.SECONDS);
        check(((List<?>) labels.invoke(ownerTable)).isEmpty(), "plain owner labels");
        var packet = new MaidNamesPackage(OPEN, names, false);
        buf.clear();
        MaidNamesPackage.STREAM_CODEC.encode(buf, packet);
        int nameBytes = buf.readableBytes();
        check(packet.equals(MaidNamesPackage.STREAM_CODEC.decode(buf)) && !buf.isReadable(), "name codec");
        var matches = new BitSet();
        matches.set(names.indexOf("女仆 Sakura-9999"));
        matches.set(names.size() - 1);
        var search = new MaidNameFilterPackage(OPEN, "nvpu", matches.toByteArray());
        buf.clear();
        MaidNameFilterPackage.STREAM_CODEC.encode(buf, search);
        int matchBytes = buf.readableBytes();
        var decoded = MaidNameFilterPackage.STREAM_CODEC.decode(buf);
        check(BitSet.valueOf(decoded.matches()).equals(matches) && !buf.isReadable(), "mask codec");
        var found = new HashSet<String>();
        matches.stream().forEach(bit -> found.add(names.get(bit)));
        var rows = (List<Row>) filter.invoke(catalog, false, null, "nvpu", found);
        check(rows.stream().allMatch(row -> found.contains(row.name()))
                && rows.stream().anyMatch(row -> row.name().equals("女仆 Sakura-9999")), "mask missed last page");
        var edge = new ArrayList<Row>();
        for (int i = 0; i < MaidNamesPackage.MAX_NAMES + 1; i++) {
            edge.add(new Row(OPEN, OPEN, "甲" + Integer.toString(i, 36), "王五", "unloaded", 1, List.of()));
        }
        check((boolean) limited.invoke(collect.invoke(null, edge)), "count limit");
        edge.clear();
        for (int i = 0; i < 2100; i++) {
            edge.add(new Row(OPEN, OPEN, "乙".repeat(92) + i, "王五", "unloaded", 1, List.of()));
        }
        check((boolean) limited.invoke(collect.invoke(null, edge)), "character limit");
        var small = collect.invoke(null, edge.subList(0, 2));
        check(((List<?>) labels.invoke(small)).size() == 3 && ((List<?>) labels.invoke(small)).contains("王五"),
                "owner name deduplication");
        check(nameBytes < 120_000 && matchBytes < 700, "search packets too large");
        System.out.println("TLM_PROBE pinyin names=" + names.size() + " tableBytes=" + nameBytes + " queryBytes=" + matchBytes
                + " family=1 owner dedup, caps, tail and codecs OK");
    }

    private static int wire(RegistryFriendlyByteBuf buf, List<Row> rows, int offset, Optional<Detail> detail, boolean roundTrip) {
        buf.clear();
        var page = new MaidBrowserPackage(OPEN, rows.get(offset).id(), ALL, "", offset, rows.size(),
                List.copyOf(rows.subList(offset, Math.min(offset + PAGE_SIZE, rows.size()))), detail.isPresent() ? 0 : NONE,
                detail, NONE, "");
        STREAM_CODEC.encode(buf, page);
        int bytes = buf.readableBytes();
        if (roundTrip) check(page.equals(STREAM_CODEC.decode(buf)) && buf.readableBytes() == 0, "codec");
        return bytes;
    }

    // This instance is not attached to the world. Include a duplicate from an old save and an owner transfer.
    private static void legacyIndex() throws Exception {
        var byOwner = new HashMap<UUID, List<MaidInfo>>();
        var names = Component.literal("fixture");
        var records = new MaidInfo[SIZE];
        for (int i = 0; i < records.length; i++) {
            var owner = new UUID(45, i % OWNERS_COUNT);
            var maid = new MaidInfo("minecraft:overworld", BlockPos.ZERO, owner, new UUID(46, i), 0, names);
            byOwner.computeIfAbsent(owner, k -> new ArrayList<>()).add(maid);
            records[i] = maid;
        }
        byOwner.get(records[1].ownerId()).add(records[0]);
        var constructor = MaidWorldData.class.getDeclaredConstructor(Map.class, Map.class);
        constructor.setAccessible(true);
        var data = constructor.newInstance(byOwner, new HashMap<>());
        data.removeInfo(records[0].entityId());
        check(!data.containsMaid(records[0].entityId()) && data.allMaidInfos().count() == SIZE - 1, "old duplicate");
        data.addInfo(records[0]);
        measure("legacy-miss", 240, n -> data.containsMaid(new UUID(9, n)) ? 1 : 0);
        measure("legacy-replace", 240, n -> {
            var record = records[n];
            data.addInfo(record);
            return data.containsMaid(record.entityId()) ? 1 : 0;
        });
        var moved = new MaidInfo("minecraft:overworld", BlockPos.ZERO, records[1].ownerId(), records[0].entityId(), 1, names);
        data.addInfo(moved);
        check(!data.getInfos(records[0].ownerId()).contains(records[0]) && data.getInfos(moved.ownerId()).contains(moved), "owner transfer");
        check(data.allMaidInfos().count() == SIZE, "size after replace");
        data.setDirty(false);
        long stamp = data.indexVersion();
        data.removeInfo(new UUID(5, 123));
        check(!data.isDirty() && data.indexVersion() == stamp, "unknown id changed legacy index");
        System.out.println("TLM_PROBE legacy index duplicates, ownership changes and misses OK");
    }

    // Wait only inside the isolated probe. The real UI awaits the result asynchronously.
    private static List<Row> personal(MaidArchive archive, ServerLevel level, UUID owner) throws Exception {
        var request = (CompletableFuture<?>) ownerDirectory.invoke(archive, level, owner, "Local");
        var page = request.get(10, TimeUnit.SECONDS);
        // Deliberately request the complete underlying list without the normal secondary family filter.
        var all = rows(page, false, null, "");
        check(all.stream().allMatch(row -> row.owner().equals(owner) && row.ownerName().equals("Local")), "foreign row");
        return all;
    }

    @SuppressWarnings("unchecked")
    private static void test(ServerLevel level) throws Exception {
        var constructor = MaidArchive.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        var archive = constructor.newInstance();
        directory = MaidArchive.class.getDeclaredMethod("directory", ServerLevel.class);
        directory.setAccessible(true);
        ownerDirectory = MaidArchive.class.getDeclaredMethod("ownerDirectory", ServerLevel.class, UUID.class, String.class);
        ownerDirectory.setAccessible(true);
        filter = Class.forName("com.github.tartaricacid.touhoulittlemaid.admin.MaidDirectory")
                .getDeclaredMethod("filter", boolean.class, UUID.class, String.class, Set.class);
        filter.setAccessible(true);
        var field = MaidArchive.class.getDeclaredField("index");
        field.setAccessible(true);
        var index = (Map<UUID, MaidArchive.Entry>) field.get(archive);
        var random = new Random(8126);
        UUID[] owners = new UUID[OWNERS_COUNT];
        for (int i = 0; i < owners.length; i++) owners[i] = new UUID(random.nextLong(), random.nextLong());
        for (int i = 1; i < SIZE; i++) {
            var id = new UUID(random.nextLong(), random.nextLong());
            int owner = i % owners.length;
            String name = i % 2 == 0 ? "model.touhou_little_maid.hakurei_reimu.name" : "女仆 Sakura-" + i;
            index.put(id, new MaidArchive.Entry(id, owners[owner], "Owner-" + owner, name, "unloaded", 0, 0));
        }
        var maid = new EntityMaid(level);
        maid.setOwnerReference(EntityReference.of(owners[0]));
        maid.snapTo(32000.5, 80, 32000.5, 0, 0);
        maid.setCustomName(Component.literal("Anchor"));
        for (int i = 0; i < 36; i++) ItemsUtil.setStackInSlot(maid.getMaidInv(), i, new ItemStack(Items.DIAMOND, i + 1));
        for (int i = 0; i < 7; i++) ItemsUtil.setStackInSlot(maid.getMaidBauble(), i, new ItemStack(InitItems.MUTE_BAUBLE));
        archive.track(maid, false);
        var legacy = level.getDataStorage().computeIfAbsent(MaidWorldData.factory());
        check(legacy == level.getDataStorage().computeIfAbsent(MaidWorldData.factory()), "legacy lookup");
        archive.setDirty(false);
        legacy.setDirty(false);
        int chunks = level.getChunkSource().getLoadedChunksCount();
        // Sample only the submitter, keeping work on the background executor outside the CPU window.
        var beforeOwner = Submission.sample();
        long first = System.nanoTime();
        var personal = (CompletableFuture<?>) ownerDirectory.invoke(archive, level, owners[0], "Local");
        long submit = System.nanoTime() - first;
        var afterOwner = Submission.sample();
        var only = personal.get(10, TimeUnit.SECONDS);
        long ready = System.nanoTime() - first;
        beforeOwner.report("bell_cold_submit", afterOwner, submit);
        check(rows(only, false, null, "").size() == 10 && rows(only, true, null, "").size() == 1, "global catalog retained");
        check(rows(only, false, owners[1], "").isEmpty() && rows(only, false, null, "Sakura-9999").isEmpty(), "foreign rows");
        var cache = MaidArchive.class.getDeclaredField("directory");
        cache.setAccessible(true);
        check(cache.get(archive) == null, "global cache created by bell");
        System.out.printf(Locale.ROOT, "TLM_PROBE bell-only rows=10/10000 owners=1/1000 coldSubmit=%.3fms firstReady=%.3fms%n",
                submit / 1e6, ready / 1e6);
        measure("bell-ready", 240, n -> personal(archive, level, owners[n]).size());
        check(personal(archive, level, new UUID(3, 4)).isEmpty(), "unknown owner");
        check(cache.get(archive) == null, "bell built OP directory");

        var beforeAdmin = Submission.sample();
        long start = System.nanoTime();
        var build = (CompletableFuture<?>) directory.invoke(archive, level);
        long scheduled = System.nanoTime() - start;
        var afterAdmin = Submission.sample();
        check(directory.invoke(archive, level) == build, "duplicate directory job");
        // Only the measurement waits for the worker. In play the response is sent from a server callback.
        var catalog = build.get(10, TimeUnit.SECONDS);
        long cold = System.nanoTime() - start;
        beforeAdmin.report("management_cold_submit", afterAdmin, scheduled);
        var all = rows(catalog, false, null, "");
        check(all.size() == SIZE && rows(catalog, true, null, "").size() == OWNERS_COUNT, "size");
        System.out.printf(Locale.ROOT, "TLM_PROBE directory rows=%d owners=%d mainSubmit=%.3fms firstReady=%.3fms%n",
                SIZE, OWNERS_COUNT, scheduled / 1e6, cold / 1e6);
        check(rows(catalog, false, null, "sAKura-9999").size() == 1, "case insensitive search");
        check(rows(catalog, false, null, maid.getUUID().toString()).size() == 1, "UUID");
        check(rows(catalog, false, owners[0], "").size() == 10, "family");
        var households = rows(catalog, true, null, "");
        var household = households.stream().filter(row -> row.id().equals(owners[0])).findFirst().orElseThrow();
        check(household.totals().equals(List.of(1, 9, 0, 0, 0, 0, 0)), "owner summary " + household);
        check(rows(catalog, false, null, owners[0].toString()).size() == 10, "owner UUID");
        check(rows(catalog, true, null, "Owner-999").size() == 1, "owner name");
        measure("cached", 1000, n -> directory.invoke(archive, level) == build ? 1 : 0);
        measure("search", 240, n -> rows(catalog, false, null, switch (n % 4) {
            case 0 -> "sakura-" + n;
            case 1 -> "女仆";
            case 2 -> owners[n].toString();
            default -> "nobody-" + n;
        }).size());
        measure("owners", 120, n -> rows(catalog, true, null, "owner-" + n).size());
        measure("family", 120, n -> rows(catalog, false, owners[n], "Sakura").size());
        var entry = archive.find(maid.getUUID());
        var slots = archive.items(level, entry).stream().map(MaidSlots.Slot::preview).toList();
        check(slots.size() == 43, "live inventory");
        var info = Optional.of(new Detail(maid.getModelId(), maid.getTask().getUid().toString(), 72, 158, slots, Optional.empty()));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        try {
            nameIndex(catalog, buf, owners[0]);
            int ownerBytes = wire(buf, households, 0, Optional.empty(), true);
            int list = wire(buf, all, 0, Optional.empty(), true);
            int selected = wire(buf, all, 0, info, true);
            int last = wire(buf, all, (SIZE - 1) / PAGE_SIZE * PAGE_SIZE, Optional.empty(), true);
            System.out.println("TLM_PROBE packet pageRows=" + PAGE_SIZE + " ownersBytes=" + ownerBytes + " listBytes=" + list + " selected43Bytes=" + selected + " tailBytes=" + last);
            check(list < 2048 && selected < 3072, "packet too large");
            measure("page+encode", 1000, n -> wire(buf, all, n * PAGE_SIZE, Optional.empty(), false));
            measure("select+encode", 240, n -> {
                var icons = archive.items(level, entry).stream().map(MaidSlots.Slot::preview).toList();
                return wire(buf, all, n * PAGE_SIZE, Optional.of(new Detail(maid.getModelId(), maid.getTask().getUid().toString(),
                        maid.getFavorability(), maid.getExperience(), icons, Optional.empty())), false);
            });
        } finally {
            buf.release();
        }
        check(MaidWorldData.get(level) == legacy && !legacy.isDirty() && !archive.isDirty(), "read marked storage dirty");
        archive.track(maid, false);
        check(directory.invoke(archive, level) == build, "periodic snapshot flushed names");
        maid.setCustomName(Component.literal("NewAnchor"));
        archive.track(maid, false);
        var renamed = ((CompletableFuture<?>) directory.invoke(archive, level)).get(10, TimeUnit.SECONDS);
        check(renamed != catalog && rows(renamed, false, null, "NewAnchor").size() == 1, "rename missed");
        // The synthetic maid never joins the world. Give the test archive the actual, typed photo payload.
        var photo = new ItemStack(InitItems.PHOTO);
        check(MaidItemStorageHelper.trySaveMaid(photo, maid, tag -> {}), "photo conversion");
        var payload = photo.get(InitDataComponent.MAID_INFO).copyTag();
        check(MaidItemStorageHelper.isStoredMaid(payload), "missing photo identity");
        archive.stored(maid, photo, payload);
        var stored = archive.find(maid.getUUID());
        check(stored.state().equals("photo") && archive.items(level, stored).size() == 43, "stored inventory");
        measure("stored43", 60, n -> archive.items(level, stored).size());
        check(personal(archive, level, owners[0]).stream().filter(row -> row.name().equals("NewAnchor")
                && row.state().equals("photo")).count() == 1, "bell photo refresh");
        maid.setOwnerReference(EntityReference.of(owners[1]));
        archive.track(maid, false);
        archive.track(maid, false);
        check(personal(archive, level, owners[0]).size() == 9 && personal(archive, level, owners[1]).size() == 11,
                "owner reassignment");
        var key = new UUID(52, 3);
        var old = new MaidInfo("minecraft:overworld", BlockPos.ZERO, owners[0], key, 0, Component.literal("Legacy"));
        legacy.addInfo(old);
        check(personal(archive, level, owners[0]).stream().filter(row -> row.id().equals(key) && row.state().equals("legacy"))
                .count() == 1 && personal(archive, level, owners[1]).size() == 11, "owner-scoped legacy");
        legacy.removeInfo(key);
        check(personal(archive, level, owners[0]).size() == 9, "removed legacy row");
        legacy.setDirty(false);
        System.out.println("TLM_PROBE bell-only owner transfer, duplicates, state and legacy rows OK");
        check(chunks == level.getChunkSource().getLoadedChunksCount() && !level.getChunkSource().hasChunk(2000, 2000), "loaded chunks");
        System.out.println("TLM_PROBE directory no extra chunks, no dirty reads, shared index, rename invalidation OK");
        legacyIndex();
    }
}
