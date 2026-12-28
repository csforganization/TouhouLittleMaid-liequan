package com.github.tartaricacid.touhoulittlemaid.inventory.container;

import cn.sh1rocu.touhoulittlemaid.util.transfer.StackCopySlot;
import com.github.tartaricacid.touhoulittlemaid.admin.AutomationPanel;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.ChefMenu;
import net.minecraft.server.level.ServerPlayer;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;

import javax.annotation.Nullable;

public abstract class AbstractMaidContainer extends AbstractContainerMenu {
    public static final int RESUME_BUTTON = 73;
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

    @Override
    public void clicked(int slotId, int button, ContainerInput input, Player player) {
        if (input == ContainerInput.PICKUP && slotId >= 0 && slotId < slots.size()
                && slots.get(slotId) instanceof StackCopySlot slot) {
            slot.withClickStack(() -> super.clicked(slotId, button, input, player));
        } else {
            super.clicked(slotId, button, input, player);
        }
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (id == RESUME_BUTTON && player instanceof ServerPlayer owner) {
            if (maid == null || !isValidFor(owner, maid.getId()) || !maid.isMaidInSittingPose()) return false;
            maid.setStandby(false);
            return true;
        }
        if (id == ChefMenu.BUTTON && player instanceof ServerPlayer serverPlayer) {
            return ChefMenu.open(serverPlayer, this);
        }
        if (id == AutomationPanel.BUTTON && player instanceof ServerPlayer serverPlayer) {
            return AutomationPanel.open(serverPlayer, this);
        }
        return super.clickMenuButton(player, id);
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
            if (playerIn instanceof ServerPlayer) maid.getItemManager().menuClosed();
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
