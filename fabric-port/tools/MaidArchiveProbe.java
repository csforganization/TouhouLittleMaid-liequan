package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.Codec;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive.Result.*;

public final class MaidArchiveProbe implements DedicatedServerModInitializer {
    private static final UUID OWNER = new UUID(0, 82123);
    private static final UUID UNLOADED = new UUID(0, 82124);

    private static final UUID PURGE = new UUID(0, 82125);
    private static final UUID GRAVE = new UUID(0, 82126);
    private static final UUID LEGACY = new UUID(0, 82127);

    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String phase : List.of("online", "offline", "verify")) {
                dispatcher.register(Commands.literal("tlm_archive_" + phase).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        var level = ctx.getSource().getLevel();
                        var op = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "AdminOne"));
                        var archive = MaidArchive.get(level);
                        level.getServer().getPlayerList().op(op.nameAndId());
                        if (phase.equals("online")) run(level, op, archive);
                        else if (phase.equals("offline")) {
                            var world = MaidWorldData.get(level);
                            for (var id : List.of(PURGE, GRAVE)) {
                                var target = archive.find(id);
                                check(target != null && level.getEntity(id) == null && !level.hasChunkAt(new BlockPos(2050, 80, 2050)),
                                        "missing or loaded target " + target);
                                check(archive.purge(op, target, archive.items(level, target)) == SUCCESS, "offline purge " + target);
                                check(archive.find(id) == null && !world.containsMaid(id)
                                        && !level.hasChunkAt(new BlockPos(2050, 80, 2050)), "purge loaded chunk or left index");
                            }
                            check(world.getTombstones(OWNER).stream().noneMatch(row -> GRAVE.equals(row.maidId().orElse(null))),
                                    "unloaded grave still in index");
                            var entry = archive.find(UNLOADED);
                            check(entry != null && archive.items(level, entry).size() == 1, "offline index " + entry);
                            check(level.getEntity(UNLOADED) == null, "chunk loaded unexpectedly");
                            check(archive.recall(op, entry) == SUCCESS, "offline recall");
                            var maid = unpack(level, op.getMainHandItem());
                            check(maid.getUUID().equals(UNLOADED) && maid.archiveGeneration == 1, "offline photo");
                            check(ItemUtil.getStack(maid.getMaidInv(), 0).getCount() == 13, "offline inventory");
                            check(MaidItemStorageHelper.tryAddRestoredMaid(level, maid), "offline release");
                        } else {
                            for (var id : List.of(PURGE, GRAVE, LEGACY)) {
                                var staleCopy = new EntityMaid(level);
                                staleCopy.setUUID(id);
                                staleCopy.setOwnerReference(EntityReference.of(OWNER));
                                check(archive.find(id) == null && level.getEntity(id) == null && !archive.prepare(staleCopy),
                                        "deleted maid returned " + id);
                                check(archive.entries(level).stream().noneMatch(row -> id.equals(row.id())), "old index repopulated");
                            }
                            for (var e : level.getAllEntities()) {
                                if (e instanceof EntityTombstone tombstone) check(!GRAVE.equals(tombstone.maidId()), "old grave returned");
                            }
                            check(archive.find(UNLOADED).generation() == 1, "lost generation");
                            var original = level.getEntity(UNLOADED);
                            check(original instanceof EntityMaid m && m.getX() < 16 && m.archiveGeneration == 1, "stale chunk");
                            var stale = new EntityMaid(level);
                            stale.setUUID(UNLOADED);
                            stale.setOwnerReference(EntityReference.of(OWNER));
                            check(!archive.prepare(stale), "stale generation after restart");
                        }
                        System.out.println("TLM_PROBE PASS " + phase);
                    } catch (Throwable err) {
                        err.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + err);
                    }
                    return 1;
                }));
            }
        });
    }

    private static void check(boolean ok, String error) {
        if (!ok) throw new IllegalStateException(error);
    }

    private static EntityMaid unpack(ServerLevel level, ItemStack photo) {
        var maid = new EntityMaid(level);
        MaidItemStorageHelper.loadMaid(photo, maid, photo.get(InitDataComponent.MAID_INFO).copyTag());
        maid.snapTo(5.5, 80, 5.5, 0, 0);
        check(maid.getOwnerReference().getUUID().equals(OWNER), "changed owner");
        return maid;
    }

    private static EntityMaid spawn(ServerLevel level) {
        var maid = new EntityMaid(level);
        maid.setOwnerReference(EntityReference.of(OWNER));
        maid.snapTo(5.5, 80, 5.5, 0, 0);
        maid.setNoAi(true);
        maid.setNoGravity(true);
        maid.setPersistenceRequired();
        maid.setExperience(17);
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 2, new ItemStack(Items.DIAMOND, 6));
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 2, new ItemStack(InitItems.MUTE_BAUBLE));
        check(level.addFreshEntity(maid), "spawn");
        return maid;
    }

    private static void purge(ServerLevel level, ServerPlayer op, ServerPlayer denied, MaidArchive archive)
            throws ReflectiveOperationException {
        var world = MaidWorldData.get(level);
        var build = MaidArchive.class.getDeclaredMethod("ownerDirectory", ServerLevel.class, UUID.class, String.class);
        var ids = MaidArchive.class.getDeclaredField("ownedIds");
        build.setAccessible(true);
        ids.setAccessible(true);
        ((java.util.concurrent.CompletableFuture<?>) build.invoke(archive, level, OWNER, "TestOwner")).join();
        @SuppressWarnings("unchecked")
        var households = (Map<UUID, List<UUID>>) ids.get(archive);
        var maid = spawn(level);
        var entry = archive.find(maid.getUUID());
        var slots = archive.items(level, entry);
        check(households.get(OWNER).contains(entry.id()), "new spawn missing from bell");
        check(archive.purge(denied, entry, slots) == CHANGED && maid.isAlive(), "non-OP purge");
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 20, new ItemStack(Items.APPLE, 2));
        check(archive.purge(op, entry, slots) == CHANGED && maid.isAlive(), "new slot ignored");
        slots = archive.items(level, entry);
        check(archive.purge(op, entry, slots) == SUCCESS && maid.isRemoved(), "live purge");
        check(archive.purge(op, entry, slots) == CHANGED && archive.find(entry.id()) == null, "repeated purge");
        check(!world.containsMaid(entry.id()) && !archive.prepare(maid), "stale live copy");
        check(!households.getOrDefault(OWNER, List.of()).contains(entry.id()), "purged maid in bell");
        for (var carrier : List.of(InitItems.PHOTO, InitItems.SMART_SLAB_HAS_MAID)) {
            var stored = spawn(level);
            var old = new ItemStack(carrier);
            MaidItemStorageHelper.saveMaid(old, stored, tag -> {});
            stored.discard();
            var record = archive.find(stored.getUUID());
            check(archive.purge(op, record, archive.items(level, record)) == SUCCESS, "stored purge " + record);
            check(!households.getOrDefault(OWNER, List.of()).contains(record.id()), "purged item in bell");
            check(!MaidItemStorageHelper.tryAddRestoredMaid(level, unpack(level, old)), "stored copy returned");
            op.getInventory().setSelectedItem(old);
            check(archive.register(op) == CHANGED, "registration restored stale carrier");
        }
        op.getInventory().clearContent();
        var first = spawn(level);
        var second = spawn(level);
        for (var target : List.of(first, second)) {
            target.setCustomName(Component.literal("Same"));
            target.remove(Entity.RemovalReason.KILLED);
        }
        var grave = archive.find(first.getUUID());
        var graveList = world.getTombstones(OWNER);
        var a = graveList.stream().filter(r -> first.getUUID().equals(r.maidId().orElse(null))).findFirst().orElseThrow();
        var b = graveList.stream().filter(r -> second.getUUID().equals(r.maidId().orElse(null))).findFirst().orElseThrow();
        check(archive.purge(op, grave, archive.items(level, grave)) == SUCCESS, "tomb purge");
        check(!graveList.contains(a) && level.getEntity(a.entityId()) == null && graveList.contains(b)
                && level.getEntity(b.entityId()) instanceof EntityTombstone, "wrong same-name grave");
        world.addInfo(new MaidInfo("minecraft:overworld", new BlockPos(3000, 80, 3000), OWNER, LEGACY, 1, Component.literal("Legacy")));
        var old = archive.entries(level).stream().filter(row -> row.id().equals(LEGACY)).findFirst().orElseThrow();
        check(archive.purge(op, old, List.of()) == SUCCESS && !world.containsMaid(LEGACY), "legacy purge");
        System.out.println("TLM_PROBE purge OP, slots, double submit, photo, slab, same-name graves and legacy OK");
    }

    // Exercise the actual SavedData codec on private records, without adding these maids to the world.
    @SuppressWarnings("unchecked")
    private static void snapshots(ServerLevel level) throws ReflectiveOperationException {
        var field = MaidArchive.class.getDeclaredField("CODEC");
        field.setAccessible(true);
        var codec = (Codec<MaidArchive>) field.get(null);
        var records = MaidArchive.class.getDeclaredField("records");
        records.setAccessible(true);
        var sample = codec.parse(NbtOps.INSTANCE, new ListTag()).getOrThrow();
        var pack = new ItemStack(Items.SHULKER_BOX);
        var food = new ItemStack(Items.BREAD, 17);
        food.set(DataComponents.CUSTOM_NAME, Component.literal("inside"));
        pack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(ItemStack.EMPTY, food)));
        for (int n = 0; n < 2; n++) {
            var maid = new EntityMaid(level);
            maid.setOwnerReference(EntityReference.of(OWNER));
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 35, pack.copy());
            sample.track(maid, true);
        }
        var rows = (Map<UUID, CompoundTag>) records.get(sample);
        check(rows.size() == 2, "private snapshot count");
        var encoded = (ListTag) codec.encodeStart(NbtOps.INSTANCE, sample).getOrThrow();
        for (int i = 0; i < encoded.size(); i++) {
            var tag = encoded.getCompoundOrEmpty(i).getCompoundOrEmpty("Maid");
            var slots = tag.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks");
            var broken = new CompoundTag();
            broken.putString("id", "missing:kept_for_later");
            broken.putInt("count", 3);
            slots.set(4, broken);
            tag.putString("addon_unknown", "keep " + i);
        }
        var expected = encoded.copy();
        var restored = codec.parse(NbtOps.INSTANCE, encoded).getOrThrow();
        var reloaded = (Map<UUID, CompoundTag>) records.get(restored);
        for (var data : List.of(rows, reloaded)) {
            var owners = new IdentityHashMap<CompoundTag, UUID>();
            for (var e : data.entrySet()) {
                var tag = e.getValue().getCompoundOrEmpty("Maid");
                var blanks = Collections.newSetFromMap(new IdentityHashMap<CompoundTag, Boolean>());
                for (String key : List.of("MaidInventory", "MaidBaubleInventory", "MaidHideInventory", "MaidTaskInventory")) {
                    for (var slot : tag.getCompoundOrEmpty(key).getListOrEmpty("stacks")) {
                        if (slot instanceof CompoundTag empty && empty.isEmpty()) blanks.add(empty);
                    }
                }
                check(blanks.size() == 1 && owners.put(blanks.iterator().next(), e.getKey()) == null,
                        "expected one private empty placeholder per archive record");
            }
        }
        for (var list : List.of(encoded, (ListTag) codec.encodeStart(NbtOps.INSTANCE, restored).getOrThrow())) {
            for (int i = 0; i < list.size(); ++i) {
                var record = list.getCompoundOrEmpty(i);
                var tag = record.getCompoundOrEmpty("Maid");
                var id = tag.read(Entity.TAG_UUID, UUIDUtil.CODEC).orElseThrow();
                check(expected.contains(record) && record.equals(reloaded.get(id)), "changed slot, nested or unknown tag");
                var slots = tag.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks");
                check(slots.size() == 36 && slots.getCompoundOrEmpty(35).contains("components"), "missing nested box");
                slots.getCompoundOrEmpty(0).putInt("test", i);
                check(slots.getCompoundOrEmpty(1).isEmpty() && !record.equals(reloaded.get(id)), "shared mutable slot");
            }
        }
        check(reloaded.size() == 2 && reloaded.values().stream().allMatch(expected::contains), "archive mutated by codec user");
        for (var id : rows.keySet()) {
            check(sample.items(level, sample.find(id)).size() == 1, "unexpected live inventory");
            check(restored.items(level, restored.find(id)).size() == 1, "missing component affected second item");
        }
        System.out.println("TLM_PROBE archive private blanks, input/output isolation, unknown tags and nested last slot OK");
    }

    private static void run(ServerLevel level, ServerPlayer op, MaidArchive archive) throws ReflectiveOperationException {
        snapshots(level);
        var other = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "AdminTwo"));
        purge(level, op, other, archive);
        var maid = spawn(level);
        var entry = archive.find(maid.getUUID());
        check(entry != null && archive.items(level, entry).size() == 2, "live maid " + entry);
        var expected = archive.items(level, entry).getFirst();
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 2, new ItemStack(Items.EMERALD, 2));
        check(archive.delete(level, entry, expected) == CHANGED, "stale item replaced");
        var stack = archive.items(level, entry).getFirst();
        check(archive.delete(level, entry, stack) == SUCCESS && archive.delete(level, entry, stack) == CHANGED, "double delete");
        entry = archive.find(maid.getUUID());
        for (int slot = 0; slot < 36; slot++) op.getInventory().setItem(slot, new ItemStack(Items.STONE, 64));
        check(archive.recall(op, entry) == FULL && maid.isAlive(), "full inventory");
        op.getInventory().setItem(20, ItemStack.EMPTY);
        check(archive.recall(op, entry) == SUCCESS && maid.isRemoved(), "active recall");
        check(op.getInventory().getItem(20).getCount() == 64 && op.getMainHandItem().is(InitItems.PHOTO), "hand transfer");
        check(archive.recall(other, entry) == CHANGED && other.getMainHandItem().isEmpty(), "concurrent recall");
        var restored = unpack(level, op.getMainHandItem());
        check(MaidItemStorageHelper.tryAddRestoredMaid(level, restored), "release");
        check(archive.items(level, archive.find(entry.id())).size() == 1, "deletion lost");
        restored.discard();

        op.getInventory().clearContent();
        for (var carrier : List.of(InitItems.PHOTO, InitItems.SMART_SLAB_HAS_MAID)) {
            var original = spawn(level);
            var old = new ItemStack(carrier);
            MaidItemStorageHelper.saveMaid(old, original, tag -> {});
            original.discard();
            var before = archive.find(original.getUUID());
            check(archive.delete(level, before, archive.items(level, before).getLast()) == SUCCESS, "delete bauble");
            var edited = unpack(level, old);
            check(MaidItemStorageHelper.tryAddRestoredMaid(level, edited), "edited carrier");
            check(ItemUtil.getStack(edited.getMaidBauble(), 2).isEmpty(), "bauble resurrected");
            var newer = new ItemStack(carrier);
            MaidItemStorageHelper.saveMaid(newer, edited, tag -> {});
            edited.discard();
            var now = archive.find(original.getUUID());
            check(archive.recall(op, now) == SUCCESS, "carrier recall " + now);
            check(!MaidItemStorageHelper.tryAddRestoredMaid(level, unpack(level, old)), "old carrier succeeded");
            check(!MaidItemStorageHelper.tryAddRestoredMaid(level, unpack(level, newer)), "superseded carrier succeeded");
        }

        var dead = spawn(level);
        dead.remove(Entity.RemovalReason.KILLED);
        var film = archive.find(dead.getUUID());
        check(film.state().equals("film") && archive.items(level, film).isEmpty(), "tomb assets " + film);
        check(archive.recall(op, film) == SUCCESS, "film recall");
        var revived = unpack(level, op.getMainHandItem());
        check(revived.isAlive() && revived.getExperience() == 0, "duplicated XP");
        var stored = spawn(level);
        ItemsUtil.setStackInSlot(stored.getMaidInv(), 3, new ItemStack(Items.APPLE));
        stored.discard();
        var record = archive.find(stored.getUUID());
        check(archive.items(level, record).size() == 3 && archive.recall(op, record) == SUCCESS, "external storage");

        var restricted = spawn(level);
        var work = TaskManager.getTaskIndex().get(1);
        restricted.setTask(work);
        ServerConfig.DISABLED_TASKS.set(List.of(work.getUid().toString()));
        restricted.getTaskManager().enforceDisabledTask();
        restricted.setTask(work);
        ServerConfig.DISABLED_TASKS.set(List.of());
        check(restricted.getTask() == TaskManager.getIdleTask(), "task not reset");
        ServerConfig.DISABLED_BAUBLES.set(List.of("touhou_little_maid:mute_bauble"));
        var baubles = restricted.getMaidBauble();
        check(!baubles.containsItem(InitItems.MUTE_BAUBLE) && !baubles.fireEvent((b, s) -> true)
                && baubles.getBaubleInSlot(2) == null, "disabled bauble active");
        check(ItemsUtil.extractItem(baubles, 2, 1, false, null).is(InitItems.MUTE_BAUBLE), "cannot unequip");
        ServerConfig.DISABLED_BAUBLES.set(List.of());
        restricted.discard();
    }
}
