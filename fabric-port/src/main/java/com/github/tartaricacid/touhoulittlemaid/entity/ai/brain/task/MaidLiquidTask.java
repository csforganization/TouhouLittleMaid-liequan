package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.BucketHand;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkGrip;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.CauldronSupply;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.util.CenterOffsetBlockPosSet;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.function.Predicate;

public final class MaidLiquidTask extends Behavior<EntityMaid> {
    private static final double REACH = 3.5;
    private static final double STAND_REACH_SQR = (REACH - 0.3) * (REACH - 0.3);
    private static final Direction[] HORIZONTAL = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    // 密集水面最多逐批检查 256 个源块。跨刻只记坐标顺序，所有区块、站位和可见性都重新读取。
    private static final int SOURCE_LIMIT = 256;
    private static final int POSITION_LIMIT = 4096;
    private record Search(BlockPos center, int radius, long last, Iterator<BlockPos> remaining) {}
    private Search search;
    private long nextSearch;
    private BlockPos liquid;
    private WalkTarget walk;
    private BucketHand hand;
    private boolean openingTap;
    private MaidBlockTarget drawTarget;
    private Item expected;
    private long nextAction;
    // 多个龙头都不可用时也能换到更远的一处。只在失败后短时记坐标，不持有区块或实体。
    private BlockPos receiver;
    private LinkedHashMap<BlockPos, Long> blocked;
    private long nextBasinScan;
    private long waitingUntil;

    // 只预计算两个固定的几何范围，按原来的由近及远顺序保存。地形、站位和视线始终读现场。
    private static final class BasinOffsets {
        static final BlockPos[] DRAW = offsets(false);
        static final BlockPos[] OPEN = offsets(true);

        private static BlockPos[] offsets(boolean fill) {
            var positions = new ArrayList<BlockPos>();
            var outlet = BlockPos.ZERO.above();
            for (var feet : BlockPos.withinManhattan(BlockPos.ZERO, 3, 3, 3)) {
                double x = feet.getX() + 0.5, y = feet.getY(), z = feet.getZ() + 0.5;
                if (BlockPos.ZERO.distToCenterSqr(x, y, z) < STAND_REACH_SQR
                        && (!fill || outlet.distToCenterSqr(x, y, z) < STAND_REACH_SQR)) {
                    positions.add(feet.immutable());
                }
            }
            return positions.toArray(BlockPos[]::new);
        }
    }

    public MaidLiquidTask() {
        super(Map.of(InitBrains.TARGET_POS, MemoryStatus.VALUE_ABSENT,
                MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT), 200);
    }

