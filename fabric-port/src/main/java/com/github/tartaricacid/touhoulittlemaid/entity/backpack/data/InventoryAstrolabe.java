package com.github.tartaricacid.touhoulittlemaid.entity.backpack.data;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidRequestItemEvent;
import com.github.tartaricacid.touhoulittlemaid.api.task.IFarmTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.fishing.FishingTypeManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.*;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

public final class InventoryAstrolabe {
    private InventoryAstrolabe() {}

    public static void request(MaidRequestItemEvent event) {
        var maid = event.getMaid();
        if (event.isCanceled() || event.hasRequestedItem() || Transaction.isOpen() || !WorkInventory.active(maid)) return;
        var result = take(maid, event.getItemFilter(), event.getMaxCount() > 0 ? event.getMaxCount() : 1);
        if (!result.isEmpty()) {
            event.setRequestedItem(result);
            event.setCanceled(true);
        }
    }

    /** 规划和配方预览只看第一层，不触发实际调货。 */
    public static void preview(EntityMaid maid, List<ItemStack> inventory) {
        if (!maid.getMaidBauble().containsItem(InitItems.INVENTORY_ASTROLABE)) return;
        var supplies = maid.getBackpackManager().automation().stock.read(maid);
        if (inventory instanceof ArrayList<?> list) list.ensureCapacity(list.size() + supplies.size());
        for (var unit : supplies) {
            var stack = unit.create();
            if (WorkInventory.safe(stack)) inventory.add(stack);
        }
    }

    /** 保留要求实际槽号的旧任务、联动事件的语义。新工作可直接用 WorkInventory 扣料。 */
    public static ItemStack take(EntityMaid maid, Predicate<ItemStack> filter, int amount) {
        return take(maid, null, filter, amount);
    }

    private static ItemStack take(EntityMaid maid, @Nullable Predicate<Item> possible, Predicate<ItemStack> filter, int amount) {
        if (amount <= 0 || Transaction.isOpen() || !WorkInventory.active(maid)) return ItemStack.EMPTY;
        var bag = maid.getAvailableBackpackInv();
        return WorkInventory.findStored(maid, possible, sample -> {
            if (!filter.test(sample)) return false;
            int count = Math.min(amount, sample.getCount());
            var transfer = sample.copyWithCount(count);
            try (var tx = Transaction.openOuter()) {
                if (WorkInventory.withdraw(maid, sample, count, tx) != count
                        || !ItemsUtil.insertItemStacked(bag, transfer, false, tx).isEmpty()) return false;
                tx.commit();
                sample.setCount(count);
                return true;
            }
        });
    }

    private static int demand(EntityMaid maid, ItemStack stack) {
        var work = maid.getTask();
        if (work instanceof TaskHoney && stack.is(Items.GLASS_BOTTLE)) return 1;
        if (work instanceof TaskMilk && stack.is(Items.BUCKET)) return 1;
        if (work instanceof TaskTorch && stack.is(Items.TORCH)) return 1;
        if ((work instanceof TaskBowAttack || work instanceof TaskCrossBowAttack) && stack.is(ItemTags.ARROWS)) return 1;
        return 0;
    }

    static void step(EntityMaid maid, MaidAutomation automation) {
        automation.requestCraft();
        var bag = maid.getAvailableBackpackInv();
        // 烹饪、农场、喂食都直接按需取用。避免预先把每种食材或种子搬出。
        var work = maid.getTask();
        if (!maid.isUsingItem() && maid.getMainHandItem().isEmpty()) {
            Predicate<ItemStack> tool = switch (work) {
                case TaskHoney ignored when !WorkInventory.hasSupply(maid, bag, s -> s.is(Items.GLASS_BOTTLE)) ->
                        s -> s.getItem() instanceof net.minecraft.world.item.ShearsItem
                                || s.is(ConventionalItemTags.SHEAR_TOOLS);
                case TaskShears ignored -> s -> s.getItem() instanceof net.minecraft.world.item.ShearsItem
                        || s.is(ConventionalItemTags.SHEAR_TOOLS);
                case TaskFishing ignored -> FishingTypeManager::isFishingRod;
                case TaskExtinguishing ignored -> s -> s.is(InitItems.EXTINGUISHER);
                case TaskTridentAttack trident -> s -> trident.isWeapon(maid, s);
                case TaskBowAttack bow -> s -> bow.isWeapon(maid, s);
                case TaskCrossBowAttack crossbow -> s -> crossbow.isWeapon(maid, s);
                case TaskDanmakuAttack danmaku -> s -> danmaku.isWeapon(maid, s);
                case TaskAttack attack -> s -> attack.isWeapon(maid, s);
                default -> null;
            };
            if (tool != null) {
                var held = WorkInventory.extract(maid, bag, tool, 1, null);
                if (!held.isEmpty()) maid.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, held);
            }
        }
        if (work instanceof TaskCooking || work instanceof IFarmTask || work instanceof TaskFeedOwner
                || automation.stock.read(maid).isEmpty()) return;
        Predicate<Item> possible = switch (work) {
            case TaskCollectLiquid ignored -> null; // 对准液源时直接取一只到主手。
            case TaskMilk ignored -> item -> item == Items.BUCKET;
            case TaskTorch ignored -> item -> item == Items.TORCH;
            case TaskHoney ignored -> item -> item == Items.GLASS_BOTTLE;
            case TaskBowAttack ignored -> item -> item.builtInRegistryHolder().is(ItemTags.ARROWS);
            case TaskCrossBowAttack ignored -> item -> item.builtInRegistryHolder().is(ItemTags.ARROWS);
            default -> null;
        };
        if (possible != null) {
            var supplied = take(maid, possible, stack -> demand(maid, stack) > MaidAutomation.available(maid, stack), 1);
            if (!supplied.isEmpty()) {
                automation.pickedUp(supplied);
                return;
            }
        }
        // 相邻同类源槽共享相同的保留量和目标容器。上一次没空间时无需再次试装。
        ItemVariant previous = null;
        for (int j = 0; j < bag.size(); j++) {
            if (bag.getAmountAsInt(j) == 0) continue;
            var variant = bag.getResource(j);
            if (variant.equals(previous)) continue;
            previous = variant;
            var stack = ItemUtil.getStack(bag, j);
            if (!WorkInventory.safe(stack) || !automation.stock.contains(maid, stack)) continue;
            int reserve = Math.max(demand(maid, stack), automation.templateDemand(stack));
            int amount = Math.min(stack.getCount(), MaidAutomation.available(maid, stack) - reserve);
            if (amount <= 0) continue;
            for (int i = 0; i < bag.size(); i++) {
                if (j == i || bag.getAmountAsInt(i) != 1) continue;
                var carrier = ItemUtil.getStack(bag, i);
                if (!WorkInventory.carrier(carrier) || !WorkInventory.contains(carrier, stack)) continue;
                var updated = carrier.copy();
                int moved = WorkInventory.insert(updated, stack.copyWithCount(amount));
                if (moved == 0) continue;
                try (var tx = Transaction.openOuter()) {
                    if (bag.extract(j, ItemVariant.of(stack), moved, tx) == moved
                            && WorkInventory.replace(maid, i, carrier, updated, tx)) {
                        tx.commit();
                        return;
                    }
                }
            }
        }
    }
}
