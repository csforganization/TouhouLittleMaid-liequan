package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.api.mixin.INavigationMixin;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation.MaidPathNavigation;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation.MaidUnderWaterPathNavigation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.navigation.AmphibiousPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathComputationType;
import org.jetbrains.annotations.Nullable;

@MaidManagerDef(alias = "navigationManager", exposeView = false)
public class MaidNavigationManager {
    private final MaidPathNavigation basicNavigation;
    private @Nullable AmphibiousPathNavigation waterNavigation;
    private final EntityMaid maid;
    private final Level level;
    private Mode mode = Mode.GROUND;

    public MaidNavigationManager(EntityMaid maid) {
        this.maid = maid;
        this.level = maid.level;
        // Mob 构造时已调用 EntityMaid.createNavigation。其他模组替换过导航时沿用原有回退。
        if (maid.getRawNavigation() instanceof MaidPathNavigation ground) {
            this.basicNavigation = ground;
        } else {
            this.basicNavigation = new MaidPathNavigation(maid, level);
            maid.setNavigation(basicNavigation);
        }
    }

    public void tick() {
        if (!level.isClientSide() && maid.isEffectiveAi()) {
            if (mode != Mode.WATER) {
                // 只在前方有长水面、水下被封顶或需要潜水接近目标时启用水下导航。
                boolean wet = maid.isInWater();
                boolean swim = wet && shouldStartOrStopSwim(5)
                        || maid.isUnderWater() && mayBeStuckUnderWater(maid.blockPosition())
                        || wet && targetingUnderWater();
                if (swim && switchToNavigation(Mode.WATER, getWaterNavigation())) {
                    maid.getSwimManager().setWantToSwim(true);
                    maid.getSwimManager().setReadyToLand(false);
                }
            } else {
                // 换气时路线可能在上岸前已被清空。落地后恢复地面导航，不打断当前路径或坐骑。
                PathNavigation water = getWaterNavigation();
                if (water.isDone() && !maid.isInWater() && maid.onGround()
                        && !maid.isPassenger() && maid.getRawNavigation() == water) {
                    resetNavigation();
                    return;
                }
                // 女仆当前正在使用水下寻路（不保证游泳的状态）
                // 如果满足使用水下寻路的附加条件，则不进行下面的判断（目标水下或者无法上浮），防止状态之间的闪烁
                boolean shouldUseWater = (maid.isInWater() && targetingUnderWater())
                        || (maid.isUnderWater() && (maid.getSwimManager().isGoingToBreath() || mayBeStuckUnderWater(maid.blockPosition())));
                // 要判断出水，需要当前存在路径
                BlockPos endPos = getEndPos(water);
                if (!shouldUseWater && endPos != null) {
                    if (!shouldStartOrStopSwim(2)) {
                        // 即将走到水中寻路的尽头，你的女仆是否还需要游泳呢？
                        if (!level.isWaterAt(endPos) && !level.isWaterAt(endPos.below())) {
                            // a：如果最终女仆是要上岸的，那么这时就没必要继续游泳了。立刻停止并切换到常规模式
                            if (switchToNavigation(Mode.GROUND, basicNavigation)) {
                                maid.getSwimManager().setReadyToLand(true);
                                maid.getSwimManager().setWantToSwim(false);
                            }
                        } else if (isWaterSurface(endPos)) {
                            // b：女仆最终来到了水面上
                            maid.getSwimManager().setWantToSwim(false);
                            maid.getSwimManager().setReadyToLand(false);
                        } else {
                            // c：仅仅是走到头了（
                            maid.getSwimManager().setWantToSwim(true);
                            maid.getSwimManager().setReadyToLand(false);
                        }
                    } else if (!maid.isInWater()) {
                        // b：女仆上岸了，立刻切换到常规寻路
                        if (switchToNavigation(Mode.GROUND, basicNavigation)) {
                            maid.getSwimManager().setWantToSwim(false);
                            maid.getSwimManager().setReadyToLand(false);
                        }
                    } else if (!maid.isUnderWater()) {
                        // 女仆半身入水（那貌似游泳就不大礼貌了）
                        maid.getSwimManager().setWantToSwim(false);
                    } else {
                        maid.getSwimManager().setWantToSwim(true);
                        maid.getSwimManager().setSwimTarget(endPos);
                    }
                } else if (endPos == null && maid.getSwimManager().isGoingToBreath()) {
                    // 有一种走完路径的特殊情况：女仆是想要去呼吸的。此时依然走的是水中寻路，但是应该取消游泳状态
                    maid.getSwimManager().setWantToSwim(false);
                } else if (shouldUseWater) {
                    // 当前满足游泳的条件（见上）
                    maid.getSwimManager().setWantToSwim(true);
                    // 没有走完路径，更新终点
                    if (endPos != null) {
                        maid.getSwimManager().setSwimTarget(endPos);
                    }
                }

            }
        }
        // 其他情况，如女仆进行一次传送，可能导致寻路中断，因此需要重新设置女仆是否要游泳
        if (mode != Mode.WATER) {
            maid.getSwimManager().setWantToSwim(false);
        }
    }

