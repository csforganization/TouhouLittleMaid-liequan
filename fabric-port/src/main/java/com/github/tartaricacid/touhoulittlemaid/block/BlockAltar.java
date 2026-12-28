package com.github.tartaricacid.touhoulittlemaid.block;

import cn.sh1rocu.touhoulittlemaid.api.extension.HasClientExtensionsBlock;
import cn.sh1rocu.touhoulittlemaid.api.extension.IBlockExploded;
import cn.sh1rocu.touhoulittlemaid.api.extension.client.IClientBlockExtensions;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityAltar;
import com.github.tartaricacid.touhoulittlemaid.client.extensions.BlockAltarExtensions;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipeSerializer;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitRecipes;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.PosListData;
import com.google.common.base.Suppliers;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static net.minecraft.sounds.SoundEvents.*;
import static net.minecraft.sounds.SoundSource.BLOCKS;
import static net.minecraft.sounds.SoundSource.PLAYERS;

public class BlockAltar extends Block implements EntityBlock, IBlockExploded, HasClientExtensionsBlock {
    public BlockAltar(Identifier id) {
        super(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .sound(SoundType.STONE)
                .strength(2, 2)
                .noOcclusion());
    }

    private static final Supplier<IClientBlockExtensions> EXTENSIONS_SUPPLIER = Suppliers.memoize(BlockAltarExtensions::new);

    @Override
    public IClientBlockExtensions getClientBlockExtensions() {
        return EXTENSIONS_SUPPLIER.get();
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BlockEntityAltar(pos, state);
    }

    @Override
    public InteractionResult useItemOn(ItemStack itemStack, BlockState state, Level worldIn, BlockPos pos,
                                       Player player, InteractionHand handIn, BlockHitResult hit) {
        if (handIn != InteractionHand.MAIN_HAND) {
            return super.useItemOn(itemStack, state, worldIn, pos, player, handIn, hit);
        }
        var optional = getAltar(worldIn, pos);
        if (optional.isEmpty()) {
            return super.useItemOn(itemStack, state, worldIn, pos, player, handIn, hit);
        }
        if (!(worldIn instanceof ServerLevel level)) {
            return InteractionResult.SUCCESS;
        }
        BlockEntityAltar altar = optional.get();
        if (player.isShiftKeyDown() || player.getMainHandItem().isEmpty()) {
            takeOutItem(level, altar, player);
        } else {
            takeInOrCraft(level, altar, player);
        }
        altar.refresh();
        return InteractionResult.SUCCESS;
    }

    @Override
    public void tlm$onBlockExploded(BlockState state, ServerLevel world, BlockPos pos, Explosion explosion) {
        getAltar(world, pos).ifPresent(altar -> {
            PosListData posList = altar.getBlockPosList();
            this.restoreStorageBlock(world, pos, posList);
        });
        IBlockExploded.super.tlm$onBlockExploded(state, world, pos, explosion);
    }

    @Override
    public BlockState playerWillDestroy(Level worldIn, BlockPos pos, BlockState state, Player player) {
        if (worldIn.isClientSide()) {
            return super.playerWillDestroy(worldIn, pos, state, player);
        }
        getAltar(worldIn, pos).ifPresent(altar -> {
            this.restoreStorageBlock(worldIn, pos, altar.getBlockPosList());
            if (!player.isCreative()) {
                Block block = altar.getStorageState().getBlock();
                Block.popResource(worldIn, pos, new ItemStack(block));
            }
        });
        return super.playerWillDestroy(worldIn, pos, state, player);
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
        return getAltar(level, pos)
                .map(altar -> new ItemStack(altar.getStorageState().getBlock()))
                .orElse(super.getCloneItemStack(level, pos, state, includeData));
    }

    public static Optional<BlockState> getEffectMaterial(BlockGetter level, BlockPos pos) {
        // Match the formation rules; never re-enter altar effects through an invalid saved state.
        return getAltar(level, pos).map(BlockEntityAltar::getStorageState)
                .filter(material -> !material.isAir() && !material.hasBlockEntity());
    }

    public static BlockState getSoundMaterial(BlockGetter level, BlockPos pos, BlockState state) {
        return state.getBlock() instanceof BlockAltar ? getEffectMaterial(level, pos).orElse(state) : state;
    }

    @Override
    protected void spawnDestroyParticles(Level level, Player player, BlockPos pos, BlockState state) {
        // Event 2001 supplies both the sound and debris, including for remote observers.
        super.spawnDestroyParticles(level, player, pos, getEffectMaterial(level, pos).orElse(state));
    }

    @Override
    public boolean isPathfindable(BlockState state, PathComputationType type) {
        return false;
    }

    private void restoreStorageBlock(Level worldIn, BlockPos currentPos, PosListData posList) {
        for (BlockPos storagePos : posList.getData()) {
            if (storagePos.equals(currentPos) || !worldIn.hasChunkAt(storagePos)) {
                continue;
            }
            getAltar(worldIn, storagePos).ifPresent(altar -> {
                BlockState storageState = altar.getStorageState();
                if (!storageState.isAir() && !storageState.hasBlockEntity()
                        && altar.getBlockPosList().getData().equals(posList.getData())) {
                    worldIn.setBlock(storagePos, storageState, Block.UPDATE_ALL);
                }
            });
        }
        worldIn.playSound(null, currentPos, BEACON_DEACTIVATE, BLOCKS, 1.5f, 1);
    }

