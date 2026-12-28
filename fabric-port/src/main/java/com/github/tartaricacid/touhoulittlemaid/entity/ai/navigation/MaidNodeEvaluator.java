package com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation;

import cn.sh1rocu.touhoulittlemaid.util.neoforge.CommonHooks;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 栅栏门、梯子和女仆工作时的地面寻路。
 */
public class MaidNodeEvaluator extends WalkNodeEvaluator {
    private boolean stayDry;
    private BlockPos home;
    private double homeRadiusSqr;
    private boolean canClimb;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

    @Override
    public void prepare(PathNavigationRegion region, Mob mob) {
        // 选岸边站位的 BFS 和实际导航都要绕开液体，已经落水时保留上岸和呼吸寻路。
        boolean playingOnCourt = mob instanceof EntityMaid maid && HanetsukiGame.onCourt(maid);
        // 一次导航或 BFS 同步完成，只在本次搜索内复用家园边界和攀爬设置。
        home = null;
        canClimb = mob instanceof EntityMaid maid && maid.getConfigManager().isActiveClimbing();
        if (!playingOnCourt && mob instanceof EntityMaid maid && maid.hasHome() && maid.isWithinHome()) {
            home = maid.getHomePosition();
            int radius = maid.getHomeRadius();
            homeRadiusSqr = (double) radius * radius;
        }
        stayDry = mob instanceof EntityMaid maid && (maid.getTask() instanceof TaskCollectLiquid || playingOnCourt)
                && maid.getBrain().isActive(Activity.WORK) && !maid.isInWater() && !maid.isInLava()
                && !maid.getSwimManager().isGoingToBreath();
        super.prepare(region, mob);
    }

    @Override
    public void done() {
        super.done();
        // 下一轮 prepare 原本就会清空此表。提前放开本轮节点，保留表容量和已生成的 Path。
        nodes.clear();
    }

    @Override
    protected double getFloorLevel(BlockPos pos) {
        // 平地搜索时减少逐格创建下方坐标。台阶、栅栏、水面等仍沿用原版高度判断。
        if (currentContext.level() instanceof MaidSearchRegion region && !isAmphibious()) {
            BlockPos below = cursor.setWithOffset(pos, Direction.DOWN);
            if (region.getBlockState(below).isCollisionShapeFullBlock(region, below)
                    && (!canFloat() || !region.getFluidState(pos).is(FluidTags.WATER))) {
                return pos.getY();
            }
        }
        return super.getFloorLevel(pos);
    }

    @Override
    public PathType getPathType(PathfindingContext pContext, int pX, int pY, int pZ) {
        return getMaidBlockPathTypeStatic(pContext, pX, pY, pZ);
    }

    @Override
    public int getNeighbors(Node[] outputArray, Node node) {
        int nodeId = super.getNeighbors(outputArray, node);
        nodeId = this.createClimbNode(nodeId, outputArray, node);
        if (stayDry) {
            for (int i = nodeId - 1; i >= 0; i--) {
                Node nodeAt = outputArray[i];
                cursor.set(nodeAt.x, nodeAt.y, nodeAt.z);
                if (!currentContext.getBlockState(cursor).getFluidState().isEmpty()
                        || !currentContext.getBlockState(cursor.move(Direction.DOWN)).getFluidState().isEmpty()) {
                    outputArray[i] = outputArray[--nodeId];
                }
            }
        }
        return nodeId;
    }

    // 将可爬行物加入寻路节点里头
    // 一般这些物体都是相连的，所以向上向下搜寻下
    protected int createClimbNode(int nodeId, Node[] nodes, Node origin) {
        // 只有在开启攀爬能力，才将梯子加入寻路节点里
        if (canClimb && this.mob instanceof EntityMaid maid) {
            // 向上搜寻
            cursor.set(origin.x, origin.y + 1, origin.z);
            if (isMaidCanClimbBlock(currentContext.getBlockState(cursor), cursor, maid)) {
                Node node = this.getNode(cursor);
                if (!node.closed) {
                    node.costMalus = 0;
                    node.type = PathType.WALKABLE;
                    if (nodeId + 1 < nodes.length) {
                        nodes[nodeId++] = node;
                    }
                }
            }
            // 向下搜寻
            cursor.set(origin.x, origin.y - 1, origin.z);
            if (isMaidCanClimbBlock(currentContext.getBlockState(cursor), cursor, maid)) {
                Node node = this.getNode(cursor);
                if (!node.closed) {
                    node.costMalus = 0;
                    node.type = PathType.WALKABLE;
                    if (nodeId + 1 < nodes.length) {
                        nodes[nodeId++] = node;
                    }
                }
            }
        }
        return nodeId;
    }

