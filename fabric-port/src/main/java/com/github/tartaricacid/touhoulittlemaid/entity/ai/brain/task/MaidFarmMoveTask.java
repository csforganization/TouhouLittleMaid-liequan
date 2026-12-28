package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.api.task.IFarmTask;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.entity.task.*;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.FieldCrops;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.SpecialCropManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

public class MaidFarmMoveTask extends MaidMoveToBlockTask {
    // 只在服务端选点时读写。每个世界最多记 256 条正在走的路线，不持有实体、区块或世界引用。
    private static final Map<ServerLevel, Long2ObjectLinkedOpenHashMap<Visit>> VISITS = new WeakHashMap<>();
    private record Visit(int worker, MaidBlockTarget target, long until) {}

    private static void noteTrip(ServerLevel level, EntityMaid maid, MaidBlockTarget target, long time) {
        var trips = VISITS.computeIfAbsent(level, key -> new Long2ObjectLinkedOpenHashMap<>(8));
        while (!trips.isEmpty() && (trips.size() >= 256 || trips.get(trips.firstLongKey()).until <= time)) {
            trips.removeFirst();
        }
        trips.putAndMoveToLast(target.currentBlockPosition().asLong(), new Visit(maid.getId(), target, time + 160));
    }

    private static boolean onTheWay(ServerLevel level, BlockPos pos) {
        var trips = VISITS.get(level);
        if (trips == null) return false;
        var visit = trips.get(pos.asLong());
        if (visit == null) return false;
        if (visit.until > level.getGameTime() && level.getEntity(visit.worker) instanceof EntityMaid farmer
                && farmer.isAlive() && farmer.canBrainMoving() && !farmer.guiOpening && farmer.getTask().getClass() == TaskNormalFarm.class
                && farmer.getBrain().getMemory(InitBrains.TARGET_POS).orElse(null) == visit.target) {
            var walk = farmer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
            if (walk != null && walk.getTarget() == visit.target.route()) return true;
        }
        trips.remove(pos.asLong());
        return false;
    }

    private final ArrayList<ItemStack> seeds = new ArrayList<>();
    private final ArrayList<Planting> planting = new ArrayList<>();
    private final BlockPos.MutableBlockPos cropCursor = new BlockPos.MutableBlockPos();
    private final IFarmTask task;
    private final boolean normal;
    private long lastCheck;
    private long nextRefill = Long.MAX_VALUE;
    private long stockRevision;
    private long nextVisit;
    private BlockPos lastCrop;
    @Nullable
    private LinkedHashMap<BlockPos, FailedPick> failed;

    private record FailedPick(BlockState state, long until) {}

    // 标为手采的作物未必支持空手交互。短时绕过没有变化的那一株，继续收别的菜。
    void failedPick(BlockPos pos, BlockState state, long time) {
        if (!normal) return;
        if (failed == null) failed = new LinkedHashMap<>();
        failed.put(pos.immutable(), new FailedPick(state, time + 100));
        if (failed.size() > 16) failed.pollFirstEntry();
        if (pos.equals(lastCrop)) lastCrop = null;
    }

    // 只在一轮同步搜索中保留。真正下种仍由任务复核真实库存、标签、位置和土壤。
    private record Planting(ItemStack seed, FieldCrops.Soil soil, @Nullable BlockState plant) {
        static Planting of(ItemStack seed) {
            var soil = FieldCrops.Soil.of(seed);
            var plant = seed.getItem() instanceof BlockItem item && soil != FieldCrops.Soil.TRELLIS_BLOCK
                    && !SpecialCropManager.getItemSeedHandlers().containsKey(item) ? item.getBlock().defaultBlockState() : null;
            return new Planting(seed, soil, plant);
        }

        boolean possible(IFarmTask task, EntityMaid maid, BlockPos base, BlockState ground, BlockPos pos, BlockState above) {
            if (soil != FieldCrops.Soil.CUSTOM && !soil.accepts(soil == FieldCrops.Soil.PADDY
                    || soil == FieldCrops.Soil.TRELLIS_BLOCK ? above : ground)) return false;
            if (plant == null) return task.canPlant(maid, base, ground, seed);
            return above.canBeReplaced() && !above.liquid() && plant.canSurvive(maid.level(), pos);
        }
    }

    public MaidFarmMoveTask(IFarmTask task, float movementSpeed) {
        super(movementSpeed, 2);
        this.task = task;
        normal = task.getClass() == TaskNormalFarm.class;
    }

