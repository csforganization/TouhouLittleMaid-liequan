package com.github.tartaricacid.touhoulittlemaid.item.bauble;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.bauble.IMaidBauble;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidWirelessIOEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.inventory.handler.WirelessIOItemHandler;
import com.github.tartaricacid.touhoulittlemaid.item.ItemWirelessIO;
import com.github.tartaricacid.touhoulittlemaid.item.WirelessBinding;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.network.message.TeleportItemParticlePackage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageUtil;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.storage.base.CombinedSlottedStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.base.SingleSlotStorage;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

public class WirelessIOBauble implements IMaidBauble {
    @Override
    public void onTick(EntityMaid maid, ItemStack baubleItem) {
        if (maid.level.isClientSide() || maid.tickCount % 100 != 0 || maid.guiOpening) {
            return;
        }

        var owner = maid.getOwnerReference();
        if (owner == null) {
            return;
        }
        BlockPos pos = WirelessBinding.resolve(baubleItem, maid.level, owner.getUUID());
        if (pos == null) {
            return;
        }
        float maxDistance = maid.getHomeRadius();
        if (maid.distanceToSqr(Vec3.atCenterOf(pos)) > maxDistance * maxDistance) {
            return;
        }
        var chestInv = WirelessBinding.storage(maid.level, pos, baubleItem, null);
        if (chestInv == null) {
            return;
        }

        var maidInv = maid.getAvailableInv(false);
        var filterList = WirelessIOItemHandler.fromStack(baubleItem);
        List<Boolean> slotConfig = ItemWirelessIO.copySlotConfig(baubleItem);
        // 主副手固定存于配置末尾，实际位置随背包大小变化。只重排本次事件的副本。
        slotConfig.set(maidInv.size() - 2, slotConfig.get(slotConfig.size() - 2));
        slotConfig.set(maidInv.size() - 1, slotConfig.getLast());
        boolean isBlacklist = ItemWirelessIO.isBlacklist(baubleItem);

        if (ItemWirelessIO.isMaidToChest(baubleItem)) {
            var event = new MaidWirelessIOEvent.MaidToChest(
                    maid, maidInv, chestInv, filterList, isBlacklist, slotConfig
            );
            MaidWirelessIOEvent.MAID_TO_CHEST.invoker().post(event);
            transfer(event, pos);
        } else {
            var event = new MaidWirelessIOEvent.ChestToMaid(
                    maid, maidInv, chestInv, filterList, isBlacklist, slotConfig
            );
            MaidWirelessIOEvent.CHEST_TO_MAID.invoker().post(event);
            transfer(event, pos);
        }

        if (maid.getOwner() instanceof ServerPlayer serverPlayer) {
            InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.USE_WIRELESS_IO);
        }
    }

    private static boolean allowMove(ItemStack stack, boolean isBlacklist, ResourceHandler<ItemVariant> filterList) {
        for (int i = 0; i < filterList.size(); i++) {
            ItemStack filterStack = ItemUtil.getStack(filterList, i);
            if (ItemStack.isSameItem(stack, filterStack)) {
                return !isBlacklist;
            }
        }
        return isBlacklist;
    }

    private static void transfer(MaidWirelessIOEvent event, BlockPos chestPos) {
        if (event.isCanceled()) {
            return;
        }
        // 在事件返回后选取可用槽，两个方向共享同一套禁用规则和先堆叠后填空的顺序。
        var slots = new ArrayList<SingleSlotStorage<ItemVariant>>();
        for (int i = 0; i < event.getMaidInv().size(); i++) {
            if (i < event.getSlotConfig().size() && !event.getSlotConfig().get(i)) {
                slots.add(event.getMaidInv().getSlot(i));
            }
        }
        var maidSlots = new CombinedSlottedStorage<>(slots);
        boolean chestToMaid = event instanceof MaidWirelessIOEvent.ChestToMaid;
        Storage<ItemVariant> source = chestToMaid ? event.getChestInv() : maidSlots;
        Storage<ItemVariant> target = chestToMaid ? maidSlots : event.getChestInv();
        int delayTicks = 0;
        for (StorageView<ItemVariant> view : source.nonEmptyViews()) {
            ItemVariant variant = view.getResource();
            if (variant.isBlank() || !allowMove(variant.toStack(), event.isBlacklist(), event.getFilterInv())) {
                continue;
            }
            long moved;
            try (Transaction tx = Transaction.openOuter()) {
                // 可见不代表可取（如熔炉底面的燃料槽）。必须从同一视图扣除准确数量，否则两侧一起回滚。
                long available = StorageUtil.simulateExtract(view, variant, Math.min(view.getAmount(), Integer.MAX_VALUE), tx);
                if (available == 0) {
                    continue;
                }
                moved = StorageUtil.tryInsertStacking(target, variant, available, tx);
                if (moved == 0 || view.extract(variant, moved, tx) != moved) {
                    continue;
                }
                tx.commit();
            }
            EntityMaid maid = event.getMaid();
            NetworkHandler.sendToNearby(maid, new TeleportItemParticlePackage(
                    maid.getId(), chestPos, variant.toStack((int) moved), chestToMaid, delayTicks++
            ));
        }
    }
}
