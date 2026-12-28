package com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack;

import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;

public final class CraftingTableBackpackContainer extends UtilityStorageContainer {
    public static final ExtendedMenuType<CraftingTableBackpackContainer, Integer> TYPE =
            new ExtendedMenuType<>(CraftingTableBackpackContainer::new, ByteBufCodecs.INT);

    private final CraftingContainer grid = new TransientCraftingContainer(this, 3, 3);
    private final ResultContainer result = new ResultContainer();
    private final Slot output;
    private final Player player;

    public CraftingTableBackpackContainer(int id, Inventory inventory, int entityId) {
        super(TYPE, id, inventory, entityId);
        player = inventory.player;
        output = addSlot(new ResultSlot(player, grid, result, 0, 229, 119));
        for (int i = 0; i < 9; i++) {
            addSlot(new Slot(grid, i, 152 + 18 * (i % 3), 101 + 18 * (i / 3)));
        }
    }

    public java.util.List<ItemStack> samples() {
        return java.util.stream.IntStream.range(0, 9).mapToObj(i -> grid.getItem(i).copyWithCount(1)).toList();
    }

    @Override
    public void slotsChanged(Container container) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        ServerLevel level = serverPlayer.level();
        var input = grid.asCraftInput();
        ItemStack stack = level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
                .filter(recipe -> result.setRecipeUsed(serverPlayer, recipe))
                .map(recipe -> recipe.value().assemble(input))
                .filter(item -> item.isItemEnabled(level.enabledFeatures()))
                .orElse(ItemStack.EMPTY);
        // 原版工作台将结果放在网络槽 0；这里 0 是玩家槽，只有 result 内部索引为 0。
        result.setItem(0, stack);
        setRemoteSlot(output.index, stack);
        serverPlayer.connection.send(new ClientboundContainerSetSlotPacket(containerId, incrementStateId(), output.index, stack));
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (player instanceof ServerPlayer) {
            clearContainer(player, grid);
        }
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot != output && super.canTakeItemForPickAll(stack, slot);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < output.index) {
            return super.quickMoveStack(player, index);
        }
        Slot slot = slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack original = stack.copy();
        boolean takingResult = slot == output;
        if (takingResult) {
            stack.getItem().onCraftedBy(stack, player);
        }
        // 成品优先放入快捷栏；九宫格退料从主背包第一格开始。
        if (!moveItemStackTo(stack, 0, PLAYER_INVENTORY_SIZE, takingResult)) {
            return ItemStack.EMPTY;
        }
        if (takingResult) {
            slot.onQuickCraft(stack, original);
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        slot.onTake(player, stack);
        if (takingResult && !stack.isEmpty() && player instanceof ServerPlayer) {
            player.drop(stack, false);
        }
        return original;
    }
}
