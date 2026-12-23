package com.github.tartaricacid.touhoulittlemaid.inventory.container;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;

import javax.annotation.Nullable;

public abstract class AbstractMaidContainer extends AbstractContainerMenu {
    protected final EntityMaid maid;

    public AbstractMaidContainer(@Nullable MenuType<?> type, int id, Inventory inventory, int entityId) {
        super(type, id);
        this.maid = (EntityMaid) inventory.player.level.getEntity(entityId);
        if (maid != null) {
            this.addPlayerInv(inventory);
            maid.guiOpening = true;
        }
    }

    protected void addPlayerInv(Inventory playerInventory) {
        for (int row = 0; row < 3; ++row) {
            for (int col = 0; col < 9; ++col) {
                this.addSlot(new Slot(playerInventory, col + row * 9 + 9, 88 + col * 18, 174 + row * 18));
            }
        }
        for (int col = 0; col < 9; ++col) {
            this.addSlot(new Slot(playerInventory, col, 88 + col * 18, 232));
        }
    }

    public EntityMaid getMaid() {
        return maid;
    }

    public final boolean isValidFor(Player player, int entityId) {
        return player.containerMenu == this && stillValid(player) && player.level.getEntity(entityId) == maid;
    }

    public final boolean isValidFor(Player player, int entityId, int sourceContainerId) {
        return containerId == sourceContainerId && isValidFor(player, entityId);
    }

    @Override
    public void removed(Player playerIn) {
        super.removed(playerIn);
        if (maid != null) {
            maid.guiOpening = false;
        }
    }

    @Override
    public boolean stillValid(Player playerIn) {
        return canInteract(playerIn, maid);
    }

    public static boolean canInteract(Player player, @Nullable EntityMaid maid) {
        return maid != null && player.isAlive() && !player.isSpectator() && player.level() == maid.level()
                && maid.isAlive() && !maid.isSleeping() && maid.isOwnedBy(player)
                && maid.level().getWorldBorder().isWithinBounds(maid.blockPosition())
                && player.isWithinEntityInteractionRange(maid, 4.0);
    }
}
