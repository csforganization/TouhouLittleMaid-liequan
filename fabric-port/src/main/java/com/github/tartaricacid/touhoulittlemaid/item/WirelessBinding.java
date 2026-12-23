package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.transfer.v1.item.ItemStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.LockCode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;

import javax.annotation.Nullable;
import java.util.UUID;

/** The existing binding_pos is a coordinate, not permission to use it in whichever world loads the item. */
public record WirelessBinding(ResourceKey<Level> dimension, UUID owner) {
    public static final Codec<WirelessBinding> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(WirelessBinding::dimension),
            UUIDUtil.CODEC.fieldOf("owner").forGetter(WirelessBinding::owner)
    ).apply(instance, WirelessBinding::new));

    public static final StreamCodec<ByteBuf, WirelessBinding> STREAM_CODEC = StreamCodec.composite(
            ResourceKey.streamCodec(Registries.DIMENSION), WirelessBinding::dimension,
            UUIDUtil.STREAM_CODEC, WirelessBinding::owner,
            WirelessBinding::new);

    @Nullable
    public static BlockPos resolve(ItemStack stack, Level level, UUID owner) {
        WirelessBinding binding = stack.get(InitDataComponent.BINDING_ACCESS);
        if (binding == null || !binding.dimension.equals(level.dimension()) || !binding.owner.equals(owner)) {
            return null;
        }
        return ItemWirelessIO.getBindingPos(stack);
    }

    /** Pass the player only for a direct binding attempt. Automation must not borrow an online player's hand. */
    @Nullable
    public static Storage<ItemVariant> storage(Level level, BlockPos pos, ItemStack stack, @Nullable Player binder) {
        if (!level.hasChunkAt(pos)) {
            return null;
        }
        BlockEntity target = level.getBlockEntity(pos);
        if (target == null || !accessible(level, target, stack, binder)) {
            return null;
        }
        var state = target.getBlockState();
        // SIDED can expose a combined inventory even if the clicked half alone is unlocked.
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = ChestBlock.getConnectedBlockPos(pos, state);
            if (!level.hasChunkAt(other) || !(level.getBlockEntity(other) instanceof ChestBlockEntity half)
                    || half.getBlockState().getBlock() != state.getBlock()
                    || half.getBlockState().getValue(ChestBlock.TYPE) != state.getValue(ChestBlock.TYPE).getOpposite()
                    || !ChestBlock.getConnectedBlockPos(other, half.getBlockState()).equals(pos)
                    || !accessible(level, half, stack, binder)) {
                return null;
            }
        }
        Direction side = ItemWirelessIO.isMaidToChest(stack) ? Direction.UP : Direction.DOWN;
        return ItemStorage.SIDED.find(level, pos, state, target, side);
    }

    private static boolean accessible(Level level, BlockEntity target, ItemStack stack, @Nullable Player binder) {
        if (!(target instanceof BaseContainerBlockEntity container)) {
            return true;
        }
        if (binder != null) {
            return container.canOpen(binder);
        }
        if (target instanceof ChestBlockEntity && ChestBlockEntity.getOpenCount(level, target.getBlockPos()) > 0) {
            return false;
        }
        if (!container.isLocked()) {
            return true;
        }
        // The bound item itself may be the key. Test the current lock, never a saved permission bit.
        LockCode lock = container.collectComponents().get(DataComponents.LOCK);
        return lock != null && lock.unlocksWith(stack);
    }
}
