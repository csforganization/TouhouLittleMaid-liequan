package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkGrip;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.MillstoneBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.crafting.recipe.MillstoneRecipe;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

/** 森罗石磨只接受一次投料，投料后由动物带动整批加工。每个工单仍只占一个原料槽。 */
final class MillstoneWork {
    static final int LIMIT = MillstoneBlockEntity.MAX_INPUT_COUNT;

    private MillstoneWork() {}

    static boolean intact(BlockEntity block, ItemStack input) {
        return block instanceof MillstoneBlockEntity mill
                && (mill.getInput().isEmpty() || ItemStack.matches(mill.getInput(), input));
    }

    static Kitchen.Action feed(ServerLevel level, EntityMaid maid, MillstoneBlockEntity mill, Kitchen.Dish dish,
                               ItemStack planned) {
        var part = KitchenRoute.visiblePart(maid, maid.getEyePosition(), mill.getBlockPos());
        if (part == null) return ABORT;
        var holder = level.getServer().getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, dish.id())).orElse(null);
        if (holder == null || !(holder.value() instanceof MillstoneRecipe recipe)) return ABORT;
        // 包括可能出现的副产物。只在即将投料时试装，不替石磨抽取随机结果。
        var products = new ArrayList<ItemStack>(recipe.results().size());
        for (var result : recipe.results()) {
            if (!result.isEmpty() && result.chance() > 0) products.add(result.stack().create());
        }
        if (products.isEmpty()) return ABORT;
        CookingItems.compact(products);
        int count = Math.min(planned.getCount(), LIMIT);
        var outputs = mill.getOutputs();
        int slotLimit = Integer.MAX_VALUE;
        for (int i = 0; i < outputs.getSlots(); i++) slotLimit = Math.min(slotLimit, outputs.getSlotLimit(i));
        if (slotLimit <= 0) return FULL;
        while (count > 0) {
            int slots = 0;
            for (var product : products) {
                slots += Math.ceilDiv(product.getCount() * count, Math.min(slotLimit, product.getMaxStackSize()));
            }
            if (slots <= outputs.getSlots()) break;
            count--;
        }
        var inventory = maid.getAvailableInv(false);
        while (count > 0) {
            try (var take = Transaction.openOuter()) {
                if (WorkInventory.exact(maid, inventory, planned, count, take).isEmpty()) return WAIT;
                int fits = capacity(maid, products, count, take);
                if (fits < count) {
                    count = fits;
                    continue;
                }
                // 只试装。回滚后按能容纳的份数重新拿出实物，石磨能直接看到这一叠主手装备。
            }
            if (!WorkGrip.draw(maid, planned, count)) return WAIT;
            var held = maid.equippedMainHand();
            var left = held;
            try {
                left = MaidInteraction.use(maid, part, held, false);
                WorkHand.swing(maid, InteractionHand.MAIN_HAND);
            } finally {
                WorkGrip.afterUse(maid, held, left);
                WorkGrip.release(maid);
            }
            var actual = mill.getInput();
            if (actual.isEmpty() || actual.getCount() > count || !CookingItems.same(planned, actual)) return ABORT;
            planned.setCount(actual.getCount());
            return ADDED;
        }
        return FULL;
    }

    /** 试装时计入取料腾出的格子。单产物直接算出可装份数，多产物共用空间时缩量复核。 */
    private static int capacity(EntityMaid maid, List<ItemStack> products, int count, Transaction take) {
        var inventory = maid.getAvailableInv(false);
        try (var test = Transaction.openNested(take)) {
            for (var product : products) {
                int total = product.getCount() * count;
                for (int packed = 0; packed < total;) {
                    int size = Math.min(product.getMaxStackSize(), total - packed);
                    var rest = WorkInventory.store(maid, inventory, product.copyWithCount(size), false, test);
                    packed += size - rest.getCount();
                    if (!rest.isEmpty()) return products.size() == 1 ? packed / product.getCount() : count - 1;
                }
            }
            return count;
        }
    }

    static Kitchen.Action collect(ServerLevel level, EntityMaid maid, MillstoneBlockEntity mill, Kitchen.Dish dish) {
        if (!mill.getInput().isEmpty()) return WAIT;
        // 石磨会自行吐出成品，可能早于女仆下次检查。只回收本工单实际产生的掉落。
        if (mill.isOutputEmpty()) return CookingWork.collect(level, maid, mill, dish);
        var outputs = mill.getOutputs();
        for (int i = 0; i < outputs.getSlots(); i++) {
            var stack = outputs.getStackInSlot(i);
            if (stack.isEmpty()) continue;
            if (!WorkInventory.store(maid, maid.getAvailableInv(false), stack, true, null).isEmpty()) return FULL;
            var output = outputs.extractItem(i, stack.getCount(), false);
            if (output.isEmpty()) return WAIT;
            try (var hand = WorkHand.hold(maid, output)) {
                WorkInventory.give(maid, output);
                mill.setChanged();
                hand.swing();
            }
            if (!mill.isOutputEmpty()) return PROGRESS;
        }
        return DONE;
    }
}