    @Override
    boolean splitSearch() {
        return normal;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        if (maid.guiOpening || maid.getItemManager().holdingWorkItem()) return false;
        if (!normal) return super.checkExtraStartConditions(level, maid);
        if (continueWithoutDelay()) return true;
        // WALK_TARGET 存在时大脑不调用本方法。散步时间也算在空闲等待内，回来后最多补查一轮。
        long time = level.getGameTime();
        int elapsed = Math.clamp(time - lastCheck, 1, 240);
        lastCheck = time;
        if (checkRate(maid, elapsed)) return true;
        // 没有种子时原本要等 120～239 刻。仅库存变化后检查补货，闲置时不复扫盒袋或田地。
        if (time >= nextRefill && ((time + maid.getId()) & 3L) == 0
                && stockRevision != maid.getItemManager().backpackRevision()) {
            stockRevision = maid.getItemManager().backpackRevision();
            nextRefill = time + 12;
            if (!WorkInventory.peek(maid, maid.getAvailableInv(true), FieldCrops::possibleSeed, task::isSeed).isEmpty()) {
                return restartRate(maid);
            }
        }
        // 不把整块农田的搜索提到高频。上次作物从未成熟变为成熟时，提前唤醒原有搜索和可达性检查。
        if (lastCrop == null || time < nextVisit) return false;
        nextVisit = time + 30;
        if (!level.isLoaded(lastCrop) || !maid.isWithinHome(lastCrop)) {
            lastCrop = null;
            return false;
        }
        var state = level.getBlockState(lastCrop);
        if (state.getBlock() instanceof CropBlock crop) {
            if (!crop.isMaxAge(state)) return false;
        } else if (state.is(Blocks.RED_MUSHROOM) || state.is(Blocks.BROWN_MUSHROOM)) {
            // 沃土随机刻会原地把蘑菇换成菌落，保留同一个复查点。
            return false;
        } else if (FieldCrops.colony(state)) {
            if (!FieldCrops.mature(state)) return false;
        } else {
            lastCrop = null;
            return false;
        }
        var pos = lastCrop;
        lastCrop = null;
        if (!task.canHarvest(maid, pos, state) || !maid.canDestroyBlock(pos)) return false;
        return restartRate(maid);
    }

    @Override
    protected void start(ServerLevel level, EntityMaid maid, long time) {
        if (maid.guiOpening) return;
        if (failed != null) {
            failed.values().removeIf(entry -> time >= entry.until);
            if (failed.isEmpty()) failed = null;
        }
        if (!(task instanceof TaskMelon || task instanceof TaskGrass || task instanceof TaskSnow)) {
            var seen = new HashSet<ItemVariant>();
            WorkInventory.peek(maid, maid.getAvailableInv(true), normal ? FieldCrops::possibleSeed : null, stack -> {
                if (task.isSeed(stack) && seen.add(ItemVariant.of(stack))) seeds.add(stack);
                return false;
            });
        }
        try {
            if (normal) {
                for (var seed : seeds) planting.add(Planting.of(seed));
                nextRefill = seeds.isEmpty() ? time + 8 : Long.MAX_VALUE;
                stockRevision = maid.getItemManager().backpackRevision();
            }
            searchForDestination(level, maid, MaidBlockTarget.Kind.FARM);
            if (normal) {
                var target = maid.getBrain().getMemory(InitBrains.TARGET_POS).orElse(null);
                if (target != null) {
                    if (target instanceof MaidBlockTarget block && block.route() != block) noteTrip(level, maid, block, time);
                    lastCrop = target.currentBlockPosition().above();
                    nextVisit = time + 30 + Math.floorMod(maid.getId(), 7);
                }
            }
        } finally {
            seeds.clear();
            planting.clear();
        }
    }

    @Override
    @Nullable
    MaidWorkSections candidateSections(ServerLevel level, BlockPos center, int range, int height) {
        Predicate<BlockState> suitable;
        if (normal) {
            var soils = EnumSet.noneOf(FieldCrops.Soil.class);
            for (var entry : planting) soils.add(entry.soil);
            if (soils.contains(FieldCrops.Soil.CUSTOM)) return null;
            boolean paddy = soils.remove(FieldCrops.Soil.PADDY);
            boolean vine = soils.remove(FieldCrops.Soil.TRELLIS_BLOCK);
            var choices = soils.toArray(FieldCrops.Soil[]::new);
            Predicate<BlockState> ground = state -> {
                for (var soil : choices) if (soil.accepts(state)) return true;
                return false;
            };
            // 水稻和葡萄要求的水源、藤架都在上面一格，不能按普通土壤排除。
            Predicate<BlockState> crop = state -> !state.isAir() && (
                    paddy && FieldCrops.Soil.PADDY.accepts(state)
                    || vine && FieldCrops.Soil.TRELLIS_BLOCK.accepts(state)
                    || SpecialCropManager.getBlockCropHandlers().containsKey(state.getBlock())
                    || FieldCrops.specialHarvest(state)
                    || state.getBlock() instanceof CropBlock plant && plant.isMaxAge(state));
            return new MaidWorkSections(level, center, range, height + 1, height, ground, crop);
        } else if (task instanceof TaskGrass) {
            suitable = TaskGrass::isGrass;
        } else if (task instanceof TaskSnow) {
            suitable = state -> state.getBlock() instanceof SnowLayerBlock;
        } else if (task instanceof TaskCocoa) {
            suitable = state -> state.is(Blocks.COCOA) || !seeds.isEmpty() && state.is(BlockTags.JUNGLE_LOGS);
        } else if (task instanceof TaskMelon) {
            suitable = state -> state.is(Blocks.MELON) || state.is(Blocks.PUMPKIN) || FieldCrops.isCantaloupe(state);
        } else if (task instanceof TaskSugarCane) {
            suitable = state -> state.is(Blocks.SUGAR_CANE) || !seeds.isEmpty() && (state.is(BlockTags.DIRT) || state.is(BlockTags.SAND));
        } else {
            return null;
        }
        return new MaidWorkSections(level, center, range, height + 1, height, suitable);
    }