    private static boolean source(ServerLevel level, EntityMaid maid, BlockPos pos) {
        if (!level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos) || !maid.isWithinHome(pos)) return false;
        var state = level.getBlockState(pos);
        return isSource(state, maid.getBackpackManager().automation().rule(MaidAutomation.Mode.COLLECT))
                && (state.getBlock() instanceof LiquidBlock || CauldronSupply.canDraw(level, pos));
    }

    private static boolean isSource(BlockState state, MaidAutomation.Rule filter) {
        if (!(state.getBlock() instanceof LiquidBlock)) return full(state, filter);
        if (!(state.getBlock() instanceof BucketPickup)) return false;
        var fluid = state.getFluidState();
        return fluid.isSource() && fluid.getType().getBucket() != Items.AIR && filter.accepts(fluid.getType().getBucket());
    }

    private static boolean inRange(EntityMaid maid, BlockPos pos) {
        if (maid.hasHome()) return maid.isWithinHome(pos);
        var owner = maid.getOwner();
        return owner != null && owner.isAlive() && !owner.isSpectator() && owner.level() == maid.level()
                && pos.closerToCenterThan(owner.position(), maid.getHomeRadius());
    }

    static boolean approachingShore(EntityMaid maid) {
        // 到岸会清掉步行目标。仍在主人工作半径内时，先完成手上的一次交互。
        if (maid.getItemManager().collectingLiquid()) return inRange(maid, maid.blockPosition());
        var target = maid.getBrain().getMemory(InitBrains.TARGET_POS).orElse(null);
        return target instanceof MaidBlockTarget block && block.isLiquid()
                && maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).map(w -> w.getTarget() == block).orElse(false)
                && inRange(maid, block.currentBlockPosition());
    }

    private static boolean dry(ServerLevel level, EntityMaid maid, BlockPos feet) {
        if (!level.isLoaded(feet) || !level.getWorldBorder().isWithinBounds(feet) || !inRange(maid, feet)) return false;
        var state = level.getBlockState(feet);
        if (!state.getFluidState().isEmpty() || state.isCollisionShapeFullBlock(level, feet)) return false;
        var below = feet.below();
        var ground = level.getBlockState(below);
        return ground.getFluidState().isEmpty() && ground.isFaceSturdy(level, below, Direction.UP)
                && level.getFluidState(feet.above()).isEmpty()
                && level.noCollision(maid, maid.getBoundingBox().move(feet.getX() + 0.5 - maid.getX(),
                feet.getY() - maid.getY(), feet.getZ() + 0.5 - maid.getZ()));
    }

    private static Vec3 aim(BlockPos pos) {
        return new Vec3(pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5);
    }

    private static boolean covered(ServerLevel level, BlockPos pos) {
        var above = pos.above();
        var state = level.getBlockState(above);
        return !state.isAir() && !state.getBlock().hasDynamicShape() && state.isCollisionShapeFullBlock(level, above);
    }

    // 目标在液面中心下方 0.1 格。射线抵达顶面时，水平偏移严格小于半格才可提前判定被挡。
    // 侧面、低岸、台阶、动态碰撞箱等情况仍走原版射线。
    private static boolean crossesTop(double dy, double horizontal) {
        return dy > 1.001 && (dy - 0.9) * 4.99 > horizontal;
    }

    private static boolean canReach(ServerLevel level, EntityMaid maid, BlockPos pos) {
        if (!pos.closerToCenterThan(maid.position(), REACH)) return false;
        var eye = maid.getEyePosition();
        var horizontal = Math.max(Math.abs(eye.x - (pos.getX() + 0.5)), Math.abs(eye.z - (pos.getZ() + 0.5)));
        return !(crossesTop(eye.y - pos.getY(), horizontal) && covered(level, pos)) && MaidInteraction.visible(maid, eye, pos, aim(pos));
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        long time = level.getGameTime();
        // 同一批载入的收集者错开首次开阀，后续装桶和放水的实际间隔不变。
        if (nextSearch == 0) nextSearch = time + Math.floorMod(maid.getId(), 8);
        if (time < nextSearch || WorkHand.busy(maid) || !maid.canBrainMoving() || maid.getSwimManager().isGoingToBreath()
                || !inRange(maid, maid.blockPosition()) || maid.isInWater() || maid.isInLava()) return false;
        // 出生、跳跃后尚未落地时地面导航不能建路。此时不能把最近的龙头记成受阻并跑去别处。
        if (!maid.onGround()) {
            nextSearch = time + maid.getRandom().nextIntBetweenInclusive(3, 6);
            return false;
        }
        nextSearch = time + 20 + maid.getRandom().nextInt(10);
        return !WorkInventory.peekItem(maid, maid.getAvailableInv(true), Items.BUCKET).isEmpty();
    }

    private void approach(EntityMaid maid, BlockPos pos, BlockPos feet) {
        liquid = pos.immutable();
        var target = new MaidBlockTarget(feet, MaidBlockTarget.Kind.LIQUID);
        walk = new WalkTarget(target, 0.6f, 0);
        maid.getBrain().setMemory(InitBrains.TARGET_POS, target);
        maid.getBrain().setMemory(MemoryModuleType.WALK_TARGET, walk);
    }

    private static boolean full(BlockState state, MaidAutomation.Rule filter) {
        var bucket = CauldronSupply.filledBucket(state);
        return bucket != Items.AIR && filter.accepts(bucket);
    }

    private static Item bucketAt(ServerLevel level, EntityMaid maid, BlockPos pos, MaidAutomation.Rule filter) {
        if (!level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos) || !inRange(maid, pos)) return Items.AIR;
        var state = level.getBlockState(pos);
        var bucket = CauldronSupply.filledBucket(state);
        if (bucket == Items.AIR) {
            var outlet = pos.above();
            if (!inRange(maid, outlet)) return Items.AIR;
            bucket = CauldronSupply.supply(level, outlet);
            if (bucket == Items.AIR || !state.is(Blocks.CAULDRON)
                    && !(bucket == Items.WATER_BUCKET && state.is(Blocks.WATER_CAULDRON))) return Items.AIR;
        }
        return filter.accepts(bucket) && CauldronSupply.canDraw(level, pos) ? bucket : Items.AIR;
    }

    private void skipBasin(long time) {
        if (blocked == null) blocked = new LinkedHashMap<>(4);
        blocked.putLast(receiver, time + 100);
        if (blocked.size() > 16) blocked.pollFirstEntry();
        receiver = null;
        nextBasinScan = waitingUntil = 0;
        nextSearch = time + 6;
    }

    private static boolean room(EntityMaid maid, Item bucket) {
        return !WorkInventory.exchangeOne(maid, maid.getAvailableInv(false), Items.BUCKET,
                new ItemStack(bucket), true).isEmpty();
    }

    private boolean tryBasin(ServerLevel level, EntityMaid maid, MaidAutomation.Rule filter, long time) {
        if (receiver != null && bucketAt(level, maid, receiver, filter) == Items.AIR) {
            receiver = null;
            nextBasinScan = waitingUntil = 0;
        }
        if (receiver == null) {
            if (time < nextBasinScan || !filter.accepts(Items.WATER_BUCKET) && !filter.accepts(Items.LAVA_BUCKET)) return false;
            nextBasinScan = time + 60 + Math.floorMod(maid.getId(), 7);
            if (blocked != null) {
                while (!blocked.isEmpty() && blocked.firstEntry().getValue() <= time) blocked.pollFirstEntry();
                if (blocked.isEmpty()) blocked = null;
                else nextBasinScan = Math.min(nextBasinScan, blocked.firstEntry().getValue());
            }
            var center = maid.hasHome() ? maid.getHomePosition() : maid.getOwner().blockPosition();
            int radius = Math.clamp(maid.getHomeRadius(), 1, 64);
            Predicate<BlockPos> usable = pos -> (blocked == null || !blocked.containsKey(pos))
                    && bucketAt(level, maid, pos, filter) != Items.AIR;
            receiver = CauldronSupply.receiver(level, center, radius, 2, maid.position(), usable);
            if (receiver == null) {
                receiver = CauldronSupply.nearestFull(level, center, radius, 2, maid.position(), state -> full(state, filter), usable);
            }
            if (receiver == null) return false;
        }
        var outlet = receiver.above();
        boolean fill = CauldronSupply.filledBucket(level.getBlockState(receiver)) == Items.AIR;
        if (fill && CauldronSupply.open(level, outlet)) {
            // 玩家或另一名女仆已经开阀，只等本次放水，不能右键把它关掉。
            if (waitingUntil == 0) waitingUntil = time + 45;
            if (time < waitingUntil) {
                nextSearch = time + 8;
                return true;
            }
        }
        if (fill && waitingUntil != 0) {
            // 断水、手动关阀或水已经被取走。短暂避开此点，仍可寻找其他来源。
            skipBasin(time);
            return false;
        }
        waitingUntil = 0;
        if (canReach(level, maid, receiver) && (!fill || canReach(level, maid, outlet))) {
            useBasin(level, maid, filter, time);
            return true;
        }
        // 先在锅旁找能同时看见阀门和接水锅的干燥站位，封死的龙头无需展开整个工作区。
        // 所有站位共用一次带节点上限的导航，走不到时下一轮再检查别处。
        var stands = new LinkedHashSet<BlockPos>();
        var basinTarget = aim(receiver);
        var tapTarget = fill ? aim(outlet) : null;
        double eyeHeight = maid.getEyeHeight();
        var feet = new BlockPos.MutableBlockPos();
        for (var offset : fill ? BasinOffsets.OPEN : BasinOffsets.DRAW) {
            feet.setWithOffset(receiver, offset);
            if (!dry(level, maid, feet)) continue;
            var eye = new Vec3(feet.getX() + 0.5, feet.getY() + eyeHeight, feet.getZ() + 0.5);
            if (MaidInteraction.visible(maid, eye, receiver, basinTarget)
                    && (tapTarget == null || MaidInteraction.visible(maid, eye, outlet, tapTarget))) {
                stands.add(feet.immutable());
            }
        }
        if (MaidPathFindingBFS.mayApproach(level, maid, stands)) {
            // 没有站位的密室不必反复模拟取桶和拆盒。仍在寻路和开阀之前确认能装下。
            var bucket = fill ? CauldronSupply.supply(level, outlet) : CauldronSupply.filledBucket(level.getBlockState(receiver));
            if (!room(maid, bucket)) {
                nextSearch = time + 40;
                return true;
            }
            var path = maid.getNavigation().createPath(stands, 0);
            if (path != null && path.canReach() && stands.contains(path.getTarget())) {
                approach(maid, receiver, path.getTarget());
                return true;
            }
        }
        skipBasin(time);
        return false;
    }

    private void useBasin(ServerLevel level, EntityMaid maid, MaidAutomation.Rule filter, long time) {
        var bucket = bucketAt(level, maid, receiver, filter);
        if (bucket == Items.AIR) {
            skipBasin(time);
        } else if (CauldronSupply.filledBucket(level.getBlockState(receiver)) == bucket) {
            prepare(maid, receiver, bucket, time);
            waitingUntil = 0;
        } else {
            var outlet = receiver.above();
            if (CauldronSupply.open(level, outlet)) {
                waitingUntil = time + 45;
                nextSearch = time + 8;
                return;
            }
            if (!room(maid, bucket)) {
                nextSearch = time + 40;
                return;
            }
            // 开阀也要真正腾出主手，等挥手结束再取回原装备。收桶仍按独立的取液阶段执行。
            if (!WorkGrip.draw(maid, ItemStack.EMPTY, 0)) {
                nextSearch = time + 40;
                return;
            }
            maid.getLookControl().setLookAt(Vec3.atCenterOf(outlet));
            try {
                var result = MaidInteraction.use(maid, outlet, ItemStack.EMPTY, false);
                WorkGrip.afterUse(maid, ItemStack.EMPTY, result);
                if (!CauldronSupply.open(level, outlet)) {
                    skipBasin(time);
                    return;
                }
                WorkHand.swing(maid, InteractionHand.MAIN_HAND);
                openingTap = true;
            } finally {
                if (!openingTap) WorkGrip.release(maid);
            }
            // 出水仍按酒馆的计划刻完成，女仆稍后再拿桶，不缩短原有的 30 刻。
            waitingUntil = time + 45;
            int delay = maid.getRandom().nextIntBetweenInclusive(30, 34);
            nextSearch = time + delay;
            maid.getItemManager().waitForTap(delay + 1);
        }
    }

    @Override
    protected void start(ServerLevel level, EntityMaid maid, long time) {
        // 对准液面即可装桶。站在岸上时优先直接取水，不给导航下达指向液体的指令。
        var filter = maid.getBackpackManager().automation().rule(MaidAutomation.Mode.COLLECT);
        var previous = search;
        search = null;
        if (tryBasin(level, maid, filter, time)) return;
        var nearby = new MaidWorkSections(level, maid.blockPosition(), 3, 2, 2, state -> isSource(state, filter));
        if (!nearby.isEmpty()) {
            for (var pos : BlockPos.withinManhattan(maid.blockPosition(), 3, 2, 3)) {
                var state = nearby.matchingState(pos, 0);
                if (state == null || !level.getWorldBorder().isWithinBounds(pos)
                        || !inRange(maid, pos) || !canReach(level, maid, pos)) continue;
                if (!(state.getBlock() instanceof LiquidBlock) && !CauldronSupply.canDraw(level, pos)) continue;
                prepare(maid, pos, filled(state), time);
                return;
            }
        }
        int range = Math.clamp(maid.getHomeRadius(), 1, 64);
        BlockPos center = maid.hasHome() ? maid.getHomePosition() : maid.getOwner().blockPosition();
        Iterator<BlockPos> pending;
        if (previous != null && previous.radius == range && time - previous.last <= 40
                && previous.center.closerThan(center, Math.max(1, range / 4))) {
            center = previous.center;
            pending = previous.remaining;
        } else {
            center = center.immutable();
            pending = BlockPos.withinManhattan(center, range, 2, range).iterator();
        }
        MaidPathFindingBFS paths = null;
        // 远处的炼药锅已按工作点筛过。不能再为同一口隔墙的锅展开整片水域的寻路。
        var sources = new MaidWorkSections(level, center, range, 2, 2,
                state -> state.getBlock() instanceof LiquidBlock && isSource(state, filter));
        if (sources.isEmpty()) return;
        CenterOffsetBlockPosSet checked = null;
        var feet = new BlockPos.MutableBlockPos();
        int tested = 0;
        double eyeHeight = maid.getEyeHeight();
        try {
            for (int i = 0; pending.hasNext(); i++) {
                if (i >= POSITION_LIMIT || tested >= SOURCE_LIMIT) {
                    search = new Search(center, range, time, pending);
                    nextSearch = time + 2 + Math.floorMod(maid.getId(), 3);
                    return;
                }
                var pos = pending.next();
                var state = sources.matchingState(pos, 0);
                if (state == null || !level.getWorldBorder().isWithinBounds(pos) || !inRange(maid, pos)) continue;
                tested++;
                // 岸高可能与液面不同。先找离边沿稍远的立足点，再尝试紧邻水面的格子。
                Vec3 target = null;
                boolean checkRoof = true;
                boolean roof = false;
                for (int distance = 2; distance >= 1; distance--) {
                    int highest = 1;
                    for (var direction : HORIZONTAL) {
                        int x = pos.getX() + direction.getStepX() * distance;
                        int z = pos.getZ() + direction.getStepZ() * distance;
                        // 三个高度的头、脚或脚下均包含液面这一层，流动液体也不能站立。
                        if (Math.abs(x - center.getX()) <= range && Math.abs(z - center.getZ()) <= range
                                && sources.knownFluid(x, pos.getY(), z)) continue;
                        // 开阔水面中间没有干岸，跳过遮挡查询和大范围站位表的分配。
                        if (checkRoof) {
                            roof = covered(level, pos);
                            checkRoof = false;
                        }
                        while (roof && highest >= -1 && crossesTop(eyeHeight + highest, distance)) highest--;
                        if (highest < -1) break;
                        if (checked == null) checked = new CenterOffsetBlockPosSet(range + 3, 4, range + 3,
                                center.getX(), center.getY(), center.getZ());
                        for (int dy = highest; dy >= -1; dy--) {
                            feet.set(x, pos.getY() + dy, z);
                            // 同一片水面共用候选格。落脚和寻路失败可排除该格，视线失败只适用于这个水源。
                            if (checked.isVis(feet)) continue;
                            if (!dry(level, maid, feet)) {
                                checked.markVis(feet);
                                continue;
                            }
                            var eye = new Vec3(x + 0.5, feet.getY() + eyeHeight, z + 0.5);
                            if (target == null) target = aim(pos);
                            if (!MaidInteraction.visible(maid, eye, pos, target)) continue;
                            if (paths == null) {
                                paths = new MaidPathFindingBFS(maid.getNavigation().getNodeEvaluator(), level, maid, center, range, 7);
                            }
                            if (!paths.canPathReach(feet)) {
                                checked.markVis(feet);
                                continue;
                            }
                            approach(maid, pos, feet);
                            return;
                        }
                    }
                }
            }
        } finally {
            if (paths != null) paths.finish();
        }
    }

    @Override
    protected boolean canStillUse(ServerLevel level, EntityMaid maid, long time) {
        if (openingTap) return WorkGrip.ready(maid) && WorkHand.swinging(maid);
        if (hand != null) return holding(level, maid, time);
        if (walk == null || WorkHand.busy(maid) || !maid.canBrainMoving() || !maid.getBrain().isActive(Activity.WORK)
                || maid.getSwimManager().isGoingToBreath() || !inRange(maid, liquid)
                || (receiver == null ? !source(level, maid, liquid) : !level.isLoaded(receiver))
                || maid.getBrain().getMemory(InitBrains.TARGET_POS).orElse(null) != walk.getTarget()) return false;
        var current = maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        if (current != null && current != walk) return false;
        if (receiver != null) {
            var filter = maid.getBackpackManager().automation().rule(MaidAutomation.Mode.COLLECT);
            if ((time & 7) == 0 && bucketAt(level, maid, receiver, filter) == Items.AIR) return false;
            if (!maid.isInWater() && !maid.isInLava() && canReach(level, maid, receiver)
                    && (CauldronSupply.filledBucket(level.getBlockState(receiver)) != Items.AIR
                    || canReach(level, maid, receiver.above()))) {
                stopWalking(maid, time);
                useBasin(level, maid, filter, time);
                return openingTap || hand != null;
            }
        } else if (!maid.isInWater() && !maid.isInLava() && canReach(level, maid, liquid)) {
            var pos = liquid;
            stopWalking(maid, time);
            prepare(maid, pos, filled(level.getBlockState(pos)), time);
            return hand != null;
        }
        if (current == walk && dry(level, maid, walk.getTarget().currentBlockPosition())) return true;
        if (receiver != null) skipBasin(time);
        return false;
    }

    @Override
    protected void stop(ServerLevel level, EntityMaid maid, long time) {
        stopWalking(maid, time);
        if (openingTap) {
            openingTap = false;
            WorkGrip.release(maid);
        }
        if (hand == null) return;
        hand.finish(maid);
        if (maid.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null) == drawTarget) {
            maid.getBrain().eraseMemory(MemoryModuleType.LOOK_TARGET);
        }
        nextSearch = time + maid.getRandom().nextIntBetweenInclusive(5, 8);
        drawTarget = null;
        hand = null;
        expected = null;
    }

    private void stopWalking(EntityMaid maid, long time) {
        if (walk == null) return;
        var brain = maid.getBrain();
        if (brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == walk) {
            if (receiver != null && timedOut(time)) skipBasin(time);
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            maid.getNavigation().stop();
        }
        if (brain.getMemory(InitBrains.TARGET_POS).orElse(null) == walk.getTarget()) {
            brain.eraseMemory(InitBrains.TARGET_POS);
        }
        walk = null;
        liquid = null;
    }

    private static Item filled(BlockState state) {
        return state.getBlock() instanceof LiquidBlock ? state.getFluidState().getType().getBucket()
                : CauldronSupply.filledBucket(state);
    }

    private void prepare(EntityMaid maid, BlockPos pos, Item bucket, long time) {
        hand = BucketHand.take(maid, bucket);
        if (hand == null) {
            nextSearch = time + 40;
            return;
        }
        drawTarget = new MaidBlockTarget(pos, MaidBlockTarget.Kind.LIQUID);
        maid.getBrain().setMemory(MemoryModuleType.LOOK_TARGET, drawTarget);
        maid.getLookControl().setLookAt(aim(pos));
        expected = bucket;
        nextAction = time + maid.getRandom().nextIntBetweenInclusive(7, 11);
    }

    private boolean holding(ServerLevel level, EntityMaid maid, long time) {
        if (!maid.getItemManager().holdingBucket() || !maid.canBrainMoving() || maid.isUsingItem()
                || maid.guiOpening || !maid.getBrain().isActive(Activity.WORK)
                || maid.getSwimManager().isGoingToBreath() || maid.isInWater() || maid.isInLava()) return false;
        // 等待时不反复拆盒、试装或发射视线。仅在真正出手时按现场重新检查。
        if (time < nextAction) return true;
        if (expected == null) return false;
        var pos = drawTarget.currentBlockPosition();
        if (!hand.holding(maid) || !inRange(maid, pos) || !inRange(maid, maid.blockPosition())
                || !source(level, maid, pos) || !canReach(level, maid, pos)
                || filled(level.getBlockState(pos)) != expected || !hand.room(maid, expected)
                || !draw(level, maid, pos, hand)) return false;
        expected = null;
        nextAction = time + maid.getRandom().nextIntBetweenInclusive(8, 12);
        return true;
    }

    /** 保留供外部单次交互使用的入口。日常收集由上面的行为分阶段执行。 */
    public static boolean collect(ServerLevel level, EntityMaid maid, BlockPos pos) {
        if (maid.guiOpening || !source(level, maid, pos) || !canReach(level, maid, pos)) return false;
        var hand = BucketHand.take(maid, filled(level.getBlockState(pos)));
        if (hand == null) return false;
        try {
            return draw(level, maid, pos, hand);
        } finally {
            hand.finish(maid);
        }
    }

    private static boolean draw(ServerLevel level, EntityMaid maid, BlockPos pos, BucketHand hand) {
        var state = level.getBlockState(pos);
        var block = state.getBlock() instanceof BucketPickup pickup ? pickup : null;
        // 玩家代理可能原地消耗参数。拒绝交互时保留真实主手的空桶。
        var result = block == null ? MaidInteraction.use(maid, pos, maid.equippedMainHand().copy(), false)
                : block.pickupBlock(maid, level, pos, state);
        if (result.isEmpty() || result.is(Items.BUCKET)) return false;
        hand.fill(maid, result);
        MaidActivityRewards.onWork(maid);
        maid.getLookControl().setLookAt(aim(pos));
        if (block != null) {
            block.getPickupSound().ifPresent(sound -> maid.playSound(sound, 1, 1));
            level.gameEvent(maid, GameEvent.FLUID_PICKUP, pos);
        }
        return true;
    }
}
