package com.github.tartaricacid.touhoulittlemaid.util;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

public final class TaskEquipUtil {
    private TaskEquipUtil() {
    }

    /**
     * 尝试将背包中满足条件的物品放入主手。
     * 若当前主手已满足条件，直接返回 true。
     */
    public static boolean tryEquipFromBackpack(EntityMaid maid, Predicate<ItemStack> predicate) {
        if (predicate.test(maid.getMainHandItem())) {
            return true;
        }
        var backpack = maid.getAvailableBackpackInv();
        int slot = ItemsUtil.findStackSlot(backpack, predicate);
        return slot >= 0 ? swapMainHand(maid, backpack, slot) : equipStored(maid, predicate);
    }

    private static boolean equipStored(EntityMaid maid, Predicate<ItemStack> predicate) {
        if (!WorkInventory.active(maid) || maid.isUsingItem()) return false;
        var inv = maid.getAvailableBackpackInv();
        ItemStack next;
        try (var tx = Transaction.openOuter()) {
            next = WorkInventory.extract(maid, inv, predicate, 1, tx);
            if (next.isEmpty() || !WorkInventory.store(maid, inv, maid.getMainHandItem(), false, tx).isEmpty()) return false;
            tx.commit();
        }
        maid.setItemInHand(InteractionHand.MAIN_HAND, next);
        return true;
    }

    public static boolean shears(ItemStack stack) {
        return stack.getItem() instanceof ShearsItem || stack.is(ConventionalItemTags.SHEAR_TOOLS);
    }

    /** 用原手的工具，或临时从随身背包、库存星盘借出一件。只有成功的动作才耗一次耐久。 */
    public static boolean useTool(EntityMaid maid, Predicate<ItemStack> accepts, Predicate<ItemStack> use) {
        if (WorkHand.busy(maid)) return false;
        try (var tool = take(maid, accepts, true)) {
            if (tool.stack.isEmpty() || !use.test(tool.stack)) return false;
            tool.swing();
            return true;
        }
    }

    /** 清雪、收瓜等工作可以徒手完成。先还借用的工具，再按实际工具和原来的方块计算掉落。 */
    public static void harvestBlock(EntityMaid maid, BlockPos pos, BlockState state,
                                    @Nullable Predicate<ItemStack> accepts, boolean dropsWithoutTool) {
        var level = maid.level();
        if (WorkHand.busy(maid) || !level.isLoaded(pos) || level.getBlockState(pos) != state) return;
        var blockEntity = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
        ItemStack used;
        try (var tool = take(maid, accepts, false)) {
            if (level.getBlockState(pos) != state || !maid.destroyBlock(pos, false)) return;
            // 最后一点耐久也要按工具破损前的附魔结算。
            used = tool.stack.copy();
            tool.swing();
        }
        if (dropsWithoutTool || !used.isEmpty()) maid.dropResourcesToMaidInv(state, level, pos, blockEntity, used);
    }

    private static Tool take(EntityMaid maid, @Nullable Predicate<ItemStack> accepts, boolean keepEquipped) {
        ItemStack stack = ItemStack.EMPTY;
        if (accepts != null) {
            if (accepts.test(maid.getMainHandItem())) {
                return new Tool(maid, InteractionHand.MAIN_HAND, maid.getMainHandItem(), null);
            }
            if (accepts.test(maid.getOffhandItem())) {
                return new Tool(maid, InteractionHand.OFF_HAND, maid.getOffhandItem(), null);
            }
            stack = WorkInventory.extract(maid, maid.getAvailableBackpackInv(), accepts, 1, null);
            // 首次动作可能早于星盘自动装备。不要让羊毛或蜜脾抢占空的工具位。
            if (keepEquipped && !stack.isEmpty() && maid.getMainHandItem().isEmpty() && WorkInventory.active(maid)) {
                maid.setItemInHand(InteractionHand.MAIN_HAND, stack);
                return new Tool(maid, InteractionHand.MAIN_HAND, maid.getMainHandItem(), null);
            }
        }
        return new Tool(maid, InteractionHand.MAIN_HAND, stack, WorkHand.hold(maid, stack));
    }

    private record Tool(EntityMaid maid, InteractionHand arm, ItemStack stack, @Nullable WorkHand temporary) implements AutoCloseable {
        void swing() {
            if (temporary != null) temporary.show();
            WorkHand.swing(maid, arm);
            if (!stack.isEmpty()) {
                stack.hurtAndBreak(1, maid, arm == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
            }
        }

        @Override
        public void close() {
            if (temporary == null) return;
            temporary.close();
            if (!stack.isEmpty()) WorkInventory.give(maid, stack);
        }
    }

    /** 工作工具先找随身背包，再从星盘中取。 */
    public static boolean tryEquipCarried(EntityMaid maid, Predicate<ItemStack> predicate) {
        var backpack = maid.getAvailableBackpackInv();
        for (int slot = 0; slot < backpack.size(); slot++) {
            if (predicate.test(ItemUtil.getStack(backpack, slot))) return swapMainHand(maid, backpack, slot);
        }
        return equipStored(maid, predicate);
    }

    /**
     * 将主手物品放回背包的第一个空槽位。
     *
     * @return 若成功移动物品进背包返回 true
     */
    public static boolean putMainHandBack(EntityMaid maid) {
        if (maid.getMainHandItem().isEmpty()) {
            return false;
        }
        var backpack = maid.getAvailableBackpackInv();
        for (int i = 0; i < backpack.size(); i++) {
            if (backpack.getAmountAsInt(i) == 0) {
                return swapMainHand(maid, backpack, i);
            }
        }
        return false;
    }

    private static boolean swapMainHand(EntityMaid maid, ResourceHandler<ItemVariant> backpack, int slot) {
        // 背包可能拒收主手物品（例如潜影盒）。取出工具与整栈回存必须一起成功。
        ItemStack output;
        try (Transaction tx = Transaction.openOuter()) {
            int count = backpack.getAmountAsInt(slot);
            output = ItemsUtil.extractItem(backpack, slot, count, false, tx);
            if (output.getCount() != count || !ItemUtil.insertItemReturnRemaining(
                    backpack, slot, maid.getMainHandItem(), false, tx).isEmpty()) {
                return false;
            }
            tx.commit();
        }
        maid.setItemInHand(InteractionHand.MAIN_HAND, output);
        return true;
    }
}
