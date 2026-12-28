package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.mojang.serialization.Codec;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Never access the world's archive or spawn the sample entities. Constructor + data are test-only. */
public final class ArchiveFootprint implements DedicatedServerModInitializer {
    private static final int COUNT = 512;
    private static final List<String> KEYS = List.of("MaidInventory", "MaidBaubleInventory", "MaidHideInventory", "MaidTaskInventory");

    private MaidArchive temporary;
    private final ServerMetrics metrics = new ServerMetrics();

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, reg, selection) -> {
            for (String phase : List.of("warm", "drop", "light", "heavy", "legacy", "current", "reload", "export", "cadence")) {
                dispatcher.register(Commands.literal("tlm_sample_" + phase).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        ServerLevel level = ctx.getSource().getLevel();
                        int chunks = level.getChunkSource().getLoadedChunksCount();
                        execute(level, phase);
                        if (level.getChunkSource().getLoadedChunksCount() != chunks) throw new AssertionError("loaded extra chunks");
                        System.out.println("COST PASS " + phase);
                    } catch (Exception | AssertionError e) {
                        e.printStackTrace();
                        System.out.println("COST FAIL " + e);
                    }
                    return 1;
                }));
            }
        });
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, CompoundTag> records() throws Exception {
        var f = MaidArchive.class.getDeclaredField("records");
        f.setAccessible(true);
        return (Map<UUID, CompoundTag>) f.get(temporary);
    }

    private void execute(ServerLevel level, String phase) throws Exception {
        if (phase.equals("drop")) {
            temporary = null;
            return;
        }
        if (phase.equals("current") || phase.equals("legacy")) {
            verifySlots(phase);
        } else if (phase.equals("export")) {
            var root = new CompoundTag();
            var list = new ListTag();
            for (var row : records().values()) list.add(row.copy());
            if (list.size() != COUNT) throw new AssertionError("record count");
            root.put("data", list);
            NbtUtils.addCurrentDataVersion(root);
            try (var out = Files.newOutputStream(Path.of("sample-archive.dat"), StandardOpenOption.CREATE_NEW)) {
                NbtIo.writeCompressed(root, out);
            }
        } else if (phase.equals("reload")) {
            reload();
        } else {
            capture(level, phase);
        }
    }

    private void verifySlots(String phase) throws Exception {
        int n = 0;
        var values = records().values();
        var objects = new IdentityHashMap<CompoundTag, Boolean>();
        // Count only the actual tag and its backing object. The heap histogram
        // also includes unrelated game allocations and cannot isolate this change.
        var field = CompoundTag.class.getDeclaredField("tags");
        field.setAccessible(true);
        var maps = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        Class<?> mapClass = null;
        for (var record : values) {
            var a = record.getCompoundOrEmpty("Maid");
            var seen = blanks(a);
            int expected = isLight(a) ? 76 : 73;
            if (seen.size() != (phase.equals("current") ? 1 : expected)) {
                throw new AssertionError("private placeholders " + seen.size());
            }
            for (var slot : seen) {
                if (objects.put(slot, Boolean.TRUE) != null) throw new AssertionError("shared across records");
                var tags = field.get(slot);
                if (!(tags instanceof Map<?, ?> m) || !m.isEmpty() || !maps.add(tags)) {
                    throw new AssertionError("shared or nonempty backing map");
                }
                // Lithium can replace the vanilla HashMap. The actual class is used to look up
                // the size measured in this JVM rather than assuming any particular layout.
                if (mapClass == null) mapClass = tags.getClass();
                if (mapClass != tags.getClass()) throw new AssertionError("mixed map classes");
            }
            var src = record.copy();
            var view = a.copy();
            var all = blanks(view);
            if (all.size() != expected) throw new AssertionError("copy " + all.size());
            for (var blank : all) blank.putInt("test", ++n);
            if (!src.equals(record)) throw new AssertionError("view changed source");
        }
        if (mapClass == null) throw new AssertionError("no empty slots");
        System.out.println("COST checked blanks=" + n + " private=" + objects.size() + " maps=" + maps.size()
                + " type=" + mapClass.getName());
    }

    private void reload() throws Exception {
        var field = MaidArchive.class.getDeclaredField("CODEC");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var codec = (Codec<MaidArchive>) field.get(null);
        var before = records();
        metrics.start();
        var list = (ListTag) codec.encodeStart(NbtOps.INSTANCE, temporary).getOrThrow();
        metrics.finish("encode", before.size());
        if (!new ArrayList<>(before.values()).equals(list)) throw new AssertionError("codec changed contents");
        metrics.start();
        temporary = codec.parse(NbtOps.INSTANCE, list).getOrThrow();
        metrics.finish("decode", before.size());
        for (var entry : list) {
            var data = ((CompoundTag) entry).getCompoundOrEmpty("Maid");
            var all = blanks(data);
            if (all.size() != (isLight(data) ? 76 : 73)) throw new AssertionError("encoded " + all.size());
            for (var empty : all) empty.putBoolean("simulated edit", true);
        }
        if (!records().equals(before)) throw new AssertionError("interference");
        System.out.println("COST independent encoded records " + list.size());
    }

    private void capture(ServerLevel level, String phase) throws Exception {
        if (temporary != null) throw new AssertionError("previous archive still held");
        var constructor = MaidArchive.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        temporary = constructor.newInstance();
        var maids = new ArrayList<EntityMaid>(COUNT);
        for (int i = 0; i < COUNT; i++) {
            var maid = new EntityMaid(level);
            maid.setUUID(new UUID(175, 10000 + i));
            maid.snapTo(4.5 + i % 24, 80, 5.5 + i / 24, 0, 0);
            maid.setOwnerReference(EntityReference.of(new UUID(174, 1 + i % 16)));
            maid.setTame(true, false);
            maid.setSchedule(MaidSchedule.ALL);
            maid.getSchedulePos().changeHomeMode(maid, true);
            maid.setCustomName(Component.literal("Test maid " + i));
            if (!phase.equals("light")) {
                maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.MAID_BACKPACK_BIG)).orElseThrow());
                ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                for (int slot = 1; slot <= 2; slot++) {
                    var box = new ItemStack(Items.SHULKER_BOX);
                    var items = new ArrayList<ItemStack>();
                    for (int k = 1; k <= 27; k++) {
                        var item = new ItemStack(k % 2 == 0 ? Items.DIAMOND : Items.COBBLESTONE, (k + i) % 64 + 1);
                        if (k == 5) item.set(DataComponents.CUSTOM_NAME, Component.literal("sample#" + i + " " + slot));
                        items.add(item);
                    }
                    box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
                    ItemsUtil.setStackInSlot(maid.getMaidInv(), slot, box);
                }
            }
            maids.add(maid);
        }
        boolean cadence = phase.equals("cadence");
        metrics.start();
        for (var maid : maids) temporary.track(maid, !cadence);
        metrics.finish("archive_" + phase, COUNT);
        var values = records().values();
        if (values.size() != COUNT) throw new AssertionError(values.size());
        if (cadence) cadence(maids);
    }

    // Only time the real archive tick. Compare record identities outside that interval.
    private void cadence(List<EntityMaid> maids) throws Exception {
        var table = records();
        var previous = new CompoundTag[COUNT];
        int[] writes = new int[COUNT];
        long[] nanos = new long[1200];
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!cpu.isCurrentThreadCpuTimeSupported()) throw new AssertionError("CPU times unavailable");
        for (int i = 0; i < COUNT; i++) previous[i] = table.get(maids.get(i).getUUID());
        int peak = 0;
        int total = 0;
        int idle = 0;
        for (int step = 1; step <= nanos.length; step++) {
            for (var maid : maids) maid.tickCount = step;
            long start = cpu.getCurrentThreadCpuTime();
            for (var maid : maids) temporary.tick(maid);
            nanos[step - 1] = cpu.getCurrentThreadCpuTime() - start;
            int refreshed = 0;
            for (int i = 0; i < COUNT; i++) {
                var maid = maids.get(i);
                var row = table.get(maid.getUUID());
                if (row == null || previous[i] == null) throw new AssertionError("missing row " + i);
                boolean changed = row != previous[i];
                if (changed != (Math.floorMod(step + maid.getId(), 600) == 0)) {
                    throw new AssertionError("unexpected refresh " + i + " at " + step);
                }
                if (changed) {
                    previous[i] = row;
                    writes[i]++;
                    refreshed++;
                }
            }
            if (refreshed == 0) idle++;
            total += refreshed;
            peak = Math.max(peak, refreshed);
        }
        for (int n : writes) if (n != 2) throw new AssertionError("periodic updates " + n);
        if (table.size() != COUNT || peak >= COUNT) throw new AssertionError("lost stagger");
        java.util.Arrays.sort(nanos);
        System.out.println("COST cadence n=" + COUNT + " ticks=" + nanos.length + " writes=" + total
                + " peak=" + peak + " idle=" + idle + " medianNs=" + nanos[599] + " p95Ns=" + nanos[1139]
                + " maxNs=" + nanos[1199]);
    }

    private static boolean isLight(CompoundTag tag) {
        return tag.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks").getCompoundOrEmpty(1).isEmpty();
    }

    private static Set<CompoundTag> blanks(CompoundTag tag) {
        var result = Collections.newSetFromMap(new IdentityHashMap<CompoundTag, Boolean>());
        for (String key : KEYS) {
            if (!(tag.get(key) instanceof CompoundTag bag) || !(bag.get("stacks") instanceof ListTag list)) throw new AssertionError(key);
            for (var slot : list) if (slot instanceof CompoundTag entry && entry.isEmpty()) result.add(entry);
        }
        return result;
    }
}
