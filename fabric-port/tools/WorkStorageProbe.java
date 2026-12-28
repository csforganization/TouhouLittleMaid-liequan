package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.commands.Commands;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;

import java.util.List;
import java.util.Random;

public final class WorkStorageProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (var stage : List.of("check", "control")) {
                dispatcher.register(Commands.literal("tlm_storage_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel(), stage.equals("check"));
                        System.out.println("TLM_PROBE PASS storage " + stage);
                    } catch (Throwable ex) {
                        ex.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + ex);
                    }
                    return 1;
                }));
            }
        });
    }

    private static void require(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static final class Bag extends ItemStacksResourceHandler {
        private Bag() {
            super(1);
        }

        boolean drained() {
            return stacks.get(0) == ItemStack.EMPTY;
        }
    }

    private static ItemStack box(List<ItemStack> slots) {
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CUSTOM_NAME, Component.literal("pantry"));
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(slots));
        return box;
    }

    private static boolean release(ItemStack box) {
        var bag = new Bag();
        var resource = ItemVariant.of(box);
        bag.set(0, resource, 1);
        try (var tx = Transaction.openOuter()) {
            require(bag.extract(0, resource, 1, tx) == 1 && bag.getResource(0).isBlank(), "empty in transaction");
        }
        require(ItemStack.matches(ItemUtil.getStack(bag, 0), box), "lost components after rollback");
        try (var tx = Transaction.openOuter()) {
            require(bag.extract(0, resource, 1, tx) == 1, "remove container");
            tx.commit();
        }
        boolean canonical = bag.drained();
        require(bag.getAmountAsInt(0) == 0 && bag.getResource(0).isBlank(), "occupied after extraction");
        var plain = new ItemStack(Items.GLASS_BOTTLE, 2);
        try (var tx = Transaction.openOuter()) {
            require(bag.insert(0, ItemVariant.of(plain), 2, tx) == 2, "slot reuse");
            tx.commit();
        }
        require(ItemStack.matches(ItemUtil.getStack(bag, 0), plain), "old components on replacement");
        return canonical;
    }

    private static void checkBox(EntityMaid maid, ItemStack expected, String stage) {
        var actual = ItemUtil.getStack(maid.getMaidInv(), 0);
        require(ItemStack.matches(actual, expected), stage + " " + actual);
    }

    private static int add(List<ItemStack> slots, ItemStack item) {
        var left = item.copy();
        for (var slot : slots) {
            if (!ItemStack.isSameItemSameComponents(slot, left)) continue;
            int n = Math.min(left.getCount(), slot.getMaxStackSize() - slot.getCount());
            if (n > 0) {
                slot.grow(n);
                left.shrink(n);
            }
            if (left.isEmpty()) return 0;
        }
        for (int i = 0; i < slots.size() && !left.isEmpty(); i++) {
            if (slots.get(i).isEmpty()) slots.set(i, left.split(left.getMaxStackSize()));
        }
        return left.getCount();
    }

    private static void verifyEdits(EntityMaid maid) {
        var inventory = maid.getAvailableBackpackInv();
        var random = new Random(175);
        var named = new ItemStack(Items.WHEAT);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("reserve"));
        int rollbacks = 0, completed = 0;
        for (int i = 0; i < 512; i++) {
            var slots = NonNullList.withSize(27, ItemStack.EMPTY);
            for (int j = 0; j < slots.size(); j++) {
                slots.set(j, switch (random.nextInt(7)) {
                    case 0 -> named.copyWithCount(random.nextInt(64) + 1);
                    case 1 -> new ItemStack(Items.WHEAT, 63);
                    case 2 -> new ItemStack(Items.WATER_BUCKET);
                    case 3 -> new ItemStack(Items.GLASS_BOTTLE, 16);
                    default -> i % 3 == 0 ? new ItemStack(Items.STONE, 64) : ItemStack.EMPTY;
                });
            }
            if (i % 8 == 0) {
                slots.clear();
                slots.set(26, named.copy());
            }
            var original = box(slots);
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, original);
            int need = i % 8 == 0 ? 1 : random.nextInt(64) + 1;
            int left = need;
            for (var slot : slots) {
                if (!ItemStack.isSameItemSameComponents(slot, named)) continue;
                int taken = Math.min(left, slot.getCount());
                left -= taken;
                slot.shrink(taken);
            }
            try (var tx = Transaction.openOuter()) {
                var got = WorkInventory.exact(maid, inventory, named, need, tx);
                if (left > 0) {
                    require(got.isEmpty(), "partial demand");
                    checkBox(maid, original, "failed extraction");
                    continue;
                }
                require(ItemStack.matches(got, named.copyWithCount(need)), "mixed components");
                var after = box(slots);
                checkBox(maid, after, "wrong source slot");
                var item = switch (i % 4) {
                    case 0 -> new ItemStack(Items.WATER_BUCKET);
                    case 1 -> new ItemStack(Items.WHEAT, 64);
                    case 2 -> named.copyWithCount(56);
                    default -> new ItemStack(Items.GLASS_BOTTLE, 35);
                };
                int rest = add(slots, item);
                var simulated = WorkInventory.storeOverflow(maid, item, true, tx);
                require(simulated.getCount() == rest, "wrong simulated count");
                checkBox(maid, after, "leaked simulation");
                var actual = WorkInventory.storeOverflow(maid, item, false, tx);
                require(actual.getCount() == rest, "incorrect remainder");
                checkBox(maid, box(slots), "drifted destination");
                if ((i & 1) == 0) {
                    tx.commit();
                    completed++;
                } else {
                    rollbacks++;
                }
            }
            checkBox(maid, (i & 1) == 0 ? box(slots) : original, "final box");
        }
        System.out.println("TLM_METRIC storage edits=512 committed=" + completed + " rolledBack=" + rollbacks);
        require(completed > 160 && rollbacks > 160, "coverage");
    }

    private static void verifyBundle(EntityMaid maid) {
        var inv = maid.getAvailableBackpackInv();
        var named = new ItemStack(Items.WHEAT, 4);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("loaf"));
        var entry = ItemStackTemplate.fromNonEmptyStack(named);
        var plain = new ItemStackTemplate(Items.WHEAT, 23);
        var carrot = new ItemStackTemplate(Items.CARROT, 20);
        var original = new ItemStack(Items.BUNDLE);
        original.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(entry, plain, entry.withCount(10), carrot)));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, original);
        for (int pass = 0; pass < 2; pass++) {
            try (var tx = Transaction.openOuter()) {
                require(WorkInventory.exact(maid, inv, named, 15, tx).isEmpty(), "bundle combined names");
                checkBox(maid, original, "failed bundle extraction");
                var six = WorkInventory.exact(maid, inv, named, 6, tx);
                require(ItemStack.matches(six, named.copyWithCount(6)), "bundle partial");
                var after = original.copy();
                after.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(plain, entry.withCount(8), carrot)));
                checkBox(maid, after, "bundle order");
                var fill = new ItemStack(Items.POTATO, 24);
                require(WorkInventory.storeOverflow(maid, fill, true, tx).getCount() == 11, "bundle simulated limit");
                checkBox(maid, after, "bundle simulation");
                require(WorkInventory.storeOverflow(maid, fill, false, tx).getCount() == 11, "bundle weight");
                if (pass == 1) tx.commit();
            }
            if (pass == 0) checkBox(maid, original, "bundle outer rollback");
        }
        var full = ItemUtil.getStack(inv, 0).get(DataComponents.BUNDLE_CONTENTS);
        require(full != null && full.size() == 4 && full.items().getFirst().item().value() == Items.POTATO
                && full.items().getFirst().count() == 13 && full.items().contains(entry.withCount(8)), "bundle commit");
        System.out.println("TLM_METRIC mixed bundle name, order, weight and rollback intact");
    }

    private static void measure(EntityMaid maid, String name, ItemStack carrier) {
        var inventory = maid.getAvailableBackpackInv();
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, carrier);
        var metrics = new ServerMetrics();
        var result = new ItemStack(Items.WATER_BUCKET);
        int n = 2048;
        for (int i = -n; i < n; i++) {
            if (i == 0) metrics.start();
            require(WorkInventory.exchange(maid, inventory, stack -> stack.is(Items.BUCKET), result, true), "simulation");
        }
        metrics.finish(name, n);
        checkBox(maid, carrier, "simulation wrote inventory");
    }

    private static void run(ServerLevel level, boolean strict) {
        int chunks = level.getChunkSource().getLoadedChunksCount();
        var maid = new EntityMaid(level);
        maid.setSchedule(MaidSchedule.ALL);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        require(WorkInventory.active(maid), "astrolabe");
        var sparse = box(List.of(new ItemStack(Items.BUCKET, 16)));
        var slots = NonNullList.withSize(27, ItemStack.EMPTY);
        for (int j = 0; j < 26; j++) {
            var supply = new ItemStack(Items.APPLE, j + 1);
            supply.set(DataComponents.CUSTOM_NAME, Component.literal("food-" + j));
            slots.set(j, supply);
        }
        slots.set(26, new ItemStack(Items.BUCKET));
        var packed = box(slots);
        boolean canonical = release(packed);
        System.out.println("TLM_METRIC emptied slot canonical=" + canonical);
        verifyEdits(maid);
        verifyBundle(maid);
        for (int i = 0; i < 4; i++) {
            measure(maid, "sparse_bucket", sparse);
            measure(maid, "packed_bucket", packed);
        }
        require(!strict || canonical, "zero-count stack retained instead of ItemStack.EMPTY");
        require(chunks == level.getChunkSource().getLoadedChunksCount(), "extra chunks");
    }
}
