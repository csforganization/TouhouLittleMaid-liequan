package com.github.tartaricacid.touhoulittlemaid.block;

import cn.sh1rocu.touhoulittlemaid.api.extension.IBlockExploded;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityGarageKit;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityStatue;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;

import javax.annotation.Nullable;
import java.util.Optional;

public class BlockStatue extends HorizontalDirectionalBlock implements EntityBlock, IBlockExploded {
    public static final BooleanProperty IS_TINY = BooleanProperty.create("is_tiny");
    private static final MapCodec<BlockStatue> CODEC = simpleCodec(BlockStatue::new);

    public BlockStatue(Identifier id) {
        super(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .sound(SoundType.MUD)
                .strength(1, 2)
                .noOcclusion());
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(IS_TINY, false)
                .setValue(FACING, Direction.NORTH));
    }

    public BlockStatue(Properties properties) {
        super(properties);
    }

    @Override
    public BlockState playerWillDestroy(Level worldIn, BlockPos pos, BlockState state, Player player) {
        if (worldIn.isClientSide()) {
            return super.playerWillDestroy(worldIn, pos, state, player);
        }
        this.getStatue(worldIn, pos).ifPresent(statue -> {
            this.restoreClayBlock(worldIn, pos, statue);
            if (!player.isCreative()) {
                Block.popResource(worldIn, pos, new ItemStack(Blocks.CLAY));
            }
        });
        return super.playerWillDestroy(worldIn, pos, state, player);
    }

    @Override
    public void tlm$onBlockExploded(BlockState state, ServerLevel world, BlockPos pos, Explosion explosion) {
        this.getStatue(world, pos).ifPresent(statue ->
                this.restoreClayBlock(world, pos, statue)
        );
        IBlockExploded.super.tlm$onBlockExploded(state, world, pos, explosion);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction opposite = context.getHorizontalDirection().getOpposite();
        return this.defaultBlockState().setValue(FACING, opposite);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(IS_TINY, FACING);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BlockEntityStatue(pos, state);
    }

    @Override
    public boolean isPathfindable(BlockState state, PathComputationType type) {
        return false;
    }

    private Optional<BlockEntityStatue> getStatue(BlockGetter world, BlockPos pos) {
        BlockEntity te = world.getBlockEntity(pos);
        if (te instanceof BlockEntityStatue statue) {
            return Optional.of(statue);
        }
        return Optional.empty();
    }

    private void restoreClayBlock(Level worldIn, BlockPos pos, BlockEntityStatue statue) {
        var blocks = statue.getAllBlocks();
        var core = statue.getCoreBlockPos();
        var size = statue.getSize();
        var facing = statue.getBlockState().getValue(FACING);
        if (blocks.size() > size.volume() || !blocks.contains(pos) || !blocks.contains(core)
                || !size.contains(core, pos, facing) || statue.isCoreBlock() != pos.equals(core)) return;
        for (var target : blocks) {
            if (target.equals(pos) || !size.contains(core, target, facing) || !worldIn.hasChunkAt(target)) continue;
            if (worldIn.getBlockEntity(target) instanceof BlockEntityStatue member && size == member.getSize()
                    && member.getCoreBlockPos().equals(core) && member.isCoreBlock() == target.equals(core)
                    && member.getBlockState().getValue(FACING) == facing && member.getAllBlocks().contains(pos)) {
                worldIn.setBlock(target, Blocks.CLAY.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
    }

    @Override
    public boolean isRandomlyTicking(BlockState state) {
        return state.getValue(IS_TINY);
    }

    @Override
    public void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!level.getBlockState(pos.below()).is(Blocks.FIRE)) {
            return;
        }
        this.getStatue(level, pos).ifPresent(statue -> {
            BlockState blockState = InitBlocks.GARAGE_KIT
                    .defaultBlockState()
                    .setValue(BlockGarageKit.FACING, state.getValue(FACING));

            level.setBlockAndUpdate(pos, blockState);

            BlockEntity be = level.getBlockEntity(pos);
            if (be instanceof BlockEntityGarageKit kit) kit.firedFrom(statue);

            level.levelEvent(LevelEvent.SOUND_EXTINGUISH_FIRE, pos, 0);
        });
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }
}