    private boolean targetingUnderWater() {
        // 判断 Target 是否在水下
        if (!maid.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
            return false;
        }
        return isUnderWater(maid
                .getBrain()
                .getMemory(MemoryModuleType.WALK_TARGET)
                .get()
                .getTarget()
                .currentBlockPosition()
        );
    }

    private boolean switchToNavigation(Mode mode, PathNavigation navigation) {
        PathNavigation currentNavigation = maid.getNavigation();
        if (currentNavigation.isDone()) {
            navigation.stop();
        } else {
            BlockPos end = getEndPos(currentNavigation);
            if (end == null) return false;
            Path path = navigation.createPath(end, 0);
            if (path == null || !path.canReach()) return false;
            double speed = ((INavigationMixin) currentNavigation).touhouLittleMaid$GetSpeedModifier();
            if (!navigation.moveTo(path, speed)) return false;
            // 切换后第一个路径点可能在身后，跳过它以免折返。
            path.advance();
        }
        // 换气会先停掉旧路径。即使没有路线要迁移，模式也必须和导航同步。
        maid.setNavigation(navigation);
        this.mode = mode;
        currentNavigation.stop();
        return true;
    }

    private boolean shouldStartOrStopSwim(int minimumDistance) {
        Path path = maid.getNavigation().getPath();
        if (path == null || path.isDone() || path.getNextNodeIndex() > path.getNodeCount() - minimumDistance) {
            return false;
        }
        for (int i = path.getNextNodeIndex(), c = 0; c < minimumDistance; c++, i++) {
            if (!level.isWaterAt(path.getNode(i).asBlockPos())) {
                return false;
            }
        }
        return true;
    }

    /**
     * 判断女仆是否可能被卡在水下（头顶方块）
     * 即判断在水中的女仆头顶有没有方块
     */
    private boolean mayBeStuckUnderWater(BlockPos pos) {
        return level.isWaterAt(pos) && !level.getBlockState(pos.above()).isPathfindable(PathComputationType.LAND);
    }

    public PathNavigation getBasicNavigation() {
        return basicNavigation;
    }

    public PathNavigation getWaterNavigation() {
        if (waterNavigation == null) {
            waterNavigation = new MaidUnderWaterPathNavigation(maid, level);
        }
        return waterNavigation;
    }

    public PathNavigation getAirSearchNavigation() {
        // 地面寻路从水柱顶部开始搜索，在封顶水道内可能根本到不了女仆所在的高度。
        return maid.isUnderWater() ? getWaterNavigation() : maid.getNavigation();
    }

    public boolean prepareAirPath(BlockPos target) {
        PathNavigation navigation = getAirSearchNavigation();
        Path path = navigation.createPath(target, 0);
        if (path == null || !path.canReach()) {
            return false;
        }
        if (navigation != maid.getNavigation()) {
            // 找到可达的呼吸点后才中断原路径，不把旧目的地带到水下。
            maid.getNavigation().stop();
            switchToNavigation(Mode.WATER, navigation);
            maid.getSwimManager().setReadyToLand(false);
        }
        return true;
    }

    public boolean isWaterSurface(BlockPos pos) {
        // 向上两层（主人浮在水上的话 target 可能是 -1Y 的），向上一层（寻路规则）
        return (level.isWaterAt(pos) && level.getBlockState(pos.above()).isAir())
                || (level.isWaterAt(pos.below()) && level.getBlockState(pos).isAir())
                || (level.isWaterAt(pos.above()) && level.getBlockState(pos.above(2)).isAir());
    }

    /**
     * 判断目标位置是否两格或更深
     */
    private boolean isUnderWater(BlockPos blockPos) {
        return level.isWaterAt(blockPos)
                && level.isWaterAt(blockPos.above())
                && level.isWaterAt(blockPos.above(2));
    }

    @Nullable
    public BlockPos getEndPos(PathNavigation navigation) {
        if (navigation.getPath() == null) {
            return null;
        }
        if (navigation.getPath().getEndNode() == null) {
            return null;
        }
        return navigation.getPath().getEndNode().asBlockPos();
    }

    public void resetNavigation() {
        maid.setNavigation(basicNavigation);
        basicNavigation.stop();
        if (waterNavigation != null) waterNavigation.stop();
        maid.getSwimManager().setWantToSwim(false);
        maid.getSwimManager().setReadyToLand(false);
        mode = Mode.GROUND;
    }

    public enum Mode {
        GROUND,
        WATER
    }
}
