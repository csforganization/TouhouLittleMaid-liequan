package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.init.InitPoi;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.google.common.collect.ImmutableMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.LinkedHashSet;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** 床头、野餐垫中心、娱乐和棋盘家具共用的寻路与入座检查。 */
public abstract class MaidFurniture extends MaidCheckRateTask {
    private final PoiType type;
    private final BiPredicate<ServerLevel, BlockEntity> occupied;
    private final float speed;
    private final double reach;
    private final int stopDistance;
    @Nullable private BlockPos blocked;
    private long retry;

    protected MaidFurniture(float speed, int distance, PoiType type, BiPredicate<ServerLevel, BlockEntity> occupied) {
        super(ImmutableMap.of(MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT,
                InitBrains.TARGET_POS, MemoryStatus.VALUE_ABSENT));
        this.type = type;
        this.occupied = occupied;
        this.speed = speed;
        // 野餐垫为五格宽，保留原有的入座距离。
        this.reach = type == InitPoi.HOME_MEAL_BLOCK ? Math.sqrt((double) distance * distance * distance) : distance;
        this.stopDistance = type == InitPoi.HOME_MEAL_BLOCK ? 2 : 1;
        setMaxCheckRate(10);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        if (!super.checkExtraStartConditions(level, maid) || !maid.canBrainMoving() || WorkHand.busy(maid)) return false;
        if (blocked != null && level.getGameTime() >= retry) blocked = null;
        var pos = nearest(level, maid, type, occupied, blocked);
        if (pos == null) return false;
        if (MaidBlockTarget.inReach(maid, pos, reach)) {
            maid.getBrain().setMemory(InitBrains.TARGET_POS, new BlockPosTracker(pos));
            return true;
        }
        setNextCheckTickCount(maid.getRandom().nextIntBetweenInclusive(5, 9));
        if (!maid.onGround() && !maid.isInWater()) return false;
        // 远处保留原版走近行为。近处隔墙时，改找能看到家具的落脚点，避免原地反复停下。
        if (pos.closerToCenterThan(maid.position(), reach)) {
            var stand = detour(level, maid, pos);
            if (stand == null) {
                skip(maid, pos, level.getGameTime());
                return false;
            }
            BehaviorUtils.setWalkAndLookTargetMemories(maid, stand, speed, 0);
        } else {
            BehaviorUtils.setWalkAndLookTargetMemories(maid, pos, speed, stopDistance);
        }
        return false;
    }

    private void skip(EntityMaid maid, BlockPos pos, long time) {
        blocked = pos.immutable();
        retry = time + maid.getRandom().nextIntBetweenInclusive(60, 90);
    }

    @Nullable
    private BlockPos detour(ServerLevel level, EntityMaid maid, BlockPos pos) {
        var stands = new LinkedHashSet<BlockPos>();
        int r = Math.min(3, (int) Math.ceil(reach));
        for (var feet : BlockPos.withinManhattan(pos, r, 1, r)) {
            var bottom = Vec3.atBottomCenterOf(feet);
            if (!pos.closerToCenterThan(bottom, reach - 0.15) || !level.isLoaded(feet)
                    || !maid.isWithinHome(feet) || !level.getWorldBorder().isWithinBounds(feet)
                    || !level.getFluidState(feet).isEmpty() || !level.getFluidState(feet.above()).isEmpty()) continue;
            var under = feet.below();
            if (!level.getBlockState(under).isFaceSturdy(level, under, Direction.UP)
                    || !level.noBlockCollision(maid, maid.getBoundingBox().move(bottom.subtract(maid.position())))) continue;
            if (MaidInteraction.visible(maid, bottom.add(0, maid.getEyeHeight(), 0), pos)) stands.add(feet.immutable());
        }
        if (!MaidPathFindingBFS.mayApproach(level, maid, stands)) return null;
        var path = maid.getNavigation().createPath(stands, 0);
        return path != null && path.canReach() && stands.contains(path.getTarget()) ? path.getTarget() : null;
    }

    @Override
    protected void start(ServerLevel level, EntityMaid maid, long time) {
        var brain = maid.getBrain();
        var target = brain.getMemory(InitBrains.TARGET_POS).orElse(null);
        if (target == null) return;
        var pos = target.currentBlockPosition();
        brain.eraseMemory(InitBrains.TARGET_POS);
        if (!level.isLoaded(pos) || !maid.isWithinHome(pos) || WorkHand.busy(maid) || !maid.canBrainMoving()
                || !MaidBlockTarget.inReach(maid, pos, reach)) return;
        var block = level.getBlockEntity(pos);
        if (block == null || block.isRemoved() || !type.is(block.getBlockState()) || occupied.test(level, block)) return;
        use(level, maid, pos, block.getBlockState());
        if (!maid.isPassenger() && !maid.isSleeping()) skip(maid, pos, time);
    }

