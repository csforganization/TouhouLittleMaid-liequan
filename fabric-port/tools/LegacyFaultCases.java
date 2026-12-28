package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.api.event.InteractMaidEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTickEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTombstoneEvent;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityShrine;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBox;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.event.maid.SlabClickEvent;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemFilm;
import com.github.tartaricacid.touhoulittlemaid.item.ItemKappaCompass;
import com.github.tartaricacid.touhoulittlemaid.migration.HeldFields;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyStack;
import com.github.tartaricacid.touhoulittlemaid.migration.MaidSavedData;
import com.github.tartaricacid.touhoulittlemaid.migration.MaidSnapshot;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.github.tartaricacid.touhoulittlemaid.world.backups.MaidBackupsManager;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityProcessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static dev.liequan.smoke.LegacyWorldProbe.*;

/** Damage only an isolated copy of the actual 1.0.24 records. Check both the objects and what the game saves. */
final class LegacyFaultCases {
    private static final BlockPos TEST_BARREL = new BlockPos(13, 81, 10);
    private static final BlockPos REMOTE = new BlockPos(2051, 80, -2045);
    private static final String PRIVATE = "fixture-private-marker";
    private static final String LONG_TEXT = "铃".repeat(21846);
    private static final String BAD_DIM = PRIVATE + " bad:dimension";
    private static final String ATTACHMENTS = "fabric:attachments";
    private static final String NS = "touhou_little_maid:";

    private static int blockedTicks;
    private static int ordinaryTicks;

    static void observe() {
        MaidTickEvent.CALLBACK.register(event -> {
            if (event.getMaid().legacyBlocked()) blockedTicks++;
            else ordinaryTicks++;
        });
    }

