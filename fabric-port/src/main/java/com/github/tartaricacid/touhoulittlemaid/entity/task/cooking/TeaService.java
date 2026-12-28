package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.TeapotBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.crafting.serializer.TeapotRecipeSerializer;
import com.github.ysbbbbbb.kaleidoscopecookery.init.ModItems;
import com.github.ysbbbbbb.kaleidoscopecookery.item.TeapotItem;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

final class TeaService {
    private TeaService() {}

    static Kitchen.Action brew(ServerLevel level, TeapotBlockEntity pot, EntityMaid maid,
                               Kitchen.Dish dish, ItemStack input, int added) {
        var pos = pot.getBlockPos();
        if (pot.getStatus() == 0 && added == 0) {
            if (!pot.getInput().isEmpty() || !pot.hasHeatSource(level)) return ABORT;
            if (pot.getTeaFluidId().equals(TeapotRecipeSerializer.EMPTY_TEA_FLUID)) {
                if (!Kitchen.use(maid, pos, dish.base(), 1)) return WAIT;
                return pot.getTeaFluidId().equals(TeapotRecipeSerializer.EMPTY_TEA_FLUID) ? ABORT : PROGRESS;
            }
            if (!Kitchen.use(maid, pos, stack -> CookingItems.same(stack, input), 1)) return WAIT;
            return CookingItems.same(pot.getInput(), input) ? ADDED : ABORT;
        }
        if (added == 0) return ABORT;
        if (pot.getStatus() != 2) return WAIT;
        var tea = pot.getResult();
        if (tea.isEmpty() || !tea.is(dish.result().getItem()) || tea.getCount() > dish.vessels()) return ABORT;
        if (tea.getCount() == 1) return finish(level, pot, maid, dish, tea);

        // 一次拿一只空杯。余茶始终留在壶的实际结果槽，换班、重载、重启后不依赖女仆的计数。
        // 森罗取壶会拆掉方块，只有最后一次才需要这一步。结果若改为只读副本则不动库存。
        if (tea != pot.getResult()) return ABORT;
        var inv = maid.getAvailableInv(false);
        var cup = WorkInventory.peek(maid, inv, dish.carrier());
        if (cup.isEmpty()) return NO_VESSEL;
        try (var tx = Transaction.openOuter()) {
            var held = WorkInventory.exact(maid, inv, cup, 1, tx);
            if (held.isEmpty()) return NO_VESSEL;
            try (var hand = WorkHand.hold(maid, held)) {
                if (!WorkInventory.store(maid, inv, tea.copyWithCount(1), false, tx).isEmpty()) return FULL;
                tea.shrink(1);
                tx.commit();
                pot.refresh();
                hand.swing();
            }
        }
        return SERVED;
    }

    private static Kitchen.Action finish(ServerLevel level, TeapotBlockEntity pot, EntityMaid maid,
                                         Kitchen.Dish dish, ItemStack tea) {
        var space = CookingItems.checkSpace(maid, tea, dish.carrier(), 1);
        if (space != DONE) return space;
        var pos = pot.getBlockPos();
        var cup = CookingItems.take(maid, dish.carrier(), 1);
        if (cup.isEmpty()) return NO_VESSEL;
        try {
            var remaining = MaidInteraction.perform(maid, pos, ItemStack.EMPTY, true, player -> {
                if (!pot.takeTeapot(level, player)) return;
                var held = player.getMainHandItem();
                if (!held.is(ModItems.TEAPOT) || !(held.getItem() instanceof TeapotItem kettle)) return;
                try (var hand = WorkHand.hold(maid, held)) {
                    var drink = TeapotItem.getPourOut(held, level);
                    if (drink.getCount() == 1 && drink.is(dish.result().getItem())) {
                        TeapotItem.pourOut(held, level);
                        cup.shrink(1);
                        WorkInventory.give(maid, drink);
                        hand.swing();
                    }
                    if (level.isEmptyBlock(pos)) {
                        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
                        kettle.place(new BlockPlaceContext(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)));
                    }
                }
            });
            if (!remaining.isEmpty()) WorkInventory.give(maid, remaining);
            return cup.isEmpty() ? DONE : ABORT;
        } finally {
            if (!cup.isEmpty()) WorkInventory.give(maid, cup);
        }
    }
}
