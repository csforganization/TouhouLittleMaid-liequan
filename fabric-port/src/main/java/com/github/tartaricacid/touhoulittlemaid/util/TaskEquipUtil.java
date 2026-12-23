package com.github.tartaricacid.touhoulittlemaid.util;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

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
        return slot >= 0 && swapMainHand(maid, backpack, slot);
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