    static void run(ServerLevel level, String stage) throws Exception {
        if (stage.equals("faults")) interruptedWrite();
        var photo = ((Container) level.getBlockEntity(new BlockPos(6, 80, 6))).getItem(19);
        var film = ((BlockEntityShrine) level.getBlockEntity(new BlockPos(12, 80, 14))).getStorageItem();
        var box = (Container) level.getBlockEntity(TEST_BARREL);
        var player = owner(level);
        var archive = MaidArchive.get(level);
        check(photo.is(InitItems.PHOTO) && film.is(InitItems.FILM), "original inputs missing");
        LegacyAttachmentCases.run(level, photo, stage);
        LegacyBlockCases.run(level, stage);
        check(level.getEntity(id(1)) instanceof EntityMaid healthy && healthy.getHealth() == 20
                        && healthy.isPushable() && healthy.isAttackable(), "healthy maid affected by held neighbors");
        duplicates(level, player, photo, stage);
        passengers(level, photo, stage);
        snapshots(level, player, photo, stage);
        if (stage.equals("faults_retry")) {
            for (int n : List.of(100, 130, 140)) {
                check(archive.find(id(n)) != null, "missing after repair " + n);
            }
            var maid = (EntityMaid) level.getEntity(id(100));
            check(maid != null && !maid.legacyBlocked() && ItemUtil.getStack(maid.getMaidInv(), 2).getCount() == 7,
                    "repaired inventory");
            check(box.getItem(11).isEmpty() && converted(box.getItem(13)) && box.getItem(14).getCount() == 5,
                    "duplicate or missing item");
            System.out.println("TLM_PROBE CHECK repair persisted once, diamond=7, physical slot consumed once, neighbor=5");
        }
        if (stage.equals("faults")) {
            budgets(photo);
            syncFields(level, photo);
            LegacyDecorationCases.run(level);
            LegacyStructureCases.run(level);
            LegacyFurnitureCases.run(level);
            LegacyCarrierCases.structures(level, photo);
            LegacyCarrierCases.outerSlots(level, photo);
            otherFields(level, photo);
            var depth = depthBoundary(level, photo);
            heldRiders(level, photo);
            check(depth.isEmpty(), "deep recovery " + depth);
            invalidUses(level, player, photo, film);
            callbacks(level, player, photo, film);
            var safe = alternate(photo, 131);
            var broken = carrier(photo, 132, "schedule");
            var outer = new ItemStack(Items.SHULKER_BOX);
            outer.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(safe, ItemStack.EMPTY, broken)));
            box.setItem(9, outer);
            box.setItem(11, carrier(photo, 130, "schedule"));
            box.setItem(13, alternate(photo, 140));
            box.setItem(14, new ItemStack(Items.EMERALD, 5));
            open(player, box);
            check(archive.find(id(140)) != null && converted(box.getItem(13)), "healthy neighbor blocked");
        }
        var before = box.getItem(9).copy();
        open(player, box);
        check(ItemStack.matches(box.getItem(9), before) && !converted(box.getItem(9).get(DataComponents.CONTAINER).copyOne())
                && archive.find(id(131)) == null && archive.find(id(132)) == null, "partial box conversion");
        check(box.getItem(14).getCount() == 5, "neighbor quantity");
        if (!stage.equals("faults_retry")) {
            check(!converted(box.getItem(11)) && archive.find(id(130)) == null, "bad slot converted");
            var item = box.getItem(11);
            var copy = item.copy();
            check(!use(player, item, 7) && ItemStack.matches(item, copy) && archive.find(id(130)) == null,
                    "bad slot consumed");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        int n = 100;
        for (String fault : List.of("schedule", "point", "motion", "rotation", "health", "radius", "attribute",
                "name", "sound", "attachment", "deep", "grave", "grave_name", "far", "far_grave", "current",
                "radius_long", "negative_xp", "missing_bag", "wrong_counter", "bad_revision", "decimal_counter",
                "broken_marker", "broken_auto", "big_count", "attributes_type", "grave_counter")) {
            int number = n++;
            if (number == 100 && stage.equals("faults_retry")) continue;
            var tag = fault.contains("grave") ? grave(number) : data(photo, number, fault);
            if (fault.equals("grave_name")) tag.putInt("MaidName", 7);
            if (fault.equals("grave")) tag.putString("OwnerId", PRIVATE);
            if (fault.equals("grave_counter")) tag.putLong(MaidArchive.GENERATION, -3);
            if (fault.startsWith("far")) {
                tag.store("Pos", Vec3.CODEC, Vec3.atCenterOf(REMOTE));
                tag.getListOrEmpty("Pos").set(0, DoubleTag.valueOf(Double.NaN));
            }
            if (stage.equals("faults")) {
                var entity = create(level, tag.copy());
                if (fault.startsWith("far")) entity.setPos(Vec3.atCenterOf(REMOTE));
                check(level.addFreshEntity(entity), "rejected world placeholder " + fault);
            }
            Entity entity = level.getEntity(id(number));
            check(entity != null && entity.position().isFinite() && entity.getDeltaMovement().isFinite(),
                    "missing or unsafe location " + fault);
            check(archive.find(id(number)) == null, "bad record archived " + fault);
            if (entity instanceof EntityMaid maid) {
                check(!maid.isPushable() && !maid.isAttackable() && !maid.canBeSeenAsEnemy()
                        && !maid.canBeHitByProjectile(), "held maid affected neighbors " + fault);
                check(maid.legacyBlocked() && blockedTicks == 0 && ordinaryTicks > 0,
                        "bad maid resumed " + fault + " blocked ticks=" + blockedTicks + " ordinary=" + ordinaryTicks);
            } else {
                var tomb = (EntityTombstone) entity;
                check(tomb.legacyBlocked() && !tomb.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO).consumesAction()
                        && !tomb.isRemoved(), "grave claim " + fault);
            }
            if (fault.startsWith("far")) {
                check(entity.chunkPosition().equals(new net.minecraft.world.level.ChunkPos(128, -128)), "migrated chunk " + fault);
            }
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            check(entity.saveAsPassenger(output), "not saved " + fault);
            var saved = output.buildResult();
            check(tag.equals(saved) || tag.toString().equals(saved.toString()), "changed raw data " + fault + " "
                    + tag.keySet().stream().filter(k -> !java.util.Objects.equals(tag.get(k), saved.get(k))).toList());
        }
        System.out.println("TLM_PROBE CHECK " + stage + " original NBT, no AI, no partial archive or grave claim, far=[128,-128], nearby healthy maid HP=20");
        if (stage.equals("faults_saved")) {
            // Restore copies of only the affected input records. A real server gets these from a matching backup.
            var damaged = level.getEntity(id(100));
            damaged.discard();
            var fixed = alternate(photo, 100).get(InitDataComponent.MAID_INFO).copyTag();
            check(level.addFreshEntity(create(level, fixed)) && archive.find(id(100)) != null, "world retry");
            box.setItem(11, alternate(photo, 130));
            open(player, box);
            check(converted(box.getItem(11)) && archive.find(id(130)) != null, "carrier retry");
            var retry = box.removeItemNoUpdate(11);
            var duplicate = retry.copy();
            check(use(player, retry, 9) && retry.isEmpty() && !use(player, duplicate, 11)
                    && !duplicate.isEmpty(), "repair not exactly once");
            box.setChanged();
        }
    }

    private static void interruptedWrite() throws Exception {
        var folder = Files.createTempDirectory(Path.of("."), "probe-maid-data-");
        var file = folder.resolve("world_data.dat");
        var tag = new CompoundTag();
        tag.putLong("original", 999L);
        NbtIo.writeCompressed(tag, file);
        var bytes = Files.readAllBytes(file);
        try {
            MaidSavedData.replace(file, staging -> {
                check(!staging.equals(file) && staging.getParent().equals(folder), "unsafe staging path");
                Files.write(staging, new byte[]{31, -117});
                throw new IOException("simulated interruption");
            });
            throw new AssertionError("accepted interrupted write");
        } catch (IOException expected) {
            check("simulated interruption".equals(expected.getMessage()), "wrong writer failure");
        }
        check(java.util.Arrays.equals(bytes, Files.readAllBytes(file)), "overwrote old table");
        tag.putLong("updated", 123L);
        MaidSavedData.replace(file, staging -> NbtIo.writeCompressed(tag, staging));
        check(tag.equals(NbtIo.readCompressed(file, NbtAccounter.defaultQuota())), "table retry");
        Files.delete(file);
        Files.delete(folder);
        System.out.println("TLM_PROBE CHECK interrupted table write kept original bytes, retry committed, no temporary files");
    }

    /** Simulate installed add-ons which can read a saved maid but fail to re-encode their data. */
    private static final class Unwritable extends EntityMaid {
        private int mode;

        Unwritable(ServerLevel level, CompoundTag tag, int mode) {
            super(level);
            expectWorldData();
            load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
            this.mode = mode;
        }

        void reward(ServerLevel level) {
            super.dropExperience(level, null);
        }

        @Override
        public void addAdditionalSaveData(ValueOutput output) {
            if (mode == 3) throw new IllegalArgumentException(PRIVATE);
            super.addAdditionalSaveData(output);
            if (mode == 1) {
                output.putString("Partial", PRIVATE);
                throw new IllegalArgumentException(PRIVATE);
            }
            if (mode == 2) output.store("InvalidCodec", com.mojang.serialization.Codec.intRange(0, 2), 3);
            if (mode == 4) output.discard("MaidInventory");
            if (mode == 5) output.store("Owner", UUIDUtil.CODEC, id(54321));
            if (mode == 6) {
                output.putString("Overlong", LONG_TEXT);
                output.putInt(LONG_TEXT, 712);
            }
            if (mode == 7) output.putLong(MaidArchive.REVISION, 12345L);
            if (mode == 8) output.discard("Pos");
            if (mode >= 9 && mode <= 11) {
                var rows = ((TagValueOutput) output).buildResult().getCompoundOrEmpty("MaidInventory")
                        .getListOrEmpty("stacks");
                if (mode == 9) rows.set(2, new CompoundTag());
                if (mode == 10) rows.getCompoundOrEmpty(2).putString("id", "minecraft:emerald");
                if (mode == 11) rows.getCompoundOrEmpty(2).putLong("count", 4294967303L);
            }
            if (mode == 12) output.discard("equipment");
            if (mode == 13) output.store("Pos", Vec3.CODEC, new Vec3(300, 90, 300));
        }
    }

    private static final class UnwritableGrave extends EntityTombstone {
        private final boolean before;

        UnwritableGrave(ServerLevel level, int number) {
            super(EntityTombstone.TYPE, level);
            before = number == 747;
            expectWorldData();
            load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), grave(number)));
        }

        @Override
        protected void addAdditionalSaveData(ValueOutput output) {
            if (before) throw new IllegalArgumentException(PRIVATE);
            super.addAdditionalSaveData(output);
            output.store("InvalidCodec", com.mojang.serialization.Codec.intRange(0, 2), 3);
        }
    }

    static void writing(ServerLevel level, String stage) {
        var archive = MaidArchive.get(level);
        var player = owner(level);
        writingRiders(level, stage);
        if (stage.startsWith("writing_") && !stage.equals("writing_again")) {
            var photo = ((Container) level.getBlockEntity(new BlockPos(6, 80, 6))).getItem(19);
            check(!stalePhoto(level, player, photo, false), "stale picture worked after restart");
        }
        if (stage.equals("writing")) {
            var photo = ((Container) level.getBlockEntity(new BlockPos(6, 80, 6))).getItem(19);
            silentWrites(level, photo);
            largeReward(level, photo);
            for (int n : List.of(741, 742, 743, 744, 745, 749, 750, 751, 752, 753)) {
                var source = alternate(photo, n).get(InitDataComponent.MAID_INFO).copyTag();
                source.store("Pos", Vec3.CODEC, new Vec3(n - 738.5, 80, 10.5));
                var live = new Unwritable(level, source, 0);
                live.setNoAi(true);
                check(level.addFreshEntity(live) && !live.legacyBlocked() && archive.find(id(n)) != null,
                        "initial write " + n);
                ItemsUtil.setStackInSlot(live.getMaidInv(), 2, new ItemStack(Items.EMERALD, n - 700));
                live.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_AXE));
                if (n == 741) {
                    var boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
                    boat.setUUID(id(754));
                    boat.setPos(live.position());
                    check(level.addFreshEntity(boat) && live.startRiding(boat, true, false), "maid passenger");
                }
                if (n == 743) {
                    var stand = EntityTypes.ARMOR_STAND.create(level, EntitySpawnReason.COMMAND);
                    stand.setUUID(id(755));
                    stand.setPos(live.position());
                    check(level.addFreshEntity(stand) && stand.startRiding(live, true, false), "stand passenger");
                }
                live.mode = n > 745 ? n - 745 : n == 745 ? 0 : n == 744 ? 1 : n - 740;
            }
            for (int n : List.of(746, 747)) {
                var grave = new UnwritableGrave(level, n);
                check(level.addFreshEntity(grave) && !grave.legacyBlocked(), "no grave " + n);
            }
            System.out.println("TLM_PROBE CHECK active write faults prepared after valid initial snapshot");
            return;
        }
        if (stage.equals("writing_again")) {
            for (int n : List.of(741, 742, 743, 744, 745, 749, 750, 751, 752, 753)) {
                var live = (Unwritable) level.getEntity(id(n));
                check(live != null && !live.legacyBlocked() && ItemUtil.getStack(live.getMaidInv(), 2).is(Items.EMERALD)
                        && ItemUtil.getStack(live.getMaidInv(), 2).getCount() == n - 700, "mutated during save " + n);
                if (n != 745) {
                    var row = archive.find(id(n));
                    check(row != null && archive.items(level, row).isEmpty()
                            && archive.recall(player, row) == MaidArchive.Result.CHANGED,
                            "stale inventory was not locked at flush " + n);
                }
                if (n == 744) live.mode = 0;
            }
            System.out.println("TLM_PROBE CHECK active inventories unchanged after flush, cleared transient failure");
            return;
        }
        check(level.getEntity(id(748)) instanceof EntityMaid normal && !normal.legacyBlocked()
                && !archive.items(level, archive.find(id(748))).isEmpty(), "stale duplicate hijacked owner");
        for (int n = 741; n <= 753; n++) {
            if (n == 748) continue;
            Entity current = level.getEntity(id(n));
            check(current != null, "lost entity " + n);
            if (n == 744 || n == 745) {
                var live = (EntityMaid) current;
                var item = ItemUtil.getStack(live.getMaidInv(), 2);
                check(!live.legacyBlocked() && item.is(Items.EMERALD) && item.getCount() == n - 700
                        && archive.items(level, archive.find(id(n))).stream().anyMatch(slot -> slot.stack().is(Items.EMERALD)),
                        "lost healthy neighbor or transiently recovered maid " + n);
                continue;
            }
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            check(current.saveAsPassenger(output), "cannot re-save " + n);
            var saved = output.buildResult();
            var held = saved.getCompoundOrEmpty("LiequanWriteFailure");
            var partial = held.getCompoundOrEmpty("Partial");
            var inventory = held.getCompoundOrEmpty("Inventory");
            check(saved.read("UUID", UUIDUtil.CODEC).filter(id(n)::equals).isPresent()
                    && !held.isEmpty() && !saved.contains("MaidInventory") && !saved.contains("TombstoneItems"),
                    "not held " + n);
            if (current instanceof EntityMaid maid) {
                var last = held.getCompoundOrEmpty("LastGood");
                var old = last.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks").getCompoundOrEmpty(2);
                var stack = inventory.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks").getCompoundOrEmpty(2);
                check(inventory.getCompoundOrEmpty("equipment").getCompoundOrEmpty("mainhand")
                        .getStringOr("id", "").equals("minecraft:diamond_axe"), "lost real equipment " + n);
                if (n == 741) check(maid.isPassenger() && maid.getVehicle() == level.getEntity(id(754)),
                        "lost rider on boat");
                if (n == 743) check(partial.getListOrEmpty("Passengers").getCompoundOrEmpty(0)
                        .read("UUID", UUIDUtil.CODEC).filter(id(755)::equals).isPresent()
                        && level.getEntity(id(755)) == null, "lost or replayed stand passenger");
                if (n == 751) {
                    var key = partial.getCompoundOrEmpty("LiequanLongKey0");
                    check(LONG_TEXT.equals(join(key.getListOrEmpty("KeyParts"))) && key.getIntOr("Value", 0) == 712
                            && LONG_TEXT.equals(join(partial.getCompoundOrEmpty("Overlong")
                                    .getListOrEmpty("LiequanTextParts"))), "unrecoverable modified UTF-8");
                }
                check(maid.legacyBlocked() && "minecraft:emerald".equals(stack.getStringOr("id", ""))
                        && stack.getIntOr("count", 0) == n - 700 && "minecraft:diamond".equals(old.getStringOr("id", ""))
                        && old.getIntOr("count", 0) == 7 && (n != 741 || PRIVATE.equals(partial.getStringOr("Partial", ""))),
                        "unexpected quarantined snapshot " + n);
                var row = archive.find(id(n));
                check(row == null || archive.items(level, row).isEmpty()
                        && archive.recall(player, row) != MaidArchive.Result.SUCCESS, "stale archive available " + n);
            } else {
                var grave = (EntityTombstone) current;
                check(grave.legacyBlocked() && inventory.getCompoundOrEmpty("TombstoneItems").getListOrEmpty("stacks")
                        .getCompoundOrEmpty(251).getIntOr("count", 0) == 19
                        && !grave.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO).consumesAction()
                        && !grave.isRemoved(), "grave contents " + n);
            }
        }
        System.out.println("TLM_PROBE CHECK " + stage
                + " failed=8+2 lastGood=7 current=41-43,49-53 graves=19x2 transient=44 neighbor=45"
                + " riders=2 longKeyAndValue=21846 each");
    }

    private static String join(ListTag parts) {
        var result = new StringBuilder();
        for (var part : parts) result.append(part.asString().orElseThrow());
        return result.toString();
    }

    private static void largeReward(ServerLevel level, ItemStack photo) {
        var raw = alternate(photo, 787).get(InitDataComponent.MAID_INFO).copyTag();
        raw.getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "stats").putInt("experience", Integer.MAX_VALUE);
        var maid = new Unwritable(level, raw, 0);
        check(!maid.legacyBlocked() && maid.getExperience() == Integer.MAX_VALUE, "invalid legacy experience");
        maid.setPos(9, 130, 9);
        for (int amount : List.of(125, 2477 * 128, Integer.MAX_VALUE)) {
            maid.setExperience(amount);
            long start = System.nanoTime();
            maid.reward(level);
            long micros = (System.nanoTime() - start) / 1000;
            long sum = 0;
            int count = 0;
            var nearby = level.getEntitiesOfClass(net.minecraft.world.entity.ExperienceOrb.class, maid.getBoundingBox().inflate(2));
            for (var orb : nearby) {
                var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
                orb.saveWithoutId(output);
                var tag = output.buildResult();
                check(orb.getValue() == tag.getIntOr("Value", 0) && tag.getIntOr("Count", 0) > 0, "bad orb");
                sum += (long) tag.getIntOr("Value", 0) * tag.getIntOr("Count", 0);
                count++;
                orb.discard();
            }
            System.out.println("TLM_PROBE CHECK legacyXP=" + amount + " actual=" + sum + " orbs=" + count + " us=" + micros);
            check(sum == amount && count <= 60, "experience count or latency");
        }
    }

    private static void silentWrites(ServerLevel level, ItemStack photo) {
        var archive = MaidArchive.get(level);
        var source = alternate(photo, 748).get(InitDataComponent.MAID_INFO).copyTag();
        var healthy = new Unwritable(level, source, 0);
        check(level.addFreshEntity(healthy) && !healthy.legacyBlocked(), "healthy duplicate control");
        var row = archive.find(id(748));
        check(row != null && !archive.items(level, row).isEmpty(), "missing duplicate control");
        var stale = source.copy();
        stale.put(LegacyRecord.WRITE_FAILURE, new CompoundTag());
        stale.store("Owner", UUIDUtil.CODEC, id(55555));
        level.addLegacyChunkEntities(java.util.stream.Stream.of(create(level, stale)));
        System.out.println("TLM_PROBE CHECK duplicate locked healthy archive=" + archive.items(level, row).isEmpty());
        var accepted = new java.util.ArrayList<Integer>();
        for (int mode = 4; mode <= 13; mode++) {
            var draft = new Unwritable(level, source.copy(), mode);
            draft.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_AXE));
            try {
                MaidSnapshot.capture(draft, false);
                accepted.add(mode);
            } catch (IllegalStateException expected) {
                // Must not be published as an ordinary snapshot.
            }
        }
        System.out.println("TLM_PROBE CHECK silently invalid snapshots accepted=" + accepted);
        boolean released = stalePhoto(level, owner(level), photo, true);
        boolean passengers = interruptedPassengers(level, photo);
        check(!released && passengers, "issued old picture or lost a passenger after failed write");
        check(!archive.items(level, row).isEmpty() && accepted.isEmpty(), "incomplete writer safety");
    }

    private static boolean stalePhoto(ServerLevel level, ServerPlayer player, ItemStack photo, boolean first) {
        // Model a saved archive without a live chunk or location entry. A same-generation photo was already in a chest.
        var archive = MaidArchive.get(level);
        var raw = alternate(photo, 765).get(InitDataComponent.MAID_INFO).copyTag();
        var detached = new Unwritable(level, raw, 0);
        var previous = MaidSnapshot.capture(detached, false);
        var issued = new ItemStack(InitItems.PHOTO);
        issued.set(InitDataComponent.MAID_INFO, CustomData.of(previous));
        if (first) {
            archive.track(detached, true);
            ItemsUtil.setStackInSlot(detached.getMaidInv(), 2, new ItemStack(Items.EMERALD, 29));
            archive.holdFailedWrite(detached, new CompoundTag());
        }
        var row = archive.find(id(765));
        check(row != null && row.state().equals("unloaded") && archive.items(level, row).isEmpty()
                && archive.backupPhoto(player, row.id(), previous).isEmpty()
                && archive.recall(player, row) == MaidArchive.Result.CHANGED, "unlocked old inventory");
        var copy = issued.copy();
        boolean ready = LegacyEncounter.ready(level, issued, null);
        boolean released = use(player, issued, 10);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        System.out.println("TLM_PROBE CHECK same-generation stale picture first=" + first
                + " ready=" + ready + " released=" + released + " unchanged=" + ItemStack.matches(issued, copy));
        return ready || released || !ItemStack.matches(issued, copy) || level.getEntity(id(765)) != null;
    }

    private static boolean interruptedPassengers(ServerLevel level, ItemStack photo) {
        var vehicle = new Unwritable(level, alternate(photo, 766).get(InitDataComponent.MAID_INFO).copyTag(), 0);
        for (int i = 0; i < 3; i++) {
            var rider = new net.minecraft.world.entity.decoration.ArmorStand(level, 7, 80, 5) {
                @Override
                protected void addAdditionalSaveData(ValueOutput out) {
                    if (getUUID().equals(id(768))) {
                        out.putInt("WrittenBeforeFault", 27);
                        throw new IllegalStateException(PRIVATE);
                    }
                    super.addAdditionalSaveData(out);
                }
            };
            rider.setUUID(id(767 + i));
            rider.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            check(rider.startRiding(vehicle, true, false), "mount test rider " + i);
        }
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        MaidSnapshot.storeChunk(() -> check(vehicle.saveAsPassenger(out), "vehicle discarded"));
        var held = out.buildResult().getCompoundOrEmpty(LegacyRecord.WRITE_FAILURE);
        var riders = held.getCompoundOrEmpty("Partial").getListOrEmpty("Passengers");
        var ids = new java.util.HashSet<java.util.UUID>();
        for (var entry : riders) {
            var tag = (CompoundTag) entry;
            var uid = LegacyRecord.uuid(tag, "UUID");
            if (uid != null && (uid.equals(id(768)) ? tag.getIntOr("WrittenBeforeFault", 0) == 27
                    : tag.getCompoundOrEmpty("equipment").getCompoundOrEmpty("head").getStringOr("id", "")
                    .equals("minecraft:diamond_helmet"))) ids.add(uid);
        }
        System.out.println("TLM_PROBE CHECK middle rider failed: records=" + riders.size() + " retained="
                + ids.size() + " incomplete=" + held.getBooleanOr("PassengersIncomplete", false));
        return riders.size() == 3 && ids.size() == 3 && held.getBooleanOr("PassengersIncomplete", false);
    }

    private static void snapshots(ServerLevel level, ServerPlayer player, ItemStack photo, String stage) {
        var archive = MaidArchive.get(level);
        for (int number : List.of(731, 732)) {
            var source = alternate(photo, number).get(InitDataComponent.MAID_INFO).copyTag();
            source.store("Pos", Vec3.CODEC, new Vec3(12.5, 80, 8.5));
            if (stage.equals("faults")) {
                var held = new Unwritable(level, source.copy(), number - 730);
                check(level.addFreshEntity(held) && held.legacyBlocked() && archive.find(id(number)) == null,
                        "admitted incompletely serialized " + number);
                var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
                check(held.saveAsPassenger(out) && source.equals(out.buildResult()), "lost suspended original " + number);
            } else {
                check(level.getEntity(id(number)) instanceof EntityMaid maid && !maid.legacyBlocked()
                        && ItemUtil.getStack(maid.getMaidInv(), 2).getCount() == 7 && archive.find(id(number)) != null,
                        "did not recover after serialization fixed " + number);
            }
        }
        if (stage.equals("faults")) {
            MaidTombstoneEvent.CALLBACK.register(event -> {
                if (!id(733).equals(event.getMaid().getUUID())) return;
                var items = event.getTombstone().getItems();
                for (int i = 0; i < items.size(); i++) {
                    if (items.getAmountAsInt(i) > 0) ItemsUtil.setStackInSlot(items, i, ItemStack.EMPTY);
                }
                event.getTombstone().insertItem(new ItemStack(Items.DIAMOND, 43));
                throw new IllegalArgumentException(PRIVATE);
            });
            for (int n : List.of(733, 734)) {
                var source = alternate(photo, n).get(InitDataComponent.MAID_INFO).copyTag();
                source.store("Pos", Vec3.CODEC, new Vec3(12.5, 80, 10.5));
                var live = new Unwritable(level, source, 0);
                check(level.addFreshEntity(live) && !live.legacyBlocked(), "could not create active subject");
                var row = archive.find(id(n));
                check(row != null && row.state().equals("active"), "initial archive failed");
                var target = archive.items(level, row).stream().filter(slot -> slot.stack().is(Items.DIAMOND))
                        .findFirst().orElseThrow();
                live.mode = n == 733 ? 1 : 2;
                archive.track(live, false);
                var photoOut = new ItemStack(InitItems.PHOTO);
                check(!MaidItemStorageHelper.trySaveMaid(photoOut, live, ignored -> {})
                        && !photoOut.has(InitDataComponent.MAID_INFO), "partial photo from failed serializer");
                check(archive.delete(level, row, target) == MaidArchive.Result.CHANGED && live.archiveRevision == 0
                        && ItemUtil.getStack(live.getMaidInv(), 2).getCount() == 7 && row.equals(archive.find(id(n))),
                        "delete mutated live inventory before verifying snapshot");
                MaidBackupsManager.save(level.getServer(), live);
                check(archive.recall(player, row) != MaidArchive.Result.SUCCESS, "recall emitted partial snapshot");
                if (n == 733) {
                    live.archiveRevision++;
                    check(archive.fallbackFilm(live).isEmpty(), "stale revision produced a film");
                    live.archiveRevision--;
                    live.archiveGeneration++;
                    check(archive.fallbackFilm(live).isEmpty(), "stale generation produced a film");
                    live.archiveGeneration--;
                    live.remove(Entity.RemovalReason.KILLED);
                    check(archive.fallbackFilm(live).isEmpty(), "replayed fallback film");
                } else {
                    live.discard();
                }
            }
        }
        var graves = level.getEntitiesOfClass(EntityTombstone.class, new net.minecraft.world.phys.AABB(0, 70, 0, 16, 95, 16),
                e -> id(733).equals(e.maidId()));
        check(graves.size() == 1 && archive.find(id(733)).state().equals("film"), "lost or duplicated callback grave");
        var items = graves.getFirst().getItems();
        int films = 0, diamonds = 0;
        for (int i = 0; i < items.size(); i++) {
            var item = ItemUtil.getStack(items, i);
            if (item.is(Items.DIAMOND)) diamonds += item.getCount();
            if (item.is(InitItems.FILM)) {
                films++;
                var tag = item.get(InitDataComponent.MAID_INFO).copyTag();
                check(tag.read("UUID", UUIDUtil.CODEC).filter(id(733)::equals).isPresent()
                        && tag.read("Owner", UUIDUtil.CODEC).filter(player.getUUID()::equals).isPresent()
                        && !tag.contains("MaidInventory") && !tag.contains("MaidBaubleInventory")
                        && !tag.contains("MaidHideInventory") && !tag.contains("MaidTaskInventory")
                        && !tag.contains("MaidBackpackState") && !tag.contains("equipment")
                        && !tag.contains("Partial") && LegacyEncounter.validSnapshot(level, tag, true),
                        "fallback film duplicated inventory or invalid");
            }
        }
        check(films == 1 && diamonds == 7, "bad callback contents " + films + "/" + diamonds);
        System.out.println("TLM_PROBE CHECK snapshot " + stage
                + " thrown and codec failures isolated, delete unchanged, single fallback grave film=1 diamond=7");
    }

    private static void duplicates(ServerLevel level, ServerPlayer player, ItemStack photo, String stage) {
        var first = alternate(photo, 150).get(InitDataComponent.MAID_INFO).copyTag();
        var second = first.copy();
        second.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks").getCompoundOrEmpty(2).putInt("count", 13);
        var stone = grave(151);
        var secondStone = stone.copy();
        secondStone.getCompoundOrEmpty("TombstoneItems").getListOrEmpty("stacks").getCompoundOrEmpty(251)
                .putInt("count", 29);
        if (stage.equals("faults")) {
            level.addLegacyChunkEntities(java.util.stream.Stream.of(create(level, first.copy()),
                    create(level, second.copy()), create(level, stone.copy()), create(level, secondStone.copy())));
        }
        int maids = 0, graves = 0;
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof EntityMaid maid && maid.legacyBlocked()
                    || entity instanceof EntityTombstone tomb && tomb.legacyBlocked())) continue;
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            check(entity.saveAsPassenger(output), "could not save held duplicate");
            var saved = output.buildResult();
            var savedId = saved.read("UUID", UUIDUtil.CODEC).orElse(null);
            if (!id(150).equals(savedId) && !id(151).equals(savedId)) continue;
            check(!savedId.equals(entity.getUUID()) && saved.getBooleanOr("LiequanDuplicate", false),
                    "duplicate still has a live identity");
            saved.remove("LiequanDuplicate");
            if (entity instanceof EntityMaid) {
                check(saved.equals(second), "second maid data changed");
                maids++;
            } else {
                check(saved.equals(secondStone) && !entity.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO).consumesAction()
                        && !entity.isRemoved(), "second grave data changed or collected");
                graves++;
            }
        }
        System.out.println("TLM_PROBE CHECK duplicates held maid=" + maids + " grave=" + graves + " stage=" + stage);
        check(maids == 1 && graves == 1, "missing second record " + maids + "/" + graves);
        if (stage.equals("faults_retry")) {
            check(level.getEntity(id(150)) == null && level.getEntity(id(151)) == null,
                    "discarding originals reactivated duplicate inventories");
        } else {
            check(level.getEntity(id(150)) instanceof EntityMaid active && !active.legacyBlocked()
                    && active.getHealth() == 20 && ItemUtil.getStack(active.getMaidInv(), 2).getCount() == 7,
                    "wrong primary maid or cramming damage");
            check(level.getEntity(id(151)) instanceof EntityTombstone active && !active.legacyBlocked()
                    && ItemUtil.getStack(active.getItems(), 251).getCount() == 19, "wrong primary grave");
            if (stage.equals("faults_saved")) {
                level.getEntity(id(150)).discard();
                level.getEntity(id(151)).discard();
            }
        }
    }

    private static void passengers(ServerLevel level, ItemStack photo, String stage) {
        for (int n = 700; n < 705; n++) {
            boolean grave = n == 702;
            var tag = grave ? grave(n) : alternate(photo, n).get(InitDataComponent.MAID_INFO).copyTag();
            var rider = new CompoundTag();
            rider.putString("id", n == 700 ? "absent_test:carrier" : "minecraft:armor_stand");
            rider.store("UUID", UUIDUtil.CODEC, id(n + 20));
            rider.store("Pos", Vec3.CODEC, new Vec3(7, 80, 8));
            rider.putString("MarkerData", PRIVATE);
            var passengers = new ListTag();
            passengers.add(rider);
            if (n == 701) passengers.add(rider.copy());
            if (n == 702) rider.getListOrEmpty("Pos").set(0, DoubleTag.valueOf(Double.NaN));
            if (n == 703) tag.getCompoundOrEmpty("MaidSchedulePos").putString("Dimension", BAD_DIM);
            tag.put("Passengers", passengers);
            if (stage.equals("faults")) {
                var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag.copy());
                var root = EntityType.loadEntityRecursive(input, level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false),
                        EntityProcessor.NOP);
                check(root != null, "lost passenger root " + n);
                if (n == 704) {
                    check(!((EntityMaid) root).legacyBlocked() && root.getPassengers().size() == 1
                            && root.getFirstPassenger().getUUID().equals(id(n + 20)), "valid rider not instantiated");
                    continue;
                }
                check(level.addFreshEntity(root), "lost passenger tree " + n);
            }
            if (n == 704) continue;
            var root = level.getEntity(id(n));
            check((root instanceof EntityMaid maid && maid.legacyBlocked() || root instanceof EntityTombstone tomb
                    && tomb.legacyBlocked()) && root.getPassengers().isEmpty() && level.getEntity(id(n + 20)) == null,
                    "rider activated " + n);
            var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            check(root.saveAsPassenger(out), "not saved " + n);
            check(out.buildResult().equals(tag), "passenger data changed " + n);
        }
        System.out.println("TLM_PROBE CHECK held 4 complete passenger trees, no orphan spawn, stage=" + stage);
    }

    private static void otherFields(ServerLevel level, ItemStack photo) throws Exception {
        var problems = new ArrayList<String>();
        LegacyFurnitureCases.otherFields(level, problems);
        LegacyDecorationCases.otherFields(level, problems);
        var text = "旧".repeat(22000);
        for (var raw : List.of(data(photo, 1970, "schedule"), grave(1971))) {
            raw.putString("TooLong", text);
            raw.putInt(text, 29);
            var entity = create(level, raw);
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            check(entity.saveAsPassenger(output), "suspended not saveable");
            var saved = output.buildResult();
            if (!saved.contains(LegacyRecord.WRITE_FAILURE)) {
                problems.add("unwritable-" + entity.getClass().getSimpleName());
                continue;
            }
            var bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(saved, bytes);
            var read = NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.create(4L << 20));
            var held = read.getCompoundOrEmpty(LegacyRecord.WRITE_FAILURE).getCompoundOrEmpty("Partial");
            var key = held.getCompoundOrEmpty("LiequanLongKey0");
            for (var parts : List.of(key.getListOrEmpty("KeyParts"),
                    held.getCompoundOrEmpty("TooLong").getListOrEmpty("LiequanTextParts"))) {
                var restored = new StringBuilder();
                for (int i = 0; i < parts.size(); i++) restored.append(parts.getStringOr(i, ""));
                if (!restored.toString().equals(text)) problems.add("lost-text");
            }
            var again = create(level, read);
            var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            String bag = entity instanceof EntityMaid ? "MaidInventory" : "TombstoneItems";
            if (key.getIntOr("Value", -1) != 29 || !raw.get(bag).equals(held.get(bag))
                    || !again.getUUID().equals(entity.getUUID()) || !again.saveAsPassenger(out)
                    || !out.buildResult().equals(saved)) problems.add("changed-draft");
        }
        System.out.println("TLM_PROBE CHECK other old field round-trips, correct defaults, held maid and grave " + problems);
        check(problems.isEmpty(), "legacy field preservation " + problems);
    }

    private static int referenceSize(Tag tag) {
        if (tag instanceof CompoundTag fields) {
            int n = 48 + fields.size() * 64;
            for (var e : fields.entrySet()) n += 2 * e.getKey().length() + referenceSize(e.getValue());
            return n;
        }
        if (tag instanceof ListTag items) {
            int n = 36 + 4 * items.size();
            for (var item : items) n += referenceSize(item);
            return n;
        }
        return tag.sizeInBytes();
    }

    private static void budgets(ItemStack photo) {
        var sample = photo.get(InitDataComponent.MAID_INFO).copyTag();
        var all = new ArrayList<Tag>();
        all.add(sample);
        all.addAll(sample.values());
        for (int width : List.of(0, 1, 2, 32, 127, 128, 129, 257)) {
            var rows = new ListTag();
            var map = new CompoundTag();
            for (int i = 0; i < width; i++) {
                var numbers = new CompoundTag();
                numbers.putInt("Index", i);
                numbers.putString("字", "abcdefgh".repeat(3));
                map.put("Record-" + i, numbers);
                rows.add(numbers);
            }
            all.add(rows);
            all.add(map);
        }
        int runs = 0;
        for (var raw : all) {
            int size = referenceSize(raw);
            for (int available : new int[]{0, size / 2, size - 1, size, size + 1, size + 32768}) {
                int expected = Math.max(-1, available - size);
                check(LegacyRecord.remainingBytes(raw, available) == expected, "bad remaining size " + size);
                runs++;
            }
        }
        for (int depth : List.of(1, 31, 32, 33, 127, 128, 129, 150)) {
            Tag value = StringTag.valueOf("boundary");
            for (int i = 0; i < depth; i++) {
                if (i % 3 == 0) {
                    var rows = new ListTag();
                    rows.add(value);
                    value = rows;
                } else {
                    var map = new CompoundTag();
                    map.put("Deep", value);
                    map.putInt("Other", i);
                    value = map;
                }
            }
            check(LegacyRecord.bounded(value) == (depth <= 128), "depth mismatch " + depth);
        }
        var keys = new CompoundTag();
        keys.putString(LONG_TEXT, "bad");
        keys.putString("after", "ok");
        check(!LegacyRecord.bounded(keys), "ignored overlong key");
        var text = new CompoundTag();
        text.putString("bad", LONG_TEXT);
        check(!LegacyRecord.bounded(text), "ignored overlong text");
        var nodes = new ListTag();
        var empty = new CompoundTag();
        for (int i = 0; i < 65535; i++) nodes.add(empty);
        check(LegacyRecord.bounded(nodes), "node allowance too small");
        nodes.add(empty);
        check(!LegacyRecord.bounded(nodes), "node allowance exceeded");
        System.out.println("TLM_PROBE CHECK budget parity bytes=" + runs + " depth=8 nodes=65536 UTF=2");
    }

    private static void syncFields(ServerLevel level, ItemStack photo) throws Exception {
        var ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
        var issues = new ArrayList<String>();
        var longText = Component.empty();
        for (int i = 0; i < 80; i++) longText.append(Component.literal("w".repeat(28000)));
        var tinyName = Component.literal("Kit").withStyle(s -> s.withHoverEvent(new HoverEvent.ShowText(longText)));
        var name = ComponentSerialization.CODEC.encodeStart(ops, tinyName).getOrThrow();
        var big = new CompoundTag();
        big.putByteArray("StoredField", new byte[2200000]);
        var gear = new ItemStack(Items.DIAMOND_SWORD);
        gear.set(DataComponents.CUSTOM_DATA, CustomData.of(big));
        var sword = (CompoundTag) ItemStack.CODEC.encodeStart(ops, gear).getOrThrow();
        for (var kind : List.of("maid", "grave", "gear", "bag", "grave_slot", "photo", "shulker", "many", "many_bag")) {
            var bytes = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
            try {
                var part = new CompoundTag();
                part.putByteArray("StoredField", new byte[180 * 1024]);
                var medium = new ItemStack(Items.DIAMOND_SWORD);
                medium.set(DataComponents.CUSTOM_DATA, CustomData.of(part));
                if (kind.equals("photo") || kind.equals("shulker") || kind.equals("many")) {
                    var original = alternate(photo, 2320);
                    if (kind.equals("photo")) {
                        original.set(DataComponents.CUSTOM_DATA, CustomData.of(big));
                    } else {
                        var box = new ItemStack(Items.SHULKER_BOX);
                        var contents = new ArrayList<ItemStack>();
                        contents.add(original);
                        if (kind.equals("many")) {
                            for (int i = 0; i < 13; i++) contents.add(medium.copy());
                        } else contents.add(gear);
                        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));
                        original = box;
                    }
                    var raw = (CompoundTag) ItemStack.CODEC.encodeStart(ops, original).getOrThrow();
                    var stack = LegacyStack.guard(ItemStack.CODEC).parse(ops, roundTrip(raw)).getOrThrow();
                    ItemStack.STREAM_CODEC.encode(bytes, stack);
                    if (bytes.readableBytes() >= 1 << 20) issues.add(kind + "-" + bytes.readableBytes());
                    else ItemStack.STREAM_CODEC.decode(bytes);
                    if (!stack.is(InitItems.SEALED_LEGACY_ITEM) || !LegacyStack.retry(stack, level).isEmpty()
                            || !stack.get(InitDataComponent.SEALED_STACK).copyTag().equals(raw)) {
                        issues.add(kind + "-unsealed-or-changed");
                    }
                    continue;
                }
                boolean grave = kind.startsWith("grave");
                var raw = grave ? grave(2310) : data(photo, 2311, "far");
                switch (kind) {
                    case "maid" -> raw.put("CustomName", name);
                    case "grave" -> raw.put("MaidName", name);
                    case "gear" -> {
                        var equipment = new CompoundTag();
                        equipment.put("mainhand", sword);
                        raw.put("equipment", equipment);
                    }
                    case "bag" -> raw.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks").set(2, sword);
                    case "many_bag" -> {
                        var slots = raw.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks");
                        for (int i = 0; i < 13; i++) slots.set(i, ItemStack.CODEC.encodeStart(ops, medium).getOrThrow());
                    }
                    case "grave_slot" -> raw.getCompoundOrEmpty("TombstoneItems").getListOrEmpty("stacks").set(1, sword);
                }
                var entity = create(level, roundTrip(raw));
                var values = entity.getEntityData().getNonDefaultValues();
                if (values != null) {
                    ClientboundSetEntityDataPacket.STREAM_CODEC.encode(bytes,
                            new ClientboundSetEntityDataPacket(entity.getId(), values));
                    if (bytes.readableBytes() >= 1 << 20) issues.add(kind + "-" + bytes.readableBytes());
                    else ClientboundSetEntityDataPacket.STREAM_CODEC.decode(bytes);
                }
                if (entity instanceof EntityMaid maid && !maid.legacyBlocked()
                        || entity instanceof EntityTombstone tomb && !tomb.legacyBlocked()) {
                    issues.add(kind + "-unprotected");
                    continue;
                }
                var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
                if (!entity.saveAsPassenger(output) || !raw.equals(roundTrip(output.buildResult()))) issues.add(kind + "-lost");
            } catch (Exception | StackOverflowError error) {
                issues.add(kind + "-" + error.getClass().getSimpleName());
            } finally {
                bytes.release();
            }
        }
        System.out.println("TLM_PROBE CHECK large styled names and stock components, nine cases " + issues);
        check(issues.isEmpty(), "large fields " + issues);
        // A photograph can hide its own large payload. The ordinary siblings must still be usable.
        var picture = alternate(photo, 2321);
        var details = picture.get(InitDataComponent.MAID_INFO).copyTag();
        details.putByteArray("PrivateMaidData", new byte[900 * 1024]);
        picture.set(InitDataComponent.MAID_INFO, CustomData.of(details));
        var medium = new ItemStack(Items.DIAMOND_SWORD);
        var part = new CompoundTag();
        part.putByteArray("StoredField", new byte[180 * 1024]);
        medium.set(DataComponents.CUSTOM_DATA, CustomData.of(part));
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(picture, medium, medium.copy())));
        var raw = (CompoundTag) ItemStack.CODEC.encodeStart(ops, box).getOrThrow();
        var kept = LegacyStack.guard(ItemStack.CODEC).parse(ops, roundTrip(raw)).getOrThrow();
        check(ItemStack.matches(box, kept) && LegacyStack.displayOnly(kept), "legitimate large photo sealed");
        var wire = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        try {
            ItemStack.STREAM_CODEC.encode(wire, kept);
            int length = wire.readableBytes();
            var result = ItemStack.STREAM_CODEC.decode(wire).get(DataComponents.CONTAINER);
            check(!wire.isReadable() && length < 512 * 1024 && LegacyStack.displayOnly(result.copyOne())
                    && result.allItemsCopyStream().filter(i -> ItemStack.matches(i, medium)).count() == 2
                    && ItemStack.matches(kept, box), "large photograph changed ordinary neighbors");
            System.out.println("TLM_PROBE CHECK unsealed photo 900 KiB and two ordinary 180 KiB siblings bytes=" + length);
        } finally {
            wire.release();
        }
    }

    private static CompoundTag roundTrip(CompoundTag root) throws Exception {
        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(root, bytes);
        return NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.create(8L << 20));
    }

    private static CompoundTag unpack(CompoundTag fields) throws Exception {
        if (!fields.contains("LiequanRawNbtGzip")) return fields;
        return NbtIo.readCompressed(new ByteArrayInputStream(fields.getByteArray("LiequanRawNbtGzip").orElseThrow()),
                NbtAccounter.create(4L << 20));
    }

    // A valid disk tree near the vanilla limit must survive extra nesting after mounting a vehicle.
    private static ArrayList<String> depthBoundary(ServerLevel level, ItemStack photo) throws Exception {
        var problems = new ArrayList<String>();
        var raw = data(photo, 2300, "schedule");
        var next = raw;
        for (int i = 0; i < 508; i++) {
            var child = new CompoundTag();
            next.put("Nested", child);
            next = child;
        }
        next.putInt("DeepMarker", 511);
        var root = new CompoundTag();
        var rows = new ListTag();
        rows.add(raw);
        root.put("Entities", rows);
        var fresh = roundTrip(root).getListOrEmpty("Entities").getCompoundOrEmpty(0);
        var entity = create(level, fresh);
        check(entity instanceof EntityMaid maid && maid.legacyBlocked(), "deep source is not held");
        var boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
        boat.setPos(entity.position());
        check(entity.startRiding(boat, true, false), "cannot move deep passenger");
        try {
            var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            MaidSnapshot.storeChunk(() -> check(boat.saveAsPassenger(out), "boat not saved"));
            rows.set(0, out.buildResult());
            var child = roundTrip(root).getListOrEmpty("Entities").getCompoundOrEmpty(0)
                    .getListOrEmpty("Passengers").getCompoundOrEmpty(0);
            var full = child.contains(LegacyRecord.WRITE_FAILURE) ? unpack(child.getCompoundOrEmpty(LegacyRecord.WRITE_FAILURE)
                    .getCompoundOrEmpty("Partial")) : child;
            if (!full.equals(raw)) problems.add("passenger-changed");
        } catch (Exception | StackOverflowError ex) {
            problems.add("passenger-" + ex.getClass().getSimpleName());
        }
        var fields = HeldFields.keep(null, fresh, "Nested");
        var read = unpack(roundTrip(fields));
        if (!read.getCompoundOrEmpty("Nested").equals(raw.getCompoundOrEmpty("Nested"))) problems.add("fields");
        var other = new CompoundTag();
        other.put("Second", fresh.get("Nested"));
        fields = HeldFields.keep(fields, other, "Second");
        var bytes = roundTrip(fields).getByteArray("LiequanRawNbtGzip1");
        if (bytes.isEmpty() || !NbtIo.readCompressed(new ByteArrayInputStream(bytes.orElseThrow()),
                NbtAccounter.create(4L << 20)).equals(other)
                || !unpack(fields).getCompoundOrEmpty("Nested").equals(raw.getCompoundOrEmpty("Nested"))) {
            problems.add("two-fields");
        }
        System.out.println("TLM_PROBE CHECK valid 511-layer original moved onto boat and held fields " + problems);
        return problems;
    }

    private static final class LaterPassenger extends EntityBox {
        private final int mode;

        LaterPassenger(ServerLevel level, int mode, int number) {
            super(level);
            this.mode = mode;
            setUUID(id(number));
        }

        @Override
        protected void addAdditionalSaveData(ValueOutput output) {
            super.addAdditionalSaveData(output);
            output.putInt("RiderContents", 16);
            if (mode == 1) throw new IllegalArgumentException(PRIVATE);
            if (mode == 2) output.store("Bad", com.mojang.serialization.Codec.intRange(0, 1), 9);
            if (mode == 3) output.putString("TooLong", LONG_TEXT);
        }
    }

    private static void writingRiders(ServerLevel level, String stage) {
        var photo = ((Container) level.getBlockEntity(new BlockPos(6, 80, 6))).getItem(19);
        for (int i = 0; i < 8; i++) {
            int n = 2400 + i;
            int mode = i % 4;
            boolean grave = i >= 4;
            if (stage.equals("writing")) {
                var raw = grave ? grave(n) : data(photo, n, "schedule");
                if (grave) raw.putString("OwnerId", PRIVATE);
                raw.store("Pos", Vec3.CODEC, new Vec3(i + 1.5, 80, 11.5));
                if (mode == 2 || mode == 3) {
                    var prior = new CompoundTag();
                    prior.putString("id", "absent_test:seat");
                    prior.store("UUID", UUIDUtil.CODEC, id(n + 20));
                    var before = new ListTag();
                    before.add(prior);
                    raw.put("Passengers", before);
                }
                if (mode == 3) {
                    var earlier = new CompoundTag();
                    earlier.putInt("InventorySentinel", 71);
                    var recovered = new CompoundTag();
                    recovered.putInt("Original", 20);
                    earlier.put("AdditionalPassengers", recovered);
                    raw.put(LegacyRecord.WRITE_FAILURE, earlier);
                }
                var root = create(level, raw);
                check(level.addFreshEntity(root), "failed to add held parent " + n);
                var rider = new LaterPassenger(level, mode, n + 10);
                rider.setPos(root.position());
                check(level.addFreshEntity(rider) && rider.startRiding(root, true, false), "rider missing " + n);
            }
            var root = level.getEntity(id(n));
            check(root instanceof EntityMaid maid && maid.legacyBlocked()
                    || root instanceof EntityTombstone tomb && tomb.legacyBlocked(), "unblocked parent " + n);
            if (stage.equals("writing") || stage.equals("writing_again")) {
                check(root.getPassengers().size() == 1 && root.getFirstPassenger() == level.getEntity(id(n + 10)),
                        "detached live passenger " + n);
                continue;
            }
            check(level.getEntity(id(n + 10)) == null && level.getEntity(id(n + 20)) == null
                    && root.getPassengers().isEmpty(), "held passenger released " + n);
            var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            check(root.saveAsPassenger(out), "lost held parent " + n);
            var saved = out.buildResult();
            var held = saved.getCompoundOrEmpty(LegacyRecord.WRITE_FAILURE);
            var prior = saved.getListOrEmpty("Passengers");
            if (mode >= 2) check(prior.size() == 1
                    && id(n + 20).equals(LegacyRecord.uuid(prior.getCompoundOrEmpty(0), "UUID")), "lost original " + n);
            if (mode == 3) check(held.getIntOr("InventorySentinel", -1) == 71
                    && held.getCompoundOrEmpty("AdditionalPassengers").getIntOr("Original", -1) == 20,
                    "overwritten failure " + n);
            var rows = mode == 0 ? prior : held.getCompoundOrEmpty(mode == 3 ? "AdditionalPassengers1"
                    : "AdditionalPassengers").getListOrEmpty("Passengers");
            var item = rows.getCompoundOrEmpty(0);
            check((mode == 0 || held.getBooleanOr("PassengersIncomplete", false)) && rows.size() == 1
                    && id(n + 10).equals(LegacyRecord.uuid(item, "UUID")) && item.getIntOr("RiderContents", 0) == 16
                    && (mode != 3 || LONG_TEXT.equals(join(item.getCompoundOrEmpty("TooLong")
                    .getListOrEmpty("LiequanTextParts")))), "lost added passenger " + n);
        }
        System.out.println("TLM_PROBE CHECK held parents with 8 new riders, originals and prior write failure preserved " + stage);
    }

    private static void heldRiders(ServerLevel level, ItemStack photo) throws Exception {
        var problems = new ArrayList<String>();
        int n = 2000;
        for (boolean tomb : List.of(true, false)) {
            for (boolean original : List.of(false, true)) {
                for (int mode = 0; mode < 4; mode++) {
                    n++;
                    var raw = tomb ? grave(n) : data(photo, n, "schedule");
                    if (tomb) raw.putString("OwnerId", PRIVATE);
                    raw.remove("Passengers");
                    var before = new ListTag();
                    if (original) {
                        var prior = new CompoundTag();
                        prior.putString("id", "absent_test:seat");
                        prior.store("UUID", UUIDUtil.CODEC, id(n + 100));
                        before.add(prior);
                        raw.put("Passengers", before);
                    }
                    var root = create(level, raw);
                    var label = (tomb ? "grave" : "maid") + (original ? "-tree-" : "-single-") + mode;
                    var rider = new LaterPassenger(level, mode, n + 200);
                    rider.setPos(root.position());
                    check(rider.startRiding(root, true, false), "cannot place additional passenger " + label);
                    var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
                    try {
                        MaidSnapshot.storeChunk(() -> check(root.saveAsPassenger(out), "lost parent " + label));
                    } catch (RuntimeException | StackOverflowError ex) {
                        problems.add(label + "/" + ex.getClass().getSimpleName());
                        continue;
                    }
                    var saved = out.buildResult();
                    var siblings = saved.getListOrEmpty("Passengers");
                    var failure = saved.getCompoundOrEmpty(LegacyRecord.WRITE_FAILURE);
                    var rows = mode == 0 ? siblings : failure.getCompoundOrEmpty("AdditionalPassengers")
                            .getListOrEmpty("Passengers");
                    var last = rows.isEmpty() ? new CompoundTag() : rows.getCompoundOrEmpty(rows.size() - 1);
                    if (original && (siblings.isEmpty() || !before.getFirst().equals(siblings.getFirst()))
                            || !rider.getUUID().equals(LegacyRecord.uuid(last, "UUID"))
                            || last.getIntOr("RiderContents", -1) != 16
                            || mode == 0 && (!failure.isEmpty() || siblings.size() != before.size() + 1)
                            || mode != 0 && (!failure.getBooleanOr("PassengersIncomplete", false)
                            || rows.size() != 1 || !siblings.equals(before))
                            || mode == 3 && !last.getCompoundOrEmpty("TooLong").contains("LiequanTextParts")) {
                        problems.add(label + "/lost");
                        continue;
                    }
                    var bytes = new ByteArrayOutputStream();
                    NbtIo.writeCompressed(saved, bytes);
                    var read = NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.create(4L << 20));
                    var loaded = create(level, read);
                    var after = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
                    check(loaded.saveAsPassenger(after) && saved.equals(after.buildResult()), "changed passenger " + label);
                }
            }
        }
        System.out.println("TLM_PROBE CHECK 16 held parent and newly attached passenger combinations " + problems);
        check(problems.isEmpty(), "held rider save " + problems);
        var broken = data(photo, 2360, "schedule");
        broken.putString("Passengers", PRIVATE);
        broken.putString(LegacyRecord.WRITE_FAILURE, PRIVATE);
        var root = create(level, broken);
        for (int i = 0; i < 3; i++) {
            var rider = new LaterPassenger(level, i == 1 ? 1 : 0, 2361 + i);
            rider.setPos(root.position());
            check(rider.startRiding(root, true, false), "cannot attach sibling " + i);
        }
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        MaidSnapshot.storeChunk(() -> check(root.saveAsPassenger(out), "missing parent with malformed fields"));
        var record = roundTrip(out.buildResult());
        var failure = record.getCompoundOrEmpty(LegacyRecord.WRITE_FAILURE);
        var riders = failure.getCompoundOrEmpty("AdditionalPassengers").getListOrEmpty("Passengers");
        check(failure.getStringOr("Previous", "").equals(PRIVATE) && record.getStringOr("Passengers", "").equals(PRIVATE)
                && failure.getBooleanOr("PassengersIncomplete", false) && riders.size() == 3,
                "lost parent fields or sibling riders");
        for (int i = 0; i < 3; i++) {
            var row = riders.getCompoundOrEmpty(i);
            check(id(2361 + i).equals(LegacyRecord.uuid(row, "UUID")) && row.getIntOr("RiderContents", 0) == 16,
                    "missing passenger after failure " + i);
        }
        System.out.println("TLM_PROBE CHECK malformed existing passenger and recovery tags plus three new riders");
    }

    private static Entity create(ServerLevel level, CompoundTag tag) {
        return EntityType.create(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag),
                level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false)).orElseThrow();
    }

    private static CompoundTag grave(int n) {
        var tag = new CompoundTag();
        tag.putString("id", NS + "tombstone");
        tag.store("OwnerId", UUIDUtil.CODEC, LegacyRegistries.ownerId());
        tag.store("UUID", UUIDUtil.CODEC, id(n));
        tag.store("Pos", Vec3.CODEC, new Vec3(7.5, 80, 8.5));
        var slots = new ListTag();
        for (int i = 0; i < 256; i++) slots.add(new CompoundTag());
        var gem = slots.getCompoundOrEmpty(251);
        gem.putString("id", "minecraft:diamond");
        gem.putInt("count", 19);
        var items = new CompoundTag();
        items.put("stacks", slots);
        tag.put("TombstoneItems", items);
        return tag;
    }

    private static CompoundTag data(ItemStack source, int n, String mode) {
        var tag = alternate(source, n).get(InitDataComponent.MAID_INFO).copyTag();
        var attachments = tag.getCompoundOrEmpty(ATTACHMENTS);
        var schedule = tag.getCompoundOrEmpty("MaidSchedulePos");
        switch (mode) {
            case "current", "schedule" -> {
                if (mode.equals("current")) tag.put("MaidAutomation", new CompoundTag());
                schedule.putString("Dimension", BAD_DIM);
                tag.put("MaidSchedulePos", schedule);
            }
            case "point" -> schedule.putIntArray("Work", new int[]{0, 1});
            case "motion" -> tag.store("Motion", Vec3.CODEC, new Vec3(1, Double.NaN, 0));
            case "rotation" -> {
                var angles = new ListTag();
                angles.add(FloatTag.valueOf(Float.POSITIVE_INFINITY));
                angles.add(FloatTag.valueOf(1));
                tag.put("Rotation", angles);
            }
            case "position" -> tag.store("Pos", Vec3.CODEC, new Vec3(Double.NaN, 80, 6));
            case "health" -> tag.putFloat("Health", Float.NaN);
            case "radius" -> attachments.getCompoundOrEmpty(NS + "task").putInt("restrict_radius", Integer.MAX_VALUE);
            case "radius_long" -> attachments.getCompoundOrEmpty(NS + "task").putLong("restrict_radius", (1L << 32) + 9);
            case "wrong_counter" -> tag.putString(MaidArchive.GENERATION, PRIVATE);
            case "bad_revision" -> tag.putLong(MaidArchive.REVISION, -42);
            case "decimal_counter" -> tag.putDouble(MaidArchive.GENERATION, Double.NaN);
            case "broken_marker" -> tag.putInt(LegacyEncounter.CONVERTED, 42);
            case "broken_auto" -> tag.putString("MaidAutomation", PRIVATE);
            case "missing_bag" -> tag.remove("MaidInventory");
            case "attributes_type" -> tag.putInt("attributes", 1);
            case "negative_xp" -> {
                var stats = attachments.getCompoundOrEmpty(NS + "stats");
                stats.putInt("experience", -1);
                attachments.put(NS + "stats", stats);
            }
            case "big_count" -> tag.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks")
                    .getCompoundOrEmpty(2).putLong("count", (1L << 32) + 7);
            case "attribute" -> {
                var fields = new ListTag();
                var bad = new CompoundTag();
                bad.putString("id", "minecraft:movement_speed");
                bad.putDouble("base", Double.NaN);
                fields.add(bad);
                tag.put("attributes", fields);
            }
            case "name" -> tag.putInt("CustomName", 17);
            case "sound" -> attachments.getCompoundOrEmpty(NS + "profile").putString("sound_pack_id", "A".repeat(32768));
            case "attachment" -> attachments.put("not a valid:id", new CompoundTag());
            case "deep" -> {
                var next = tag;
                for (int i = 0; i < 150; i++) {
                    var child = new CompoundTag();
                    next.put("nested", child);
                    next = child;
                }
            }
            case "far" -> {}
            default -> throw new AssertionError(mode);
        }
        return tag;
    }

    private static ItemStack carrier(ItemStack source, int n, String mode) {
        var item = source.copy();
        item.set(InitDataComponent.MAID_INFO, CustomData.of(data(source, n, mode)));
        return item;
    }

    private static void invalidUses(ServerLevel level, ServerPlayer player, ItemStack photo, ItemStack film) {
        var archive = MaidArchive.get(level);
        var compass = new ItemStack(InitItems.KAPPA_COMPASS);
        compass.set(InitDataComponent.KAPPA_COMPASS_DIMENSION, BAD_DIM);
        check(ItemKappaCompass.getDimension(compass) == null, "compass");
        int n = 200;
        var modes = List.of("schedule", "position", "motion", "rotation", "name", "health", "point",
                "sound", "attachment", "attribute", "radius", "deep", "current", "radius_long", "negative_xp",
                "wrong_counter", "bad_revision", "decimal_counter", "broken_marker", "broken_auto", "attributes_type");
        for (String mode : modes) {
            for (var source : List.of(photo, film, photo.copy())) {
                int number = n++;
                var stack = carrier(source, number, mode);
                boolean negative = source.is(InitItems.FILM);
                if (source != photo && !negative) {
                    var slab = new ItemStack(InitItems.SMART_SLAB_HAS_MAID);
                    slab.set(InitDataComponent.MAID_INFO, stack.get(InitDataComponent.MAID_INFO));
                    stack = slab;
                }
                var copy = stack.copy();
                boolean used = negative ? ItemFilm.tryFilmToMaid(stack, level, new BlockPos(9, 80, 10), player)
                        : use(player, stack, 7);
                check(!used && ItemStack.matches(stack, copy) && archive.find(id(number)) == null
                        && level.getEntity(id(number)) == null, mode + " consumed " + number);
                if (negative) {
                    check(ItemFilm.spawnFromFilm(stack, level, new BlockPos(9, 80, 10)) == null
                            && ItemStack.matches(stack, copy), "altar or shrine bypass " + mode);
                }
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                check(archive.register(player) != MaidArchive.Result.SUCCESS && archive.find(id(number)) == null,
                        "admin registration " + mode);
            }
            var raw = data(photo, n++, mode);
            var before = raw.copy();
            check(MaidItemStorageHelper.createMaidPhoto(level, raw).isEmpty() && (raw.equals(before)
                    || raw.toString().equals(before.toString())), "restored broken backup " + mode);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        for (String mode : List.of("missing_bag", "big_count")) {
            var stack = carrier(photo, n++, mode);
            var original = stack.copy();
            check(!use(player, stack, 7) && ItemStack.matches(stack, original), "silently read " + mode);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        System.out.println("TLM_PROBE CHECK rejected " + modes.size() + " faults each for photo, film, slab, altar,"
                + " registration, backup; absent inventory and count overflow blocked; compass safe");
    }

    private static void callbacks(ServerLevel level, ServerPlayer player, ItemStack photo, ItemStack film) {
        // Register only in this disposable JVM. Verify actual Item.useOn and shrine entry points.
        MaidAndItemTransformEvent.TO_MAID.register(event -> {
            var tag = event.getData();
            var id = tag.read("UUID", UUIDUtil.CODEC).orElseThrow();
            if (id.equals(id(410))) {
                event.getItem().shrink(1);
                throw new IllegalStateException(PRIVATE);
            } else if (id.equals(id(411))) {
                tag.store("Owner", UUIDUtil.CODEC, id(999));
            } else if (id.equals(id(412))) {
                tag.getCompoundOrEmpty("MaidSchedulePos").putString("Dimension", BAD_DIM);
            } else if (id.equals(id(413))) {
                tag.putLong(MaidArchive.GENERATION, 100);
            } else if (id.equals(id(415))) {
                tag.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks").set(2, new CompoundTag());
            }
        });
        MaidAndItemTransformEvent.TO_ITEM.register(event -> {
            var id = event.getMaid().getUUID();
            if (id.equals(id(420))) event.getData().store("Owner", UUIDUtil.CODEC, id(998));
            if (id.equals(id(421))) event.getData().putLong(MaidArchive.REVISION, 21);
            if (id.equals(id(422))) event.getData().getCompoundOrEmpty("MaidSchedulePos").putString("Dimension", BAD_DIM);
            if (id.equals(id(423)) || id.equals(id(430))) {
                event.getItem().shrink(1);
                event.getData().remove("Owner");
                throw new IllegalArgumentException(PRIVATE);
            }
            if (id.equals(id(424))) event.getData().getCompoundOrEmpty("MaidInventory")
                    .getListOrEmpty("stacks").set(2, new CompoundTag());
            if (id.equals(id(425))) event.getItem().shrink(1);
        });
        int[] shrineNotifications = {0};
        MaidAndItemTransformEvent.AFTER_RELEASE.register((maid, stack) -> {
            if (maid.getUUID().equals(id(414))) throw new IllegalArgumentException(PRIVATE);
            if (maid.getUUID().equals(id(416))) {
                check(level.getEntity(id(416)) == maid && stack.is(InitItems.FILM) && stack.getCount() == 1,
                        "shrine notified before admission or after film consumption");
                shrineNotifications[0]++;
                throw new IllegalArgumentException(PRIVATE);
            }
        });
        for (int i : List.of(410, 411, 412, 413, 415)) {
            var item = alternate(i == 412 ? film : photo, i);
            check(LegacyEncounter.ready(level, item, player), "callback input");
            var before = item.copy();
            boolean spawned = i == 412 ? ItemFilm.spawnFromFilm(item, level, new BlockPos(11, 80, 10)) != null
                    : use(player, item, 10);
            check(!spawned && ItemStack.matches(item, before) && level.getEntity(id(i)) == null,
                    "callback changed carrier or spawned " + i);
        }
        for (int i : List.of(420, 421, 422, 423, 424, 425)) {
            var backup = alternate(photo, i).get(InitDataComponent.MAID_INFO).copyTag();
            var before = backup.copy();
            check(MaidItemStorageHelper.createMaidPhoto(level, backup).isEmpty() && backup.equals(before)
                    && MaidArchive.get(level).find(id(i)) == null, "bad backup event " + i);
        }
        var real = alternate(photo, 414);
        check(LegacyEncounter.ready(level, real, player), "post-commit setup");
        var corrupt = real.copy();
        var changed = corrupt.get(InitDataComponent.MAID_INFO).copyTag();
        changed.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks").getCompoundOrEmpty(2).putInt("count", 12);
        corrupt.set(InitDataComponent.MAID_INFO, CustomData.of(changed));
        check(!use(player, corrupt, 8) && !corrupt.isEmpty() && level.getEntity(id(414)) == null,
                "converted carrier differed from original snapshot");
        var duplicate = real.copy();
        check(use(player, real, 9) && real.isEmpty() && level.getEntity(id(414)) instanceof EntityMaid maid
                && ItemUtil.getStack(maid.getMaidInv(), 2).getCount() == 7 && !use(player, duplicate, 11)
                && !duplicate.isEmpty(), "post-commit callback duplicated release");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        var negative = alternate(film, 416);
        var stale = negative.copy();
        var pos = new BlockPos(11, 80, 10);
        check(ItemFilm.tryFilmToMaid(negative, level, pos, player) && negative.isEmpty()
                        && level.getEntity(id(416)) instanceof EntityMaid revived && revived.isAlive()
                        && !ItemFilm.tryFilmToMaid(stale, level, pos, player) && !stale.isEmpty()
                        && level.getEntity(id(416)) == revived && shrineNotifications[0] == 1,
                "shrine must consume only the successful film even when notification throws");
        System.out.println("TLM_PROBE CHECK admitted old film notified exactly once, throwing listener and stale retry");
        capture(level, player, photo);
        System.out.println("TLM_PROBE CHECK pre-commit failures 5 releases + 6 backups, changed converted copy rejected,"
                + " post-commit exception preserved 7 diamonds once");
    }

    private static void capture(ServerLevel level, ServerPlayer player, ItemStack photo) {
        var archive = MaidArchive.get(level);
        var center = new BlockPos(13, 78, 15);
        for (int i = 420; i <= 425; i++) {
            var original = alternate(photo, i);
            check(use(player, original, 8) && original.isEmpty(), "could not prepare capture " + i);
            var maid = (EntityMaid) level.getEntity(id(i));
            maid.setHomeModeEnable(true);
            maid.setHomeTo(center, 14);
            var entry = archive.find(id(i));
            var empty = new ItemStack(InitItems.SMART_SLAB_EMPTY);
            player.setItemInHand(InteractionHand.MAIN_HAND, empty);
            SlabClickEvent.onInteract(new InteractMaidEvent(player, maid, empty));
            check(!maid.isRemoved() && player.getMainHandItem() == empty && empty.getCount() == 1
                    && !player.getCooldowns().isOnCooldown(empty), "lost slab or live maid " + i);
            var target = new ItemStack(InitItems.PHOTO);
            check(!MaidItemStorageHelper.trySaveMaid(target, maid, tag -> {})
                    && !target.has(InitDataComponent.MAID_INFO) && target.getCount() == 1,
                    "wrote invalid target " + i);
            check(maid.isHomeModeEnable() && maid.getHomeRadius() == 14 && maid.getHomePosition().equals(center)
                    && ItemUtil.getStack(maid.getMaidInv(), 2).getCount() == 7 && entry.equals(archive.find(id(i))),
                    "altered original maid " + i);
            maid.discard();
        }
        var original = alternate(photo, 430);
        check(use(player, original, 9), "could not prepare death");
        var dead = (EntityMaid) level.getEntity(id(430));
        dead.remove(Entity.RemovalReason.KILLED);
        var tombs = level.getEntitiesOfClass(EntityTombstone.class, dead.getBoundingBox().inflate(6),
                e -> id(430).equals(e.maidId()));
        check(tombs.size() == 1 && archive.find(id(430)).state().equals("film"), "missing grave or archive");
        var items = tombs.getFirst().getItems();
        int films = 0, diamonds = 0;
        for (int n = 0; n < items.size(); n++) {
            var slot = ItemUtil.getStack(items, n);
            if (slot.is(Items.DIAMOND)) diamonds += slot.getCount();
            if (!slot.is(InitItems.FILM)) continue;
            films++;
            var raw = slot.get(InitDataComponent.MAID_INFO).copyTag();
            check(raw.read("UUID", UUIDUtil.CODEC).filter(id(430)::equals).isPresent()
                    && raw.read("Owner", UUIDUtil.CODEC).filter(player.getUUID()::equals).isPresent()
                    && !raw.contains("Health") && !raw.contains("equipment") && !raw.contains("MaidInventory")
                    && LegacyEncounter.validSnapshot(level, raw, true), "invalid film after callback failure");
        }
        check(films == 1 && diamonds == 7, "death delivery changed " + films + "/" + diamonds);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        System.out.println("TLM_PROBE CHECK 6 failed slab and photo captures preserved hands, home and inventory;"
                + " failed TO_ITEM death preserved valid film=1 diamonds=7");
    }
}
