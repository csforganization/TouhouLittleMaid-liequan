package com.github.tartaricacid.touhoulittlemaid.block;

import cn.sh1rocu.touhoulittlemaid.api.extension.IBlockExploded;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ResourceHandlerUtil;
import com.github.tartaricacid.touhoulittlemaid.block.properties.PicnicMatPart;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityPicnicMat;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.Type;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntitySit;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.handler.PicnicBasketItemHandler;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

public class BlockPicnicMat extends Block implements EntityBlock, IBlockExploded {
    public static final EnumProperty<PicnicMatPart> PART = EnumProperty.create("part", PicnicMatPart.class);
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final VoxelShape AABB = Block.box(0, 0, 0, 16, 1, 16);
    private static final List<DataComponentType<?>> BASKET_LABELS = List.of(
            DataComponents.CUSTOM_NAME, DataComponents.ITEM_NAME, DataComponents.LORE,
            DataComponents.CUSTOM_DATA, DataComponents.CUSTOM_MODEL_DATA, DataComponents.ITEM_MODEL);

    public BlockPicnicMat(Identifier id) {
        super(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .mapColor(MapColor.WOOD)
                .sound(SoundType.WOOD)
                .strength(2.0F, 3.0F)
                .forceSolidOn()
                .noOcclusion());
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(PART, PicnicMatPart.CENTER));
    }

    public BlockPicnicMat(Properties properties) {
        super(properties);
    }

    public void startMaidSit(EntityMaid maid, BlockState state, Level worldIn, BlockPos pos) {
        if (!(worldIn instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!(worldIn.getBlockEntity(pos) instanceof BlockEntityPicnicMat picnicMat)) {
            return;
        }
        // 只能选中中心方块
        if (!state.getValue(PART).isCenter()) {
            return;
        }

        // 空位也可能被墙挡住。跳过这一角，继续找另一个可见的座位。
        int sitIndex = -1;
        for (UUID uuid : picnicMat.getSitIds()) {
            sitIndex++;
            if (!uuid.equals(Util.NIL_UUID)) {
                Entity previous = serverLevel.getEntity(uuid);
                if (previous instanceof EntitySit seat && seat.isAlive() && pos.equals(seat.getAssociatedBlockPos())) continue;
            }
            Vec3 sitPos = this.sitPosition(sitIndex);
            Vec3 corner = Vec3.atLowerCornerWithOffset(pos, sitPos.x, sitPos.y + 0.0625, sitPos.z);
            if (!MaidInteraction.seatFree(maid, corner)) continue;
            EntitySit newSitEntity = new EntitySit(worldIn, corner, Type.ON_HOME_MEAL.getTypeName(), pos);
            double y = sitPos.z < 0 ? -1 : 1;
            double x = sitPos.x < 0 ? -1 : 1;
            float rotOffset = (float) Math.toDegrees(Math.atan2(y, x));
            newSitEntity.setYRot(rotOffset + 90);
            if (!worldIn.addFreshEntity(newSitEntity)) return;
            if (maid.startRiding(newSitEntity)) {
                picnicMat.setSitId(sitIndex, newSitEntity.getUUID());
            } else {
                newSitEntity.discard();
            }
            return;
        }
    }

    private Vec3 sitPosition(int sitIndex) {
        return switch (sitIndex) {
            case 0 -> new Vec3(2, 0, 2);
            case 1 -> new Vec3(-1, 0, 2);
            case 2 -> new Vec3(-1, 0, -1);
            default -> new Vec3(2, 0, -1);
        };
    }

    @Override
    public InteractionResult useItemOn(ItemStack itemStack, BlockState state, Level worldIn, BlockPos pos,
                                       Player playerIn, InteractionHand hand, BlockHitResult hit) {
        if (worldIn.isClientSide()) {
            return InteractionResult.PASS;
        }
        if (hand != InteractionHand.MAIN_HAND) {
            return InteractionResult.PASS;
        }
        if (!(worldIn.getBlockEntity(pos) instanceof BlockEntityPicnicMat picnicMat)) {
            return InteractionResult.FAIL;
        }
        BlockPos centerPos = picnicMat.getCenterPos();
        var picnicMatCenter = center(worldIn, centerPos);
        if (picnicMatCenter == null) {
            return InteractionResult.FAIL;
        }
        if (itemStack.get(DataComponents.FOOD) != null) {
            return placeFood(itemStack, picnicMatCenter);
        }
        if (itemStack.isEmpty() && playerIn.isDiscrete()) {
            return takeFood(playerIn, picnicMatCenter);
        }
        return InteractionResult.PASS;
    }

    private static InteractionResult placeFood(ItemStack food, BlockEntityPicnicMat picnicMatCenter) {
        int inserted = ResourceHandlerUtil.insertStacking(picnicMatCenter.getHandler(), ItemVariant.of(food), food.getCount(), null);
        if (inserted == 0) {
            return InteractionResult.FAIL;
        }
        food.shrink(inserted);
        picnicMatCenter.refresh();
        return InteractionResult.SUCCESS_SERVER;
    }

    private static InteractionResult takeFood(Player playerIn, BlockEntityPicnicMat picnicMatCenter) {
        try (Transaction tx = Transaction.openOuter()) {
            ItemStacksResourceHandler handler = picnicMatCenter.getHandler();
            int size = handler.size() - 1;
            for (int i = size; i >= 0; i--) {
                ItemVariant resource = handler.getResource(i);
                if (!resource.isBlank()) {
                    int extractCount = handler.extract(i, resource, handler.getAmountAsInt(i), tx);
                    if (extractCount <= 0) {
                        return InteractionResult.FAIL;
                    }

                    ItemStack extract = resource.toStack(extractCount);
                    playerIn.getInventory().placeItemBackInInventory(extract);

                    tx.commit();
                    picnicMatCenter.refresh();
                    return InteractionResult.SUCCESS_SERVER;
                }
            }
            return InteractionResult.FAIL;
        }
    }

    @Override
    public BlockState playerWillDestroy(Level world, BlockPos pos, BlockState state, Player player) {
        handlePicnicMatRemove(world, pos);
        return super.playerWillDestroy(world, pos, state, player);
    }

    @Override
    public void tlm$onBlockExploded(BlockState state, ServerLevel world, BlockPos pos, Explosion explosion) {
        handlePicnicMatRemove(world, pos);
        IBlockExploded.super.tlm$onBlockExploded(state, world, pos, explosion);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos centerPos = context.getClickedPos();
        for (int i = -2; i < 3; i++) {
            for (int j = -2; j < 3; j++) {
                BlockPos searchPos = centerPos.offset(i, 0, j);
                if (!context.getLevel().getBlockState(searchPos).canBeReplaced(context)) {
                    return null;
                }
            }
        }
        Direction opposite = context.getHorizontalDirection().getOpposite();
        return this.defaultBlockState().setValue(FACING, opposite);
    }

    @Override
    public void setPlacedBy(Level worldIn, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(worldIn, pos, state, placer, stack);
        if (worldIn.isClientSide()) {
            return;
        }

        for (int i = -2; i < 3; i++) {
            for (int j = -2; j < 3; j++) {
                BlockPos searchPos = pos.offset(i, 0, j);
                // 正中心的不用放置
                if (!searchPos.equals(pos)) {
                    worldIn.setBlock(searchPos, state.setValue(PART, PicnicMatPart.SIDE), Block.UPDATE_ALL);
                }
                BlockEntity blockEntity = worldIn.getBlockEntity(searchPos);
                if (blockEntity instanceof BlockEntityPicnicMat picnicMat) {
                    picnicMat.setCenterPos(pos);
                }
            }
        }

        // 给中心方块存入物品
        BlockEntity blockEntity = worldIn.getBlockEntity(pos);
        if (blockEntity instanceof BlockEntityPicnicMat picnicMat && stack.is(InitItems.PICNIC_BASKET)) {
            picnicMat.setHandler(PicnicBasketItemHandler.fromStack(stack));
        }
    }

    @Override
    public boolean canSurvive(BlockState blockState, LevelReader level, BlockPos blockPos) {
        BlockPos below = blockPos.below();
        return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BlockEntityPicnicMat(pos, state);
    }

    @Override
    public boolean isPathfindable(BlockState state, PathComputationType type) {
        return true;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return AABB;
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Nullable
    private static BlockEntityPicnicMat center(Level world, BlockPos pos) {
        if (world.hasChunkAt(pos) && world.getBlockEntity(pos) instanceof BlockEntityPicnicMat mat
                && mat.getBlockState().getValue(PART).isCenter() && pos.equals(mat.getCenterPos())) return mat;
        return null;
    }

    // 凋灵近身破坏逐块调用 destroyBlock。只在中心确实被拆掉后收垫，查询战利品不应改变世界。
    public boolean destroyByWither(ServerLevel world, BlockPos pos, boolean drop, BooleanSupplier destroy) {
        var mat = center(world, pos);
        if (mat == null || mat.isRemoved()) {
            return destroy.getAsBoolean();
        }
        boolean removed = destroy.getAsBoolean();
        if (removed && mat.isRemoved() && world.getBlockState(pos).isAir()) {
            // 数据包提供了掉落表时，即使本次没有抽中物品，也尊重它的结果。
            boolean customLoot = getLootTable().flatMap(world.getServer().reloadableRegistries().lookup()::get).isPresent();
            removeMat(world, mat, drop && !customLoot);
        }
        return removed;
    }

    private static void handlePicnicMatRemove(Level world, BlockPos pos) {
        if (world instanceof ServerLevel server && world.getBlockEntity(pos) instanceof BlockEntityPicnicMat part) {
            var mat = center(server, part.getCenterPos());
            if (mat != null) removeMat(server, mat, true);
        }
    }

    private static void removeMat(ServerLevel world, BlockEntityPicnicMat mat, boolean dropBasket) {
        BlockPos centerPos = mat.getBlockPos();
        if (dropBasket) {
            ItemStack stack = InitItems.PICNIC_BASKET.getDefaultInstance();
            // 中心方块还可能留有铺开时的 CONTAINER。只还原篮子的标识和外观，食物按当前格位结算。
            var components = mat.components();
            for (var type : BASKET_LABELS) {
                if (components.has(type)) stack.copyFrom(type, components);
            }
            stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(mat.getHandler().copyToList()));
            popResource(world, centerPos, stack);
        }
        for (UUID uuid : mat.getSitIds()) {
            if (uuid.equals(Util.NIL_UUID)) {
                continue;
            }
            Entity entity = world.getEntity(uuid);
            if (entity instanceof EntitySit seat && centerPos.equals(seat.getAssociatedBlockPos())) {
                entity.discard();
            }
        }

        for (int i = -2; i < 3; i++) {
            for (int j = -2; j < 3; j++) {
                BlockPos offset = centerPos.offset(i, 0, j);
                if (world.hasChunkAt(offset) && world.getBlockEntity(offset) instanceof BlockEntityPicnicMat part
                        && centerPos.equals(part.getCenterPos())) {
                    world.setBlockAndUpdate(offset, Blocks.AIR.defaultBlockState());
                }
            }
        }
    }
}