    protected abstract void use(ServerLevel level, EntityMaid maid, BlockPos pos, BlockState state);

    @Nullable
    static BlockPos nearest(ServerLevel level, EntityMaid maid, PoiType type,
                            BiPredicate<ServerLevel, BlockEntity> occupied, @Nullable BlockPos skip) {
        var center = maid.getBrainSearchPos();
        var origin = maid.blockPosition();
        int range = Math.clamp(maid.getHomeRadius(), 0, 64);
        // 先查脚下的区块。找到近处座位后，跳过整个区块都比它更远的储物区。
        int minX = (center.getX() - range) >> 4, maxX = (center.getX() + range) >> 4;
        int minZ = (center.getZ() - range) >> 4, maxZ = (center.getZ() + range) >> 4;
        int startX = Math.clamp(origin.getX() >> 4, minX, maxX);
        int startZ = Math.clamp(origin.getZ() >> 4, minZ, maxZ);
        Search search = null;
        for (int row = minZ; row <= maxZ; row++) {
            int z = row == minZ ? startZ : row == startZ ? minZ : row;
            for (int col = minX; col <= maxX; col++) {
                int x = col == minX ? startX : col == startX ? minX : col;
                if (search != null && search.best != null) {
                    int dx = distanceToChunk(x, origin.getX()), dz = distanceToChunk(z, origin.getZ());
                    if (dx * dx + dz * dz >= search.distance) continue;
                }
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null || chunk.getBlockEntities().isEmpty()) continue;
                if (search == null) search = new Search(level, maid, type, occupied, skip, center, range);
                // 小屋直接看方块实体。仓库先用调色板和内存中已有的兴趣点缩小范围。
                if (chunk.getBlockEntities().size() > 64) search.dense(chunk);
                else search.scan(chunk);
                if (search.distance == 0) return search.best;
            }
        }
        return search == null ? null : search.best;
    }

    private static int distanceToChunk(int chunk, int pos) {
        int begin = chunk << 4;
        return Math.max(0, Math.max(begin - pos, pos - (begin + 15)));
    }

    /** 只活在一次查找中。空地不创建，结束时不保留区块、方块实体或世界。 */
    private static final class Search {
        private final ServerLevel level;
        private final EntityMaid maid;
        private final PoiType type;
        private final BiPredicate<ServerLevel, BlockEntity> occupied;
        @Nullable private final BlockPos skip;
        private final BlockPos center;
        private final int range;
        @Nullable private BlockPos best;
        private double distance = Double.MAX_VALUE;

        Search(ServerLevel level, EntityMaid maid, PoiType type, BiPredicate<ServerLevel, BlockEntity> occupied,
               @Nullable BlockPos skip, BlockPos center, int range) {
            this.level = level;
            this.maid = maid;
            this.type = type;
            this.occupied = occupied;
            this.skip = skip;
            this.center = center;
            this.range = range;
        }

        void dense(LevelChunk chunk) {
            var at = chunk.getPos();
            Predicate<BlockState> matches = type::is;
            for (int y = (center.getY() - range) >> 4; y <= (center.getY() + range) >> 4; y++) {
                int index = level.getSectionIndexFromSectionY(y);
                if (index < 0 || index >= chunk.getSections().length) continue;
                var section = chunk.getSection(index);
                if (section.hasOnlyAir() || !section.maybeHas(matches)) continue;
                // get 不读磁盘，未就绪的区域按实际家具查找。记录可能早于桌椅拆除，只信当前方块实体。
                var points = level.getPoiManager().get(SectionPos.asLong(at.x(), y, at.z()));
                if (points == null || points.isEmpty() || !points.get().isValid()) {
                    scan(chunk);
                    return;
                }
                var records = points.get().byType.get(BuiltInRegistries.POINT_OF_INTEREST_TYPE.wrapAsHolder(type));
                if (records == null) continue;
                for (var record : records) {
                    var block = chunk.getBlockEntities().get(record.getPos());
                    if (block != null) consider(block);
                }
            }
        }

        void scan(LevelChunk chunk) {
            for (var block : chunk.getBlockEntities().values()) consider(block);
        }

        private void consider(BlockEntity block) {
            if (block.isRemoved() || !type.is(block.getBlockState())) return;
            var pos = block.getBlockPos();
            double d = pos.distSqr(maid.blockPosition());
            if (d >= distance || pos.equals(skip) || center.distSqr(pos) > range * range || !maid.isWithinHome(pos)
                    || !level.getWorldBorder().isWithinBounds(pos) || occupied.test(level, block)) return;
            best = pos;
            distance = d;
        }
    }
}