    private PathType getMaidBlockPathTypeStatic(PathfindingContext context, int x, int y, int z) {
        PathType pathType = getMaidBlockPathTypeRaw(context, x, y, z);
        if (pathType == PathType.OPEN && y >= context.level().getMinY() + 1) {
            return switch (getMaidBlockPathTypeRaw(context, x, y - 1, z)) {
                case OPEN, WATER, LAVA, WALKABLE -> PathType.OPEN;
                case FIRE -> PathType.FIRE;
                case DAMAGING -> PathType.DAMAGING;
                case STICKY_HONEY -> PathType.STICKY_HONEY;
                case POWDER_SNOW -> PathType.DAMAGE_CAUTIOUS;
                case DAMAGE_CAUTIOUS -> PathType.DAMAGE_CAUTIOUS;
                case TRAPDOOR -> PathType.TRAPDOOR;
                default -> {
                    PathfindingContext nearby = context.level() instanceof MaidSearchRegion region
                            ? region.neighbors(context, mob) : context;
                    yield checkNeighbourBlocks(nearby, x, y, z, PathType.WALKABLE);
                }
            };
        } else {
            return pathType;
        }
    }

    private PathType getMaidBlockPathTypeRaw(PathfindingContext context, int pX, int pY, int pZ) {
        BlockPos pos = cursor.set(pX, pY, pZ);
        if (home != null && home.distSqr(pos) >= homeRadiusSqr) {
            return PathType.BLOCKED;
        }

        BlockState blockState = context.getBlockState(pos);
        // 先检查方块是否在黑名单中
        if (blockState.is(TagBlock.MAID_AVOID_BLOCK)) {
            return PathType.DAMAGING;
        }

        PathType pathType;
        if (blockState.getBlock() instanceof FenceGateBlock) {
            pathType = blockState.getValue(FenceGateBlock.OPEN) ? PathType.DOOR_OPEN : PathType.DOOR_WOOD_CLOSED;
        } else if (canClimb && this.mob instanceof EntityMaid maid && isMaidCanClimbBlock(blockState, pos, maid)) {
            // 将楼梯视为可行走方块，便于后续将楼梯加入路径节点
            pathType = PathType.WALKABLE;
        } else {
            if (blockState.isAir()) return PathType.OPEN;
            pathType = context.getPathTypeFromState(pX, pY, pZ);
            // 判断目标方块的碰撞高度。有些半透明方块拥有超过 0.5（台阶）的高度，此时女仆是不能从其中穿过的，需要将其视为不可通行方块
            if (pathType != PathType.BLOCKED && !heightCheckExclusions(pathType)) {
                VoxelShape shape = blockState.getCollisionShape(context.level(), pos);
                if (shape.max(Direction.Axis.Y) > 0.5) pathType = PathType.BLOCKED;
            }
        }
        if (pathType == PathType.DOOR_WOOD_CLOSED && this.mob instanceof EntityMaid maid && !this.canOpenDoor(blockState.getBlock(), maid)) {
            pathType = PathType.DOOR_IRON_CLOSED;
        }
        return pathType;
    }

    private boolean heightCheckExclusions(PathType pathType) {
        return pathType == PathType.DOOR_OPEN || pathType == PathType.DOOR_WOOD_CLOSED;
    }

    private boolean canOpenDoor(Block block, EntityMaid maid) {
        if (block instanceof DoorBlock) {
            return maid.getConfigManager().isOpenDoor();
        }
        if (block instanceof FenceGateBlock) {
            return maid.getConfigManager().isOpenFenceGate();
        }
        return true;
    }

    public static boolean isMaidCanClimbBlock(BlockPos blockPos, EntityMaid maid) {
        Level level = maid.level;
        BlockState blockState = level.getBlockState(blockPos);
        return isMaidCanClimbBlock(blockState, blockPos, maid);
    }

    public static boolean isMaidCanClimbBlock(BlockState blockState, BlockPos blockPos, EntityMaid maid) {
        return CommonHooks.isLadder(blockState, maid.level, blockPos, maid);
    }
}
