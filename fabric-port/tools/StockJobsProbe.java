package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.*;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.util.*;

public final class StockJobsProbe implements DedicatedServerModInitializer {
    private final List<EntityMaid> maids = new ArrayList<>();
    private Animal fed;
    private final List<Animal> pets = new ArrayList<>();
    private int chunks;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (var mode : List.of("start", "check", "finish")) {
                dispatcher.register(Commands.literal("tlm_stock_" + mode).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        var level = ctx.getSource().getLevel();
                        if (mode.equals("start")) start(level);
                        else inspect(level, mode.equals("finish"));
                        System.out.println("TLM_PROBE PASS stock " + mode);
                    } catch (Throwable issue) {
                        issue.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + issue);
                    }
                    return 1;
                }));
            }
        });
    }

    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }

    private static BlockPos base(int i) {
        return new BlockPos(8 + 16 * (i % 4), 80, 8 + 16 * (i / 4));
    }

    private static ItemStack box(ItemStack content, boolean full) {
        var stacks = new ArrayList<>(Collections.nCopies(27, ItemStack.EMPTY));
        if (full) stacks.replaceAll(s -> new ItemStack(Items.STONE, 64));
        stacks.set(3, content);
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(stacks));
        return box;
    }

    private static ItemStack bundle(Item item) {
        var stack = new ItemStack(Items.BUNDLE);
        var data = new BundleContents.Mutable(BundleContents.EMPTY);
        check(data.tryInsert(new ItemStack(item)) == 1, "bundle");
        stack.set(DataComponents.BUNDLE_CONTENTS, data.toImmutable());
        return stack;
    }

    private void create(ServerLevel level, IMaidTask task, ItemStack supply, boolean freeHand, boolean star) {
        int i = maids.size();
        var pos = base(i);
        var maid = new EntityMaid(level);
        maid.snapTo(pos.getX() + .5, 80, pos.getZ() + .5, 0, 0);
        maid.setOwnerReference(EntityReference.of(new UUID(1, 171)));
        maid.setTame(true, false);
        maid.setInvulnerable(true);
        maid.setPickup(false);
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(task);
        maid.setHomeTo(pos, 6);
        if (star) ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, supply);
        for (int slot = 1; slot < maid.getAvailableBackpackInv().size(); slot++) {
            ItemsUtil.setStackInSlot(maid.getMaidInv(), slot, new ItemStack(Items.STONE, 64));
        }
        maid.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.STONE, 64));
        if (!freeHand) maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 64));
        check(level.addFreshEntity(maid), "spawn");
        maids.add(maid);
        maid.getRandom().setSeed(1710 + i);
        if (i >= 8) {
            var sword = new ItemStack(Items.IRON_SWORD);
            sword.setDamageValue(37);
            maid.setItemInHand(InteractionHand.MAIN_HAND, sword);
            maid.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(i == 11 ? Items.SHEARS : Items.SHIELD));
        }
        if (task instanceof TaskHoney) {
            level.setBlockAndUpdate(pos.east(), Blocks.BEEHIVE.defaultBlockState().setValue(BeehiveBlock.HONEY_LEVEL, 5));
        } else if (task instanceof TaskExtinguishing) {
            if (i == 14) maid.setRemainingFireTicks(1200);
            if (i == 15) {
                // The worker is inside Home but five blocks upstairs. Both burning
                // pets are beside her and above the usual four-block sensor height.
                maid.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0);
                maid.getSchedulePos().setWorkPos(pos.below(5));
                maid.setHomeTo(pos.below(5), 6);
                check(maid.isWithinHome(), "upstairs is inside Home");
            }
            for (int z : new int[]{-1, 1}) {
                var wolf = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
                wolf.snapTo(pos.getX() + .5, 80, pos.getZ() + .5 + z * .88, 0, 0);
                wolf.setNoAi(true);
                wolf.setInvulnerable(true);
                wolf.setPersistenceRequired();
                wolf.setRemainingFireTicks(1200);
                check(level.addFreshEntity(wolf) && wolf.isOnFire(), "burning wolf");
                if (i == 15) {
                    check(!new AABB(maid.getHomePosition()).inflate(6, 4, 6).intersects(wolf.getBoundingBox()), "Home edge");
                    check(maid.getBoundingBox().inflate(2, 1, 2).intersects(wolf.getBoundingBox()), "spray reach");
                    check(maid.searchDimension().intersects(wolf.getBoundingBox()), "upstairs pet missing from sensor");
                }
                pets.add(wolf);
            }
        } else {
            var animal = (Animal) (task instanceof TaskShears ? EntityTypes.SHEEP : EntityTypes.COW)
                    .create(level, EntitySpawnReason.COMMAND);
            animal.snapTo(pos.getX() + 1.6, 80, pos.getZ() + .5, 0, 0);
            animal.setNoAi(true);
            animal.setPersistenceRequired();
            check(level.addFreshEntity(animal), "animal");
            if (task instanceof TaskFeedAnimal) fed = animal;
        }
    }

    private static List<ItemStack> preview(EntityMaid maid) {
        var result = new ArrayList<ItemStack>();
        InventoryAstrolabe.preview(maid, result);
        return result;
    }

    private static void stockOrder(ServerLevel level) {
        var maid = new EntityMaid(level);
        maid.setSchedule(MaidSchedule.ALL);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        var bag = maid.getAvailableBackpackInv();
        var slots = new ArrayList<>(Collections.nCopies(27, ItemStack.EMPTY));
        var named = new ItemStack(Items.IRON_INGOT, 3);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("reserved"));
        for (int i : new int[]{1, 16}) slots.set(i, named.copy());
        for (int i : new int[]{2, 8, 26}) slots.set(i, new ItemStack(Items.IRON_INGOT, 3));
        for (int i : new int[]{20, 23}) slots.set(i, new ItemStack(Items.STONE, 64));
        var carrier = new ItemStack(Items.SHULKER_BOX);
        carrier.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(slots));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, carrier);
        check(WorkInventory.active(maid), "active stock");
        var full = preview(maid);
        check(full.size() == 7 && count(full, Items.IRON_INGOT) == 15, "all seven stacks");
        var samples = WorkInventory.samples(maid, bag).stream().filter(s -> !s.is(Items.SHULKER_BOX)).toList();
        check(samples.size() == 3 && ItemStack.matches(samples.get(0), named)
                && samples.get(1).is(Items.IRON_INGOT) && !samples.get(1).has(DataComponents.CUSTOM_NAME)
                && samples.get(2).is(Items.STONE), "sample order " + samples);
        samples.getFirst().shrink(1);
        check(ItemStack.matches(WorkInventory.peekStored(maid, null, stack -> true), named), "changed cached template");
        try (var tx = Transaction.openOuter()) {
            var seven = WorkInventory.extract(maid, bag, s -> s.is(Items.IRON_INGOT), 7, tx);
            check(seven.getCount() == 7 && !seven.has(DataComponents.CUSTOM_NAME), "combined different names");
            check(count(preview(maid), Items.IRON_INGOT) == 8, "stale within transaction");
            check(WorkInventory.exact(maid, bag, named, 7, tx).isEmpty(), "not enough matching items");
            check(count(preview(maid), Items.IRON_INGOT) == 8, "partial withdrawal");
        }
        check(count(preview(maid), Items.IRON_INGOT) == 15, "outer rollback");
        check(WorkInventory.exact(maid, bag, named, 6, null).getCount() == 6, "withdraw both stacks");
        check(count(preview(maid), Items.IRON_INGOT) == 9
                && WorkInventory.peekStored(maid, null, s -> s.has(DataComponents.CUSTOM_NAME)).isEmpty(), "stale after commit");

        slots.replaceAll(s -> new ItemStack(Items.STONE, 64));
        slots.set(26, new ItemStack(Items.IRON_INGOT, 63));
        var packed = new ItemStack(Items.SHULKER_BOX);
        packed.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(slots));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, packed);
        var two = new ItemStack(Items.IRON_INGOT, 2);
        check(WorkInventory.storeOverflow(maid, named, false, null).getCount() == 3, "wrong components merged");
        check(WorkInventory.storeOverflow(maid, two, true, null).getCount() == 1
                && count(preview(maid), Items.IRON_INGOT) == 63, "simulation mutated box");
        check(WorkInventory.storeOverflow(maid, two, false, null).getCount() == 1
                && count(preview(maid), Items.IRON_INGOT) == 64, "last slot merge");
        check(WorkInventory.storeOverflow(maid, two, false, null).getCount() == 2, "full box");
        slots.add(new ItemStack(Items.DIAMOND));
        var invalid = new ItemStack(Items.SHULKER_BOX);
        invalid.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(slots));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, invalid);
        check(preview(maid).isEmpty() && WorkInventory.storeOverflow(maid, two, false, null).getCount() == 2
                && ItemStack.matches(maid.getMaidInv().copyToList().getFirst(), invalid), "oversized box altered");
        System.out.println("TLM_PROBE PASS ordered stock, 27th slot, duplicates, names, transactions, oversized box");
    }

    private void start(ServerLevel level) {
        chunks = level.getChunkSource().getLoadedChunksCount();
        stockOrder(level);
        create(level, new TaskHoney(), box(new ItemStack(Items.GLASS_BOTTLE), true), false, true);
        create(level, new TaskHoney(), box(new ItemStack(Items.SHEARS), true), true, true);
        create(level, new TaskMilk(), bundle(Items.BUCKET), false, true);
        create(level, new TaskShears(), box(new ItemStack(Items.SHEARS), false), true, true);
        create(level, new TaskFeedAnimal(), bundle(Items.WHEAT), false, true);
        create(level, new TaskMilk(), new ItemStack(Items.BUCKET), false, false);
        create(level, new TaskHoney(), new ItemStack(Items.GLASS_BOTTLE), false, false);
        create(level, new TaskHoney(), box(new ItemStack(Items.GLASS_BOTTLE, 2), true), false, true);
        create(level, new TaskShears(), box(new ItemStack(Items.SHEARS), false), false, true);
        var worn = new ItemStack(Items.SHEARS);
        worn.setDamageValue(worn.getMaxDamage() - 1);
        create(level, new TaskShears(), box(worn, false), false, true);
        create(level, new TaskHoney(), box(new ItemStack(Items.SHEARS), false), false, true);
        create(level, new TaskHoney(), box(ItemStack.EMPTY, false), false, true);
        create(level, new TaskHoney(), box(new ItemStack(Items.SHEARS), true), false, true);
        create(level, new TaskHoney(), new ItemStack(Items.SHEARS), false, false);
        ItemsUtil.setStackInSlot(maids.getLast().getMaidInv(), 1, ItemStack.EMPTY);
        create(level, new TaskExtinguishing(), box(new ItemStack(InitItems.EXTINGUISHER), true), false, true);
        create(level, new TaskExtinguishing(), new ItemStack(InitItems.EXTINGUISHER), false, false);
        var worker = maids.getFirst();
        worker.guiOpening = true;
        for (var task : List.of(new TaskHoney(), new TaskMilk(), new TaskTorch())) {
            check(task.getConditionDescription(worker).getFirst().getSecond().test(worker) == (task instanceof TaskHoney), "preview");
        }
        check(WorkInventory.extract(worker, worker.getAvailableInv(false), s -> s.is(Items.GLASS_BOTTLE), 1, null).isEmpty(),
                "opened UI withdrew bottle");
        worker.guiOpening = false;
    }

    private static int count(List<ItemStack> stock, Item item) {
        return stock.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private void inspect(ServerLevel level, boolean finished) {
        var failed = new ArrayList<Integer>();
        for (int i = 0; i < maids.size(); i++) {
            var maid = maids.get(i);
            var stock = new ArrayList<>(maid.getMaidInv().copyToList());
            InventoryAstrolabe.preview(maid, stock);
            stock.removeIf(s -> s.isEmpty() || s.is(Items.STONE) || s.is(Items.SHULKER_BOX) || s.is(Items.BUNDLE));
            System.out.println("TLM_PROBE stock " + i + " " + stock + " hand=" + maid.getMainHandItem());
            boolean ok = switch (i) {
                case 0, 6 -> count(stock, Items.HONEY_BOTTLE) == 1 && count(stock, Items.GLASS_BOTTLE) == 0;
                case 1 -> count(stock, Items.HONEYCOMB) == 3 && maid.getMainHandItem().is(Items.SHEARS)
                        && count(stock, Items.SHEARS) == 0 && maid.getMainHandItem().getDamageValue() == 1;
                case 2, 5 -> count(stock, Items.MILK_BUCKET) == 1 && count(stock, Items.BUCKET) == 0;
                case 3 -> stock.stream().anyMatch(s -> s.is(net.minecraft.tags.ItemTags.WOOL)) && maid.getMainHandItem().getDamageValue() == 1;
                case 4 -> (finished || fed.isInLove()) && count(stock, Items.WHEAT) == 0;
                case 8, 9 -> stock.stream().anyMatch(s -> s.is(net.minecraft.tags.ItemTags.WOOL))
                        && count(stock, Items.SHEARS) == (i == 8 ? 1 : 0)
                        && (i == 9 || stock.stream().anyMatch(s -> s.is(Items.SHEARS) && s.getDamageValue() == 1));
                case 10, 13 -> count(stock, Items.HONEYCOMB) == 3 && count(stock, Items.SHEARS) == 1
                        && stock.stream().anyMatch(s -> s.is(Items.SHEARS) && s.getDamageValue() == 1);
                case 11 -> count(stock, Items.HONEYCOMB) == 3 && maid.getOffhandItem().getDamageValue() == 1;
                case 12 -> count(stock, Items.HONEYCOMB) == 0 && count(stock, Items.SHEARS) == 1
                        && stock.stream().anyMatch(s -> s.is(Items.SHEARS) && s.getDamageValue() == 0);
                case 14, 15 -> !maid.isOnFire() && count(stock, InitItems.EXTINGUISHER) == 1
                        && stock.stream().anyMatch(s -> s.is(InitItems.EXTINGUISHER) && s.getDamageValue() == 1);
                default -> count(stock, Items.HONEY_BOTTLE) == (finished ? 1 : 0)
                        && count(stock, Items.GLASS_BOTTLE) == (finished ? 1 : 2);
            };
            if (i >= 8) {
                ok &= maid.getMainHandItem().is(Items.IRON_SWORD) && maid.getMainHandItem().getDamageValue() == 37
                        && maid.getOffhandItem().is(i == 11 ? Items.SHEARS : Items.SHIELD)
                        && maid.getMainHandItem() == maid.equippedMainHand();
            }
            if (!ok) {
                failed.add(i);
                System.out.println("TLM_PROBE failed " + i + " " + maid.getTask().getUid() + " " + maid.getScheduleDetail()
                        + " " + maid.position() + " star=" + WorkInventory.active(maid));
            }
            if (maid.getTask() instanceof TaskHoney) {
                int honey = level.getBlockState(base(i).east()).getValue(BeehiveBlock.HONEY_LEVEL);
                if (honey != (i == 12 || i == 7 && !finished ? 5 : 0)) failed.add(i);
            }
        }
        check(failed.isEmpty(), "stock " + failed);
        check(pets.size() == 4 && pets.stream().allMatch(wolf -> wolf.isAlive() && !wolf.isOnFire()), "extinguished pets");
        if (!finished) ItemsUtil.setStackInSlot(maids.get(7).getMaidInv(), 1, ItemStack.EMPTY);
        check(level.getEntitiesOfClass(ItemEntity.class, new AABB(0, 78, 0, 64, 86, 64)).isEmpty(), "drops");
        check(chunks == level.getChunkSource().getLoadedChunksCount(), "chunk delta");
    }
}
