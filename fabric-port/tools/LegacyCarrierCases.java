package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.SafeItemStacks;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyStack;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.NonNullList;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import static dev.liequan.smoke.LegacyWorldProbe.*;

/** The missing registry entry is next to the carrier, outside its opaque maid_info component. */
final class LegacyCarrierCases {
    private static final String TOMATO = "farmersdelight:tomato";

    private static CompoundTag box(ServerLevel level, ItemStack photo, int n) {
        // A missing mod item would mask silent slot/count coercion in the vanilla control.
        return box(level, photo, n, "minecraft:apple");
    }

    private static CompoundTag box(ServerLevel level, ItemStack photo, int n, String siblingId) {
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                ItemStack.EMPTY, alternate(photo, n), ItemStack.EMPTY, new ItemStack(Items.EMERALD, 11))));
        var ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
        var tag = (CompoundTag) ItemStack.CODEC.encodeStart(ops, box).getOrThrow();
        var sibling = new CompoundTag();
        sibling.putString("id", siblingId);
        sibling.putInt("count", 9);
        var slot = new CompoundTag();
        slot.putInt("slot", 8);
        slot.put("item", sibling);
        tag.getCompoundOrEmpty("components").getListOrEmpty("minecraft:container").add(slot);
        return tag;
    }

    private static GameType beforeCreative;

    private static ItemStack middle(int n) {
        var data = new CompoundTag();
        var payload = new byte[160 * 1024];
        new java.util.Random(n).nextBytes(payload);
        data.putByteArray("payload", payload);
        data.putInt("Index", n);
        data.putString("id", "missing_test:sealed");
        var sealed = new ItemStack(InitItems.SEALED_LEGACY_ITEM);
        sealed.set(InitDataComponent.SEALED_STACK, CustomData.of(data));
        return sealed;
    }

    private static void aggregate(ServerLevel level) {
        var originals = new ArrayList<ItemStack>();
        var outbound = new ArrayList<ItemStack>();
        for (int n = 0; n < 54; n++) {
            var item = middle(n);
            check(!LegacyStack.displayOnly(item), "unnecessary single-item suppression");
            originals.add(item);
            outbound.add(item.copy());
        }
        var packet = new ClientboundContainerSetContentPacket(7, 31, outbound, new ItemStack(Items.EMERALD, 19));
        var bytes = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        try {
            ClientboundContainerSetContentPacket.STREAM_CODEC.encode(bytes, packet);
            int size = bytes.readableBytes();
            System.out.println("TLM_PROBE CHECK 54 x 160 KiB inventory wire bytes=" + size);
            check(size < 1536 * 1024, "aggregate too large " + size);
            var decoded = ClientboundContainerSetContentPacket.STREAM_CODEC.decode(bytes);
            check(!bytes.isReadable() && decoded.items().size() == 54 && decoded.carriedItem().is(Items.EMERALD)
                    && decoded.carriedItem().getCount() == 19 && decoded.stateId() == 31, "bad packet boundary");
            int marked = 0;
            for (int i = 0; i < originals.size(); i++) {
                var source = originals.get(i);
                var wire = decoded.items().get(i);
                check(ItemStack.matches(source, middle(i)), "original was changed " + i);
                if (LegacyStack.displayOnly(wire)) {
                    check(LegacyStack.displayOnly(source) && !LegacyStack.displayOnly(middle(i))
                            && wire.get(InitDataComponent.SEALED_STACK).copyTag().size() == 1, "missing creative guard " + i);
                    marked++;
                } else {
                    check(ItemStack.matches(wire, source), "incorrect full record " + i);
                }
            }
            check(marked > 0 && marked < 54, "unexpected marker count");
            System.out.println("TLM_PROBE CHECK aggregate original bytes preserved=8847360 markers=" + marked
                    + " untouched identical copies not locked");
        } finally {
            bytes.release();
        }
    }

    static void wire(ServerPlayer player, String stage) {
        var inventory = player.getInventory();
        if (stage.equals("wire")) {
            for (int i = 20; i <= 25; i++) check(inventory.getItem(i).isEmpty(), "wire test slot " + i);
            beforeCreative = player.gameMode();
            player.setGameMode(GameType.CREATIVE);
            var data = new CompoundTag();
            var blob = new byte[1 << 20];
            blob[0] = 17;
            blob[blob.length - 1] = 73;
            data.putByteArray("payload", blob);
            data.putString("id", "missing_test:sealed");
            var sealed = new ItemStack(InitItems.SEALED_LEGACY_ITEM);
            sealed.set(InitDataComponent.SEALED_STACK, CustomData.of(data));
            var box = new ItemStack(Items.SHULKER_BOX);
            var photo = new ItemStack(InitItems.PHOTO);
            data.put("MaidAutomation", new CompoundTag());
            photo.set(InitDataComponent.MAID_INFO, CustomData.of(data));
            var contents = new ArrayList<>(List.of(new ItemStack(Items.APPLE, 5), photo));
            for (int i = 0; i < 14; i++) contents.add(middle(i));
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));
            inventory.setItem(20, sealed);
            inventory.setItem(21, box);
            inventory.setItem(25, middle(25));
            player.inventoryMenu.broadcastFullState();
            return;
        }
        for (int i : List.of(20, 21)) {
            var top = inventory.getItem(i);
            check(LegacyStack.displayOnly(top), "server no longer holds original " + i);
            var item = i == 20 ? top : top.get(DataComponents.CONTAINER).allItemsCopyStream().toList().get(1);
            var data = item.get(i == 20 ? InitDataComponent.SEALED_STACK : InitDataComponent.MAID_INFO);
            var blob = data.copyTag().getByteArray("payload").orElseThrow();
            check(blob.length == 1 << 20 && blob[0] == 17 && blob[blob.length - 1] == 73, "wire truncated " + i);
        }
        check(inventory.getItem(22).isEmpty() && inventory.getItem(23).isEmpty()
                && inventory.getItem(24).is(Items.EMERALD) && inventory.getItem(24).getCount() == 19, "creative control");
        var nested = inventory.getItem(21).get(DataComponents.CONTAINER).allItemsCopyStream().toList();
        check(nested.size() == 16 && nested.getFirst().is(Items.APPLE) && nested.getFirst().getCount() == 5,
                "nested aggregate inventory");
        for (int i = 0; i < 14; i++) check(ItemStack.matches(nested.get(i + 2), middle(i)), "medium item missing " + i);
        check(ItemStack.matches(inventory.getItem(25), middle(25)), "aggregate-only slot replaced " + stage);
        if (stage.equals("wire_result")) {
            check(LegacyStack.displayOnly(inventory.getItem(25)), "no live creative guard");
            player.setGameMode(beforeCreative);
        }
        System.out.println("TLM_PROBE CHECK creative " + stage
                + " preserved 2 x 1 MiB + 15 x 160 KiB, no empty replacements, no copied placeholders, vanilla 19 emeralds");
    }

    static void structures(ServerLevel level, ItemStack photo) throws Exception {
        var ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
        simpleAndHeld(level);
        malformedSlots(level, photo);
        aggregate(level);
        int collapsed = 0;
        var cases = List.of("duplicate", "out_of_range", "slot_float", "count_float", "long", "overflow",
                "outer", "deep", "missing_component", "large", "unknown_sibling", "extra_count", "lost_wrapper",
                "box_shape", "bag_shape", "no_component_table", "no_item");
        for (int i = 0; i < cases.size(); i++) {
            String issue = cases.get(i);
            var raw = box(level, photo, 550 + i);
            var parts = raw.getCompoundOrEmpty("components");
            var rows = parts.getListOrEmpty("minecraft:container");
            var child = rows.getCompoundOrEmpty(0).getCompoundOrEmpty("item");
            var last = rows.getCompoundOrEmpty(2);
            var fruit = last.getCompoundOrEmpty("item");
            switch (issue) {
                case "duplicate" -> last.putInt("slot", 1);
                case "out_of_range" -> last.putInt("slot", 27);
                case "slot_float" -> last.putDouble("slot", 8.5);
                case "count_float" -> raw.putFloat("count", 1.0f);
                case "long" -> child.putLong("count", 4294967297L);
                case "overflow" -> fruit.putLong("count", 4294967305L);
                case "outer" -> raw.putLong("count", 4294967297L);
                case "extra_count" -> child.putInt("count", 2);
                case "lost_wrapper" -> rows.set(0, child);
                case "box_shape" -> parts.put("minecraft:container", rows.getCompoundOrEmpty(0));
                case "bag_shape" -> {
                    parts.remove("minecraft:container");
                    parts.put("minecraft:bundle_contents", child);
                }
                case "no_component_table" -> child.putString("components", "fixture-private-marker");
                case "no_item" -> {
                    var wrapped = new CompoundTag();
                    wrapped.putString("Error", "missing-slot");
                    wrapped.put("item", child);
                    var broken = new ListTag();
                    broken.add(wrapped);
                    parts.put("minecraft:container", broken);
                }
                case "unknown_sibling" -> fruit.putString("id", "missing_test:fruit");
                case "missing_component" -> parts.putString("missing_test:contents", "metadata");
                case "large" -> {
                    parts.putByteArray("missing_test:array", new byte[1 << 20]);
                    last.putInt("slot", 1);
                }
                case "deep" -> {
                    var tail = child.getCompoundOrEmpty("components").getCompoundOrEmpty("touhou_little_maid:maid_info");
                    for (int d = 0; d < 150; d++) {
                        var next = new CompoundTag();
                        tail.put("inner", next);
                        tail = next;
                    }
                    tail.putInt("keep", 827);
                }
            }
            var copy = raw.copy();
            if (i < 7) {
                var vanilla = ItemStack.CODEC.parse(ops, raw);
                if (vanilla.isSuccess()) collapsed++;
                if (issue.equals("duplicate")) {
                    var contents = vanilla.getOrThrow().get(DataComponents.CONTAINER);
                    check(contents.allItemsCopyStream().noneMatch(stack -> stack.is(InitItems.PHOTO))
                            && contents.allItemsCopyStream().anyMatch(stack -> stack.is(Items.APPLE)
                            && stack.getCount() == 9), "vanilla duplicate slot did not displace the photo");
                }
            }
            var input = new CompoundTag();
            input.put("Item", raw);
            var value = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), input);
            var stack = value.read("Item", ItemStack.CODEC).orElse(ItemStack.EMPTY);
            check(stack.is(InitItems.SEALED_LEGACY_ITEM) && LegacyStack.retry(stack, level).isEmpty(),
                    "silently overwrote original " + issue);
            var roundTrip = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
            var persisted = LegacyStack.guard(ItemStack.CODEC).parse(ops, roundTrip).getOrThrow();
            var record = persisted.get(InitDataComponent.SEALED_STACK).copyTag();
            if (issue.equals("deep")) {
                var bytes = record.getByteArray("LiequanRawNbtGzip").orElseThrow();
                record = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.create(4L << 20));
            }
            check(copy.equals(raw) && copy.equals(record) && ItemStack.matches(stack, persisted)
                    && MaidArchive.get(level).find(id(550 + i)) == null, "raw bytes changed " + issue);
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
            try {
                ItemStack.STREAM_CODEC.encode(buf, persisted);
                int length = buf.readableBytes();
                var remote = ItemStack.STREAM_CODEC.decode(buf);
                check(!buf.isReadable() && remote.is(InitItems.SEALED_LEGACY_ITEM)
                        && (issue.equals("large") || issue.equals("deep")
                        ? length < 512 && LegacyStack.displayOnly(remote) && LegacyStack.displayOnly(persisted)
                        : ItemStack.matches(stack, remote)),
                        "packet error " + issue);
            } finally {
                buf.release();
            }
        }
        check(collapsed > 0, "no silent codec result reproduced");
        var control = box(level, photo, 590);
        var rows = control.getCompoundOrEmpty("components").getListOrEmpty("minecraft:container");
        rows.getCompoundOrEmpty(2).putInt("slot", 1);
        rows.remove(0);
        var vanilla = ItemStack.CODEC.parse(ops, control).getOrThrow();
        var loaded = LegacyStack.guard(ItemStack.CODEC).parse(ops, control).getOrThrow();
        check(ItemStack.matches(vanilla, loaded), "unrelated NBT changed");
        System.out.println("TLM_PROBE CHECK carrier structures=" + cases.size() + " full originals saved, vanilla accepted="
                + collapsed + "/7 ambiguous; oversized wire limited; unrelated vanilla unchanged");
    }

    private static CompoundTag emerald(int slot, int count) {
        var row = new CompoundTag();
        row.putByte("Slot", (byte) slot);
        row.putString("id", "minecraft:emerald");
        row.putInt("count", count);
        return row;
    }

    private static void simpleAndHeld(ServerLevel level) throws Exception {
        var ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
        var cases = List.of("removed", "zero", "float", "long", "held_zero", "held_two", "held_long",
                "held_component", "held_sibling", "long_text", "long_key");
        var failed = new ArrayList<String>();
        String text = "颜".repeat(22000);
        for (var issue : cases) {
            var row = emerald(3, 1);
            row.putString("id", "touhou_little_maid:power_point");
            if (issue.startsWith("held")) {
                row.putString("id", "touhou_little_maid:sealed_legacy_item");
                var parts = new CompoundTag();
                var payload = emerald(8, 11);
                payload.putString("id", "touhou_little_maid:unknown_old_item");
                parts.put("touhou_little_maid:sealed_stack", payload);
                row.put("components", parts);
            }
            switch (issue) {
                case "removed" -> row.putString("id", "touhou_little_maid:unknown_old_item");
                case "zero", "held_zero" -> row.putInt("count", 0);
                case "float" -> row.putFloat("count", 2.5f);
                case "long", "held_long" -> row.putLong("count", 4294967297L);
                case "held_two" -> row.putInt("count", 2);
                case "held_component" -> row.getCompoundOrEmpty("components")
                        .putString("touhou_little_maid:sealed_stack", "broken");
                case "held_sibling" -> row.getCompoundOrEmpty("components").putInt("missing_test:old", 9);
                case "long_text", "long_key" -> {
                    var parts = new CompoundTag();
                    if (issue.equals("long_text")) parts.putString("missing_test:label", text);
                    else parts.putInt(text, 37);
                    row.put("components", parts);
                }
            }
            var copy = row.copy();
            try {
                var data = new CompoundTag();
                var items = new ListTag();
                items.add(emerald(0, 13));
                items.add(row);
                items.add(emerald(4, 5));
                data.put("Items", items);
                var slots = NonNullList.withSize(9, ItemStack.EMPTY);
                ContainerHelper.loadAllItems(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data), slots);
                var stack = slots.get(3);
                check(stack.is(InitItems.SEALED_LEGACY_ITEM) && stack.getCount() == 1
                        && LegacyStack.retry(stack, level).isEmpty() && copy.equals(row)
                        && slots.get(0).getCount() == 13 && slots.get(4).getCount() == 5, "read");
                var bytes = new ByteArrayOutputStream();
                NbtIo.writeCompressed((CompoundTag) ItemStack.CODEC.encodeStart(ops, stack).getOrThrow(), bytes);
                var stored = NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.create(4L << 20));
                var guarded = LegacyStack.guard(ItemStack.CODEC);
                var again = guarded.parse(ops, stored).getOrThrow();
                check(ItemStack.matches(stack, again) && ItemStack.matches(again, guarded.parse(ops,
                        ItemStack.CODEC.encodeStart(ops, again).getOrThrow()).getOrThrow()), "reload");
                var original = again.get(InitDataComponent.SEALED_STACK).copyTag();
                if (issue.startsWith("long_")) {
                    var parts = original.getCompoundOrEmpty("LiequanItemDraft").getCompoundOrEmpty("components");
                    var chunks = issue.equals("long_text") ? parts.getCompoundOrEmpty("missing_test:label")
                            .getListOrEmpty("LiequanTextParts") : parts.getCompoundOrEmpty("LiequanLongKey0")
                            .getListOrEmpty("KeyParts");
                    var joined = new StringBuilder();
                    for (int i = 0; i < chunks.size(); i++) joined.append(chunks.getStringOr(i, ""));
                    check(joined.toString().equals(text) && (issue.equals("long_text")
                            || parts.getCompoundOrEmpty("LiequanLongKey0").getIntOr("Value", -1) == 37), "split");
                } else {
                    check(original.equals(row), "raw");
                }
            } catch (Exception | AssertionError ex) {
                failed.add(issue + "/" + ex.getClass().getSimpleName());
            }
        }
        var normal = new CompoundTag();
        normal.putString("id", "touhou_little_maid:power_point");
        for (int count : new int[]{1, 37}) {
            if (count > 1) normal.putInt("count", count);
            var stack = SafeItemStacks.OPTIONAL.parse(ops, normal).getOrThrow();
            check(stack.is(InitItems.POWER_POINT) && stack.getCount() == count, "healthy simple item");
        }
        check(failed.isEmpty(), "lost simple or held stacks " + failed);
        System.out.println("TLM_PROBE CHECK " + cases.size()
                + " simple and previously held stacks saved, two reloads stable, original slots and valid counts intact");
    }

    private static void conflict(ServerLevel level, ItemStack sealed, String key, int capacity,
                                 ListTag source, int... expected) {
        check(sealed.is(InitItems.SEALED_LEGACY_ITEM) && sealed.getCount() == 1
                && LegacyStack.retry(sealed, level).isEmpty(), "conflicting rows lost or activated " + key);
        var ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
        var tag = ItemStack.CODEC.encodeStart(ops, sealed).getOrThrow();
        var loaded = LegacyStack.guard(ItemStack.CODEC).parse(ops, tag).getOrThrow();
        check(ItemStack.matches(loaded, sealed), "changed during reload " + key);
        var group = loaded.get(InitDataComponent.SEALED_STACK).copyTag().getCompoundOrEmpty("LiequanSlotConflict");
        var saved = group.getListOrEmpty("Records");
        check(group.getStringOr("Inventory", "").equals(key) && group.getIntOr("Capacity", 0) == capacity
                && saved.size() == expected.length, "conflict metadata " + key);
        for (int i = 0; i < expected.length; i++) {
            var entry = saved.getCompoundOrEmpty(i);
            int index = expected[i];
            check(entry.getIntOr("Index", -1) == index && source.get(index).equals(entry.get("Stack")),
                    "conflict changed row " + key + "[" + index + "]");
        }
    }

    private static void malformedSlots(ServerLevel level, ItemStack photo) {
        var raw = box(level, photo, 790);
        var row = raw.getCompoundOrEmpty("components").getListOrEmpty("minecraft:container")
                .getCompoundOrEmpty(0).getCompoundOrEmpty("item").copy();
        var data = new CompoundTag();
        var slots = new ListTag();
        slots.add(emerald(0, 17));
        slots.add(emerald(1, 13));
        slots.add(row);
        data.put("stacks", slots);
        data.put("Items", row);
        var gear = new CompoundTag();
        gear.put("offhand", emerald(0, 8));
        gear.put("legacy_slot", raw);
        var helmet = new CompoundTag();
        helmet.putString("id", "minecraft:diamond_helmet");
        gear.put("head", helmet);
        data.put("equipment", gear);
        var same = data.copy();
        var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data);
        var handler = new ItemStacksResourceHandler(2);
        handler.deserialize(input);
        var grid = NonNullList.withSize(3, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(input, grid);
        var equipment = input.read("equipment", EntityEquipment.CODEC).orElse(new EntityEquipment());
        var off = equipment.get(EquipmentSlot.OFFHAND);
        var last = ItemUtil.getStack(handler, 1);
        var fixed = grid.getFirst();
        System.out.println("TLM_PROBE CHECK damaged physical slots preserved positional="
                + last.is(InitItems.SEALED_LEGACY_ITEM) + " single=" + fixed.is(InitItems.SEALED_LEGACY_ITEM)
                + " equipment=" + off.is(InitItems.SEALED_LEGACY_ITEM));
        check(ItemUtil.getStack(handler, 0).getCount() == 17 && same.equals(data), "mutation or shifted slot");
        conflict(level, last, "stacks", 2, slots, 1, 2);
        check(fixed.is(InitItems.SEALED_LEGACY_ITEM) && LegacyStack.retry(fixed, level).isEmpty()
                && fixed.get(InitDataComponent.SEALED_STACK).copyTag().getCompoundOrEmpty("LiequanMalformedInventory")
                .getCompoundOrEmpty("Items").equals(row), "single row lost");
        check(off.is(InitItems.SEALED_LEGACY_ITEM) && LegacyStack.retry(off, level).isEmpty()
                && equipment.get(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET), "equipment lost");
        var held = off.get(InitDataComponent.SEALED_STACK).copyTag().getCompoundOrEmpty("LiequanEquipmentConflict");
        check(held.size() == 2 && held.getCompoundOrEmpty("offhand").equals(gear.get("offhand"))
                && held.getCompoundOrEmpty("legacy_slot").equals(raw), "equipment conflict changed");
        slots.set(1, new CompoundTag());
        slots.set(2, emerald(2, 3));
        slots.add(row);
        handler.deserialize(input);
        check(ItemUtil.getStack(handler, 0).getCount() == 17, "healthy positional displaced");
        conflict(level, ItemUtil.getStack(handler, 1), "stacks", 2, slots, 2, 3);
        slots.remove(3);
        handler.deserialize(input);
        check(ItemUtil.getStack(handler, 1).isEmpty(), "unrelated inventory changed");
    }

    static void outerSlots(ServerLevel level, ItemStack photo) {
        var data = new CompoundTag();
        var rows = new ListTag();
        var first = box(level, photo, 595);
        first.putByte("Slot", (byte) 2);
        rows.add(first);
        rows.add(emerald(0, 11));
        rows.add(emerald(2, 8));
        rows.add(emerald(3, 12));
        var last = box(level, photo, 596);
        last.putInt("Slot", 3);
        rows.add(last);
        for (int i = 0; i < 4; i++) {
            var bad = box(level, photo, 600 + i);
            switch (i) {
                case 0 -> bad.putByte("Slot", (byte) -1);
                case 1 -> bad.putLong("Slot", 4294967296L);
                case 2 -> bad.putFloat("Slot", 0.25f);
                case 3 -> bad.putString("Slot", "fixture-private-marker");
            }
            rows.add(bad);
        }
        var same = rows.copy();
        for (var key : List.of("Items", "Inventory", "EnderItems")) data.put(key, rows);
        var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data);
        for (boolean utility : List.of(false, true)) {
            var slots = NonNullList.withSize(5, ItemStack.EMPTY);
            if (utility) SafeItemStacks.loadContainer(input, slots);
            else ContainerHelper.loadAllItems(input, slots);
            System.out.println("TLM_PROBE CHECK outer rows utility=" + utility + " "
                    + slots.stream().map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString()).toList());
            conflict(level, slots.get(2), "Items", 5, rows, 0, 2);
            conflict(level, slots.get(3), "Items", 5, rows, 3, 4);
            conflict(level, slots.get(1), "Items", 5, rows, 5, 6, 7, 8);
            check(slots.getFirst().is(Items.EMERALD) && slots.getFirst().getCount() == 11
                    && slots.get(4).isEmpty(), "uncontested slot");
        }
        var player = FakePlayer.get(level, new com.mojang.authlib.GameProfile(id(6175), "SlotOwner"));
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        player.saveWithoutId(out);
        var root = out.buildResult();
        root.put("Inventory", rows);
        root.put("EnderItems", rows);
        player.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), root));
        for (var key : List.of("Inventory", "EnderItems")) {
            boolean bag = key.equals("Inventory");
            Container target = bag ? player.getInventory() : player.getEnderChestInventory();
            int size = bag ? 36 : 27;
            conflict(level, target.getItem(1), key, size, rows, 5, 6, 7, 8);
            conflict(level, target.getItem(2), key, size, rows, 0, 2);
            conflict(level, target.getItem(3), key, size, rows, 3, 4);
            check(target.getItem(0).getCount() == 11 && target.getItem(4).isEmpty(), "neighbor changed " + key);
        }
        check(rows.equals(same), "input side effect");
        var full = new ListTag();
        full.add(emerald(0, 13));
        full.add(emerald(1, 19));
        full.add(last);
        data.put("Items", full);
        var slots = NonNullList.withSize(2, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(input, slots);
        conflict(level, slots.get(1), "Items", 2, full, 1, 2);
        check(slots.getFirst().getCount() == 13, "neighbor lost to overflow");
        full.set(2, emerald(1, 23));
        ContainerHelper.loadAllItems(input, slots);
        check(slots.get(1).is(Items.EMERALD) && slots.get(1).getCount() == 23, "unrelated vanilla collision changed");
        System.out.println("TLM_PROBE CHECK outer slot conflicts x4, full overflow preserved, unrelated vanilla unchanged");
    }

    static void missing(ServerLevel level, Container barrel, ItemStack photo) {
        var items = new CompoundTag();
        for (String key : List.of("Items", "Inventory", "EnderItems")) {
            var tag = box(level, photo, 74 + items.size(), TOMATO);
            tag.putByte("Slot", (byte) 7);
            var list = new ListTag();
            list.add(tag);
            items.put(key, list);
        }
        items.put("Item", box(level, photo, 77, TOMATO));
        var equipment = new CompoundTag();
        equipment.put("offhand", box(level, photo, 78, TOMATO));
        var helmet = new CompoundTag();
        helmet.putString("id", "minecraft:iron_helmet");
        equipment.put("head", helmet);
        items.put("equipment", equipment);
        var copy = items.copy();
        var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), items);
        var slots = NonNullList.withSize(27, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(input, slots);
        var player = owner(level);
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        player.saveWithoutId(out);
        var data = out.buildResult();
        data.put("Inventory", items.get("Inventory"));
        data.put("EnderItems", items.get("EnderItems"));
        data.put("equipment", equipment);
        player.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));

        var dropped = new ItemEntity(level, 9, 81, 10, new ItemStack(Items.APPLE));
        out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        dropped.saveWithoutId(out);
        data = out.buildResult();
        data.put("Item", items.get("Item"));
        dropped.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
        check(!dropped.isRemoved(), "drop incorrectly discarded");
        var saved = List.of(slots.get(7), player.getInventory().removeItemNoUpdate(7),
                player.getEnderChestInventory().removeItemNoUpdate(7), dropped.getItem(), player.getOffhandItem());
        check(player.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET), "lost neighbor equipment");
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        System.out.println("TLM_PROBE CHECK carrier mixed container outer stacks="
                + saved.stream().map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString()).toList());
        var ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
        var initial = items.getCompoundOrEmpty("Item");
        var status = ItemStack.CODEC.parse(ops, initial);
        System.out.println("TLM_PROBE CHECK original decoder success=" + status.isSuccess()
                + " partial=" + status.resultOrPartial().isPresent() + " original count="
                + initial.getCompoundOrEmpty("components").getListOrEmpty("minecraft:container").size());
        for (var stack : saved) {
            if (!stack.has(DataComponents.CONTAINER)) continue;
            System.out.println("TLM_PROBE CHECK visible contents=" + stack.get(DataComponents.CONTAINER)
                    .allItemsCopyStream().map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString()).toList());
        }
        check(items.equals(copy), "mutated storage input");
        for (int i = 0; i < saved.size(); i++) {
            var stack = saved.get(i);
            checkSealed(level, stack, photo, i);
            check(barrel.getItem(firstSlot(i)).isEmpty(), "fixture occupied");
            barrel.setItem(firstSlot(i), stack);
        }
        barrel.setChanged();
    }

    private static int firstSlot(int i) {
        return i == 4 ? 18 : i + 3;
    }

    private static int nextSlot(int i) {
        return i == 4 ? 19 : 8 + i;
    }

    private static CompoundTag original(ServerLevel level, ItemStack photo, int i) {
        var tag = box(level, photo, 74 + i, TOMATO);
        if (i < 3) tag.putByte("Slot", (byte) 7);
        return tag;
    }

    private static void checkSealed(ServerLevel level, ItemStack stack, ItemStack photo, int i) {
        check(stack.is(InitItems.SEALED_LEGACY_ITEM) && stack.getCount() == 1 && !stack.getItem().canFitInsideContainerItems()
                && MaidArchive.get(level).find(id(74 + i)) == null, "missing item swallowed container " + i);
        var data = stack.get(InitDataComponent.SEALED_STACK);
        check(data != null && data.copyTag().equals(original(level, photo, i)), "raw lost or nested " + i);
    }

    static void stillMissing(ServerLevel level, Container barrel, ItemStack photo) throws Exception {
        var player = owner(level);
        open(player, barrel);
        for (int i = 0; i < 5; i++) {
            var held = barrel.removeItemNoUpdate(firstSlot(i));
            checkSealed(level, held, photo, i);
            player.setItemInHand(InteractionHand.MAIN_HAND, held);
            check(held.getItem().use(level, player, InteractionHand.MAIN_HAND) == InteractionResult.FAIL
                    && player.getMainHandItem() == held, "consumed unavailable data");
            checkSealed(level, held, photo, i);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            check(barrel.getItem(nextSlot(i)).isEmpty(), "relocation target occupied");
            barrel.setItem(nextSlot(i), held);
            barrel.setItem(firstSlot(i), new ItemStack(Items.DIAMOND, i + 2));
        }
        check(barrel.getItem(7).isEmpty(), "original slot occupied");
        barrel.setItem(7, new ItemStack(Items.AMETHYST_SHARD, 23));
        barrel.setChanged();
        System.out.println("TLM_PROBE CHECK missing on second boot, original tags equal, retries refused, 5 items moved");
    }

    static void recovered(ServerLevel level, Container barrel, ItemStack source) throws Exception {
        var player = owner(level);
        check(barrel.getItem(12).is(Items.EMERALD) && barrel.getItem(12).getCount() == 61, "lost original neighbor");
        check(barrel.getItem(7).is(Items.AMETHYST_SHARD) && barrel.getItem(7).getCount() == 23, "previous Slot used");
        for (int i = 0; i < 5; i++) {
            check(barrel.getItem(firstSlot(i)).is(Items.DIAMOND) && barrel.getItem(firstSlot(i)).getCount() == i + 2,
                    "reused slot overwritten " + i);
            var item = barrel.getItem(nextSlot(i));
            var held = new ItemStack(InitItems.SEALED_LEGACY_ITEM);
            held.set(InitDataComponent.SEALED_STACK, CustomData.of(original(level, source, i)));
            player.setItemInHand(InteractionHand.MAIN_HAND, held);
            check(held.getItem().use(level, player, InteractionHand.MAIN_HAND).consumesAction()
                    && ItemStack.matches(player.getMainHandItem(), item), "manual recovery differs from automatic " + i);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            check(item.is(Items.SHULKER_BOX), "did not recover container " + i);
            var stacks = item.get(DataComponents.CONTAINER).allItemsCopyStream().toList();
            check(stacks.size() == 9 && stacks.get(0).isEmpty() && stacks.get(2).isEmpty()
                    && stacks.get(3).is(Items.EMERALD) && stacks.get(3).getCount() == 11
                    && BuiltInRegistries.ITEM.getKey(stacks.get(8).getItem()).toString().equals(TOMATO)
                    && stacks.get(8).getCount() == 9, "unrelated items changed");
            var photo = stacks.get(1);
            check(photo.is(InitItems.PHOTO) && !converted(photo) && photo.get(InitDataComponent.MAID_INFO)
                    .copyTag().read("UUID", UUIDUtil.CODEC).filter(id(74 + i)::equals).isPresent(), "lost inner maid " + i);
        }
        open(owner(level), barrel);
        for (int i = 0; i < 5; i++) {
            check((MaidArchive.get(level).find(id(74 + i)) != null) == (i < 4), "wrong first batch " + i);
        }
        check(!converted(barrel.getItem(nextSlot(4)).get(DataComponents.CONTAINER).allItemsCopyStream()
                .toList().get(1)), "prematurely changed offhand archive");
        open(owner(level), barrel);
        for (int i = 0; i < 5; i++) {
            check(MaidArchive.get(level).find(id(74 + i)) != null, "inner maid missing after encounter");
        }
        System.out.println("TLM_PROBE CHECK recovered 5 carrier containers automatically + manually, preserved 7 neighbors, exact slots 1=photo 3=11 emeralds 8=9 tomatoes");
    }
}
