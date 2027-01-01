package com.github.tartaricacid.touhoulittlemaid.inventory.handler;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemAccessItemHandler;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStackStorage;
import net.fabricmc.fabric.api.transfer.v1.context.ContainerItemContext;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.item.PlayerInventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

public class PicnicBasketItemHandler extends ItemAccessItemHandler {
    private static final int PICNIC_BASKET_SIZE = 9;

    public PicnicBasketItemHandler(ContainerItemContext itemAccess) {
        super(itemAccess, DataComponents.CONTAINER, PICNIC_BASKET_SIZE);
    }

    public static PicnicBasketItemHandler fromStack(ItemStack stack) {
        ContainerItemContext access = ContainerItemContext.ofSingleSlot(new ItemStackStorage(stack));
        return new PicnicBasketItemHandler(access);
    }

    public static PicnicBasketItemHandler fromPlayer(Player player) {
        ContainerItemContext access = ContainerItemContext.ofPlayerSlot(
                player, PlayerInventoryStorage.of(player).getSlot(player.getInventory().getSelectedSlot()));
        return new PicnicBasketItemHandler(access);
    }

    @Override
    public boolean isValid(int index, ItemVariant resource) {
        return super.isValid(index, resource) && resource.has(DataComponents.FOOD);
    }

    public void set(int index, ItemVariant resource, int amount) {
        if (amount < 0 || (amount > 0 && resource.isBlank())) return;
        ItemVariant current = getResource(index);
        int count = getAmountAsInt(index);
        // 旧食物可能已失去 FOOD。物品和组件相同时只取走差量，留在原格的部分无需重新入篮。
        int retained = current.equals(resource) ? Math.min(count, amount) : 0;
        int removed = count - retained;
        int added = amount - retained;
        if (removed == 0 && added == 0) return;
        try (Transaction tx = Transaction.openOuter()) {
            if (removed > 0 && extract(index, current, removed, tx) != removed) return;
            if (added > 0 && insert(index, resource, added, tx) != added) return;
            tx.commit();
        }
    }
}
