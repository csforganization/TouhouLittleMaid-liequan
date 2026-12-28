package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkGrip;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFishing;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Real equipment transfers, persistent carriers and death while a cook has a tool drawn. */
public final class WorkGripProbe implements DedicatedServerModInitializer {
    private static final AABB AREA = new AABB(0, 76, 0, 16, 88, 16);

    @Override
    public void onInitializeServer() {
        for (String name : List.of("begin", "restart")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_grip_" + name).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            if (name.equals("begin")) test(level);
                            else restart(level);
                            check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "unwanted drops");
                            System.out.println("TLM_PROBE PASS grip " + name);
                        } catch (Throwable problem) {
                            problem.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + problem);
                        }
                        return 1;
                    })));
        }
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static ItemStack tool(int wear) {
        var stack = new ItemStack(Items.IRON_AXE);
        stack.setDamageValue(wear);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("One borrowed tool"));
        return stack;
    }

    private static EntityMaid setup(ServerLevel level) {
        var maid = new EntityMaid(level);
        maid.setOwnerReference(EntityReference.of(new UUID(174, 9762)));
        maid.setTame(true, false);
        maid.setNoAi(true);
        maid.snapTo(7.5, 80, 7.5, 0, 0);
        maid.setTask(new TaskCooking());
        maid.getTaskManager().cooking();
        maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COMPASS));
        maid.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        ItemsUtil.setStackInSlot(maid.getTaskInv(), 0, new ItemStack(Items.DIAMOND, 3));
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(tool(7), new ItemStack(Items.WHEAT, 16))));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
        check(level.addFreshEntity(maid), "spawn");
        check(WorkGrip.draw(maid, tool(7), 1) && WorkGrip.ready(maid), "equip");
        var held = maid.equippedMainHand();
        check(ItemStack.matches(held, tool(7)), "changed tool");
        held.setDamageValue(8);
        WorkGrip.afterUse(maid, held, held);
        check(WorkGrip.ready(maid), "wear");
        return maid;
    }

    private static int count(List<ItemStack> stacks, Item item) {
        return stacks.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static List<ItemStack> inventory(EntityMaid maid) {
        var stacks = new ArrayList<ItemStack>();
        InventoryAstrolabe.preview(maid, stacks);
        stacks.addAll(maid.getMaidInv().copyToList());
        stacks.addAll(maid.getTaskInv().copyToList());
        stacks.add(maid.equippedMainHand());
        stacks.add(maid.getOffhandItem());
        return stacks;
    }

    private static void verify(List<ItemStack> stacks) {
        check(count(stacks, Items.COMPASS) == 1 && count(stacks, Items.SHIELD) == 1 && count(stacks, Items.DIAMOND) == 3
                && count(stacks, Items.SHULKER_BOX) == 1 && count(stacks, Items.WHEAT) == 16 && count(stacks, Items.IRON_AXE) == 1
                && stacks.stream().anyMatch(s -> ItemStack.matches(s, tool(8))), "lost or doubled stack " + stacks);
    }

    private static void restored(EntityMaid maid) {
        verify(inventory(maid));
        check(maid.equippedMainHand().is(Items.COMPASS) && !maid.getItemManager().holdingWorkItem()
                && maid.getTaskInv().copyToList().stream().skip(1).allMatch(ItemStack::isEmpty), "not stowed");
    }

    private static void test(ServerLevel level) {
        for (var carrier : List.of(InitItems.PHOTO, InitItems.SMART_SLAB_HAS_MAID)) {
            var maid = setup(level);
            var item = new ItemStack(carrier);
            MaidItemStorageHelper.saveMaid(item, maid, tag -> {});
            verify(inventory(maid));
            maid.discard();
            var copy = new EntityMaid(level);
            MaidItemStorageHelper.loadMaid(item, copy, item.get(InitDataComponent.MAID_INFO).copyTag());
            check(copy.getUUID().equals(maid.getUUID()), "changed uuid");
            restored(copy);
        }
        var preview = setup(level);
        try (var tx = Transaction.openOuter()) {
            check(WorkGrip.previewPutAway(preview, tx) && preview.equippedMainHand().is(Items.COMPASS),
                    "preview forgot saved equipment");
        }
        check(WorkGrip.ready(preview) && ItemStack.matches(preview.equippedMainHand(), tool(8)), "preview mutated grip");
        verify(inventory(preview));
        preview.discard();
        var edited = setup(level);
        edited.guiOpening = true;
        var taken = edited.equippedMainHand();
        edited.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD, 3));
        edited.setTask(new TaskFishing());
        edited.guiOpening = false;
        edited.getItemManager().menuClosed();
        var stock = inventory(edited);
        check(edited.equippedMainHand().is(Items.EMERALD) && count(stock, Items.EMERALD) == 3
                && count(stock, Items.IRON_AXE) == 0 && count(stock, Items.COMPASS) == 1
                && !edited.getItemManager().holdingWorkItem(), "menu overwrote new gear " + stock);
        stock.add(taken);
        verify(stock);
        edited.discard();
        var grave = setup(level);
        grave.hurtServer(level, level.damageSources().genericKill(), 1000);
        var stones = level.getEntitiesOfClass(EntityTombstone.class, AREA);
        check(grave.isDeadOrDying() && stones.size() == 1, "tomb count " + stones.size());
        var drops = stones.getFirst().getItems().copyToList();
        var complete = new ArrayList<>(drops);
        for (var drop : drops) if (drop.is(Items.SHULKER_BOX)) {
            for (var stack : drop.get(DataComponents.CONTAINER).nonEmptyItems()) complete.add(stack.create());
        }
        verify(complete);
        var film = drops.stream().filter(s -> s.is(InitItems.FILM)).findFirst().orElseThrow();
        var tag = film.get(InitDataComponent.MAID_INFO).copyTag();
        check(!tag.contains("MaidWorkGrip") && !tag.contains("CookingUtensils"), "film left a stale reference");
        var copy = new EntityMaid(level);
        MaidItemStorageHelper.loadMaid(film, copy, tag);
        check(inventory(copy).stream().allMatch(ItemStack::isEmpty) && !copy.getItemManager().holdingWorkItem(), "duplicate film");
        stones.getFirst().discard();
        grave.discard();
        System.out.println("TLM_PROBE grip photos, slabs, changed hands, tomb and film each conserved one set");

        var crowded = setup(level);
        var items = new ArrayList<ItemStack>();
        items.add(new ItemStack(Items.WHEAT, 16));
        while (items.size() < 27) items.add(new ItemStack(Items.STONE, 64));
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
        ItemsUtil.setStackInSlot(crowded.getMaidInv(), 0, box);
        for (int n = 1; n < crowded.getAvailableBackpackInv().size(); n++) {
            ItemsUtil.setStackInSlot(crowded.getMaidInv(), n, new ItemStack(Items.STONE, 64));
        }
        try (var tx = Transaction.openOuter()) {
            check(!WorkGrip.previewPutAway(crowded, tx), "full preview invented a free hand");
        }
        check(WorkGrip.ready(crowded) && ItemStack.matches(crowded.equippedMainHand(), tool(8)), "preview stranded axe");
        verify(inventory(crowded));
        crowded.setTask(new TaskFishing());
        check(!WorkGrip.release(crowded) && ItemStack.matches(crowded.equippedMainHand(), tool(8)), "no rollback");
        verify(inventory(crowded));
        crowded.setCustomName(Component.literal("full"));
        var ordinary = setup(level);
        ordinary.setCustomName(Component.literal("working"));
    }

    private static void restart(ServerLevel level) {
        var maids = level.getEntitiesOfClass(EntityMaid.class, AREA);
        check(maids.size() == 2, "count " + maids.size());
        for (var maid : maids) {
            if (maid.getName().getString().equals("full")) {
                check(maid.getTask() instanceof TaskFishing && ItemStack.matches(maid.equippedMainHand(), tool(8)),
                        "full slots on load");
                verify(inventory(maid));
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, ItemStack.EMPTY);
                maid.getItemManager().retryPutAway();
            }
            restored(maid);
        }
        System.out.println("TLM_PROBE grip original slots and named worn tool restored after full bag and restart");
    }
}