    @Override
    protected boolean shouldMoveTo(ServerLevel level, EntityMaid maid, BlockPos basePos) {
        return canWork(level, maid, basePos) && (!normal || !onTheWay(level, basePos));
    }

    private boolean canWork(ServerLevel level, EntityMaid maid, BlockPos basePos) {
        BlockPos cropPos = normal ? cropCursor.setWithOffset(basePos, 0, 1, 0) : basePos.above();
        BlockState cropState = level.getBlockState(cropPos);
        if (cropState.isAir() && seeds.isEmpty()) return false;
        if (failed != null && !cropState.isAir()) {
            var entry = failed.get(cropPos);
            // 数据包热重载能改变收割方式，BlockState 对象仍然是原来那一个。
            if (entry != null && entry.state == cropState && FieldCrops.handPick(cropState)) return false;
        }
        if (normal && cropState.getBlock() instanceof CropBlock crop && !crop.isMaxAge(cropState)
                && !SpecialCropManager.getBlockCropHandlers().containsKey(crop) && !FieldCrops.specialHarvest(cropState)
                && !cropState.canBeReplaced()) return false;
        if (!level.getWorldBorder().isWithinBounds(cropPos) || !maid.isWithinHome(cropPos)) return false;
        // 特殊种子无需假设土壤种类。范围内的空地先判能否种植，再查上方净空。
        boolean vacant = normal && cropState.isAir();
        if (vacant) {
            var choice = plantingAt(maid, basePos, level.getBlockState(basePos), cropPos, cropState);
            if (choice == null) return false;
            // 蘑菇和菌落只需一格净空。低矮菇架仍会经过站位、视线和实际下种复核。
            if (choice.soil == FieldCrops.Soil.MUSHROOM) return true;
        }
        if (task.checkCropPosAbove() && !(normal && (FieldCrops.specialHarvest(cropState) || FieldCrops.handPick(cropState)))) {
            BlockPos top = cropPos.above();
            if (!level.getBlockState(top).getCollisionShape(level, top).isEmpty()) return false;
        }
        if (vacant) return true;
        if (task.canHarvest(maid, cropPos, cropState)) return maid.canDestroyBlock(cropPos);
        if (seeds.isEmpty()) return false;
        BlockState baseState = level.getBlockState(basePos);
        if (normal) return plantingAt(maid, basePos, baseState, cropPos, cropState) != null;
        for (int i = 0; i < seeds.size(); i++) {
            if (task.canPlant(maid, basePos, baseState, seeds.get(i))) return true;
        }
        return false;
    }

    @Nullable
    private Planting plantingAt(EntityMaid maid, BlockPos base, BlockState ground, BlockPos crop, BlockState above) {
        for (int i = 0; i < planting.size(); i++) {
            var choice = planting.get(i);
            if (choice.possible(task, maid, base, ground, crop, above)) return choice;
        }
        return null;
    }

    private static boolean visible(EntityMaid maid, Vec3 eyes, BlockPos crop) {
        if (maid.getTask() instanceof TaskCocoa && maid.level().getBlockState(crop).is(BlockTags.JUNGLE_LOGS)) {
            return TaskCocoa.visibleFace(maid, crop, eyes) != null;
        }
        return MaidInteraction.visible(maid, eyes, crop);
    }

    static boolean inReach(EntityMaid maid, BlockPos crop, double distance) {
        return crop.closerToCenterThan(maid.getEyePosition(), distance) && maid.level().isLoaded(crop)
                && visible(maid, maid.getEyePosition(), crop);
    }

    @Override
    protected boolean withinReach(EntityMaid maid, BlockPos pos) {
        return (normal || task instanceof TaskCocoa) && inReach(maid, pos.above(), task.getCloseEnoughDist());
    }

    @Nullable
    @Override
    protected BlockPos destination(EntityMaid maid, MaidPathFindingBFS paths, BlockPos pos) {
        if (!normal && !(task instanceof TaskCocoa)) return super.destination(maid, paths, pos);
        BlockPos crop = pos.above();
        return paths.approach(crop, 3, feet -> {
            var eyes = Vec3.atBottomCenterOf(feet).add(0, maid.getEyeHeight(), 0);
            if (!crop.closerToCenterThan(eyes, task.getCloseEnoughDist() - 0.3)
                    || !maid.isWithinHome(feet) || !maid.level().isLoaded(feet)) return false;
            return maid.level().getFluidState(feet).isEmpty() && maid.level().getFluidState(feet.above()).isEmpty()
                    && visible(maid, eyes, crop);
        });
    }
}
