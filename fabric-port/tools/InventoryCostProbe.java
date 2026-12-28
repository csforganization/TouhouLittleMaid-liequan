package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.commands.Commands;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import java.util.Collections;
import java.util.function.Supplier;

/** Slot count, exact NBT, nested rollback and allocation on a real server thread. */
public final class InventoryCostProbe implements DedicatedServerModInitializer {
    private static volatile Object sink;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((d, registry, selection) -> d.register(Commands.literal("tlm_inventory_cost")
                .requires(src -> src.getEntity() == null).executes(ctx -> {
                    try {
                        checkInventory(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS inventory costs");
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    } finally {
                        sink = null;
                    }
                    return 1;
                })));
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }

    private static final class Bag extends ItemStacksResourceHandler {
        int changes;
        int original;

        Bag(int size) {
            super(size);
        }

        void resize(int size) {
            setStacks(NonNullList.withSize(size, ItemStack.EMPTY));
        }

        @Override
        protected void onContentsChanged(int index, ItemStack previousContents) {
            ++changes;
            original += previousContents.getCount();
        }
    }

    private static void transactions() {
        var bag = new Bag(0);
        var ore = ItemVariant.of(new ItemStack(Items.RAW_IRON));
        for (int size : new int[]{144, 1, 3, 36, 144}) {
            bag.resize(size);
            int last = size - 1;
            bag.changes = bag.original = 0;
            try (var tx = Transaction.openOuter()) {
                try (var child = Transaction.openNested(tx)) {
                    check(bag.insert(last, ore, 64, child) == 64, "first use in nested journal");
                    child.commit();
                }
                check(bag.getAmountAsLong(last) == 64, "missing child commit");
                try (var child = Transaction.openNested(tx)) {
                    check(bag.extract(last, ore, 9, child) == 9, "nested extraction");
                }
                check(bag.getAmountAsLong(last) == 64, "child rollback");
            }
            check(bag.changes == 0 && bag.getAmountAsLong(last) == 0, "outer rollback");
            try (var tx = Transaction.openOuter()) {
                check(bag.insert(last, ore, 9, tx) == 9 && bag.extract(last, ore, 5, tx) == 5, "repeat slot");
                if (last != 0) check(bag.insert(0, ore, 2, tx) == 2, "first slot");
                tx.commit();
            }
            check(bag.changes == (size == 1 ? 1 : 2) && bag.original == 0 && bag.getAmountAsLong(last) == 4, "callbacks");
            try (var tx = Transaction.openOuter()) {
                check(bag.extract(last, ore, 8, tx) == 4, "remove stack");
                tx.commit();
            }
            check(bag.original == 4 && bag.getAmountAsLong(last) == 0, "stale journal");
        }
    }

    private static void measure(String kind, int count, Supplier<?> action) {
        var metrics = new ServerMetrics();
        for (int i = 0; i < count / 4; i++) sink = action.get();
        metrics.start();
        for (int i = 0; i < count; i++) sink = action.get();
        metrics.finish(kind, count);
    }

    private static CompoundTag save(ServerLevel level, ItemStacksResourceHandler bag) {
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        bag.serialize(out);
        return out.buildResult();
    }

    private static void roundTrip(ServerLevel level, ItemStacksResourceHandler bag, String kind, int count) {
        var slots = bag.copyToList();
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        out.store("stacks", ItemStack.OPTIONAL_CODEC.listOf(), slots);
        var expected = out.buildResult();
        var actual = save(level, bag);
        check(expected.equals(actual) && actual.getListOrEmpty("stacks").size() == slots.size(), "different NBT " + kind);
        var restored = new Bag(slots.size());
        var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), actual);
        restored.deserialize(input);
        check(save(level, restored).equals(expected), "slot data changed " + kind);
        measure("save_" + kind, count, () -> save(level, bag));
        measure("read_" + kind, count, () -> {
            restored.deserialize(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), actual));
            return restored;
        });
        check(save(level, restored).equals(expected), "unstable read " + kind);
    }

    private static void checkInventory(ServerLevel level) {
        transactions();
        int chunks = level.getChunkSource().getLoadedChunksCount();
        var maid = new EntityMaid(level);
        var bag = maid.getMaidInv();
        var food = new ItemStack(Items.BREAD, 32);
        food.set(DataComponents.CUSTOM_NAME, Component.literal("named"));
        var nested = new ItemStack(Items.SHULKER_BOX);
        nested.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(Collections.nCopies(27, food)));
        System.out.println("TLM_METRIC inventory slots=" + bag.size());
        roundTrip(level, new Bag(0), "zero", 1000);
        for (int run = 0; run < 3; run++) {
            measure("create_144", 6000, () -> new Bag(144));
            measure("create_maid", 500, () -> new EntityMaid(level));
            var sparse = new Bag(bag.size());
            roundTrip(level, sparse, "empty", 2048);
            ItemsUtil.setStackInSlot(sparse, sparse.size() - 1, food.copy());
            roundTrip(level, sparse, "sparse", 1500);
            ItemsUtil.setStackInSlot(sparse, 4, nested.copy());
            ItemsUtil.setStackInSlot(sparse, 7, new ItemStack(Items.DIAMOND, 7));
            roundTrip(level, sparse, "box", 128);
            for (int i = 0; i < sparse.size(); i++) ItemsUtil.setStackInSlot(sparse, i, food.copy());
            roundTrip(level, sparse, "full", 256);
            for (int i = 0; i < 4; i++) ItemsUtil.setStackInSlot(sparse, i, nested.copy());
            roundTrip(level, sparse, "packed", 96);
            ItemsUtil.setStackInSlot(bag, bag.size() - 1, food.copy());
            measure("save_maid", 500, () -> {
                var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
                maid.saveWithoutId(out);
                return out.buildResult();
            });
        }
        check(chunks == level.getChunkSource().getLoadedChunksCount(), "chunk load");
    }
}