    private void takeOutItem(ServerLevel world, BlockEntityAltar altar, Player player) {
        if (!ItemUtil.getStack(altar.handler, 0).isEmpty()) {
            ItemStack extractItem = ItemsUtil.extractItem(altar.handler, 0, 1, false, null);
            player.getInventory().placeItemBackInInventory(extractItem);
            world.playSound(null, altar.getBlockPos(), ITEM_FRAME_REMOVE_ITEM, PLAYERS, 1, 1);
            altarCraft(world, altar, player);
        }
    }

    private void takeInOrCraft(ServerLevel world, BlockEntityAltar altar, Player playerIn) {
        if (altar.isCanPlaceItem() && ItemUtil.getStack(altar.handler, 0).isEmpty()) {
            ItemsUtil.setStackInSlot(altar.handler, 0, playerIn.getMainHandItem().copyWithCount(1));
            if (!playerIn.isCreative()) {
                playerIn.getMainHandItem().shrink(1);
            }
            world.playSound(null, altar.getBlockPos(), ITEM_FRAME_ADD_ITEM, PLAYERS, 1, 1);
            altarCraft(world, altar, playerIn);
        }
    }

    private void altarCraft(ServerLevel world, BlockEntityAltar altar, Player playerIn) {
        List<BlockPos> posList = altar.getCanPlaceItemPosList().getData();
        if (posList.size() != AltarRecipeSerializer.MAX_INGREDIENTS || !posList.contains(altar.getBlockPos())
                || posList.stream().distinct().count() != posList.size()) {
            return;
        }
        List<ItemStack> items = new ArrayList<>(posList.size());
        for (BlockPos pos : posList) {
            if (!world.hasChunkAt(pos) || !(world.getBlockEntity(pos) instanceof BlockEntityAltar other)
                    || !other.isCanPlaceItem() || !other.getCanPlaceItemPosList().getData().equals(posList)
                    || !other.getBlockPosList().getData().equals(altar.getBlockPosList().getData())) {
                return;
            }
            items.add(other.getStorageItem());
        }
        CraftingInput input = CraftingInput.of(items.size(), 1, items);
        world.recipeAccess().getRecipeFor(InitRecipes.ALTAR_RECIPE, input, world)
                .ifPresent(recipe -> spawnResultEntity(world, playerIn, recipe, items, altar));
    }

    private static Optional<BlockEntityAltar> getAltar(BlockGetter world, BlockPos pos) {
        BlockEntity te = world.getBlockEntity(pos);
        if (te instanceof BlockEntityAltar altar) {
            return Optional.of(altar);
        }
        return Optional.empty();
    }

    private void spawnResultEntity(ServerLevel world, Player playerIn,
                                   RecipeHolder<AltarRecipe> holder, List<ItemStack> inventory,
                                   BlockEntityAltar altar
    ) {
        ResourceKey<Recipe<?>> key = holder.id();
        AltarRecipe recipe = holder.value();
        float cost = recipe.cost().resolve(playerIn);
        var remaining = PowerAttachment.afterPayment(playerIn, cost);
        if (remaining == null) {
            if (recipe.cost().full()) {
                var balance = playerIn.getAttached(InitDataAttachment.POWER_NUM);
                playerIn.sendSystemMessage(Component.translatable("message.touhou_little_maid.altar.full_power",
                        PowerAttachment.format(balance == null ? 0 : balance.get()), PowerAttachment.format(cost)));
            } else {
                playerIn.sendSystemMessage(Component.translatable("message.touhou_little_maid.altar.not_enough_power"));
            }
            return;
        }

        BlockPos centrePos = getCentrePos(altar.getBlockPosList(), altar.getBlockPos());
        if (centrePos == null || !world.hasChunkAt(centrePos)) return;
        if (!recipe.trySpawnOutputEntity(world, centrePos.above(2), inventory)) {
            playerIn.sendSystemMessage(Component.translatable("message.touhou_little_maid.altar.craft_failed"));
            return;
        }

        playerIn.setAttached(InitDataAttachment.POWER_NUM, remaining);
        removeAllAltarItem(world, altar);
        spawnParticleInCentre(world, centrePos);
        world.playSound(null, centrePos, InitSounds.ALTAR_CRAFT, PLAYERS, 1.0f, 1.0f);
        if (playerIn instanceof ServerPlayer serverPlayer) {
            InitTrigger.ALTAR_CRAFT.trigger(serverPlayer, key.identifier());
        }
    }

    private @Nullable BlockPos getCentrePos(PosListData posList, BlockPos posClick) {
        long x = 0;
        int y = posClick.getY() - 2;
        long z = 0;
        int bases = 0;
        for (BlockPos pos : posList.getData()) {
            if (pos.getY() == y) {
                bases++;
                x += pos.getX();
                z += pos.getZ();
            }
        }
        return bases == 8 ? new BlockPos((int) (x / 8), y, (int) (z / 8)) : null;
    }

    private void removeAllAltarItem(ServerLevel world, BlockEntityAltar altar) {
        for (BlockPos pos : altar.getCanPlaceItemPosList().getData()) {
            if (!world.hasChunkAt(pos)) continue;
            getAltar(world, pos).ifPresent(te -> {
                if (!te.getCanPlaceItemPosList().getData().equals(altar.getCanPlaceItemPosList().getData())) return;
                te.handler.set(0, ItemVariant.blank(), 0);
                te.refresh();
                spawnParticleInCentre(world, te.getBlockPos());
            });
        }
    }

    private void spawnParticleInCentre(ServerLevel world, BlockPos centrePos) {
        Vec3 center = Vec3.atCenterOf(centrePos);
        world.sendParticles(ParticleTypes.CLOUD, center.x, center.y, center.z, 5, 0.5, 0.25, 0.5, 0.02);
        world.sendParticles(ParticleTypes.SMOKE, center.x, center.y, center.z, 5, 0.5, 0.25, 0.5, 0.02);
    }
}
