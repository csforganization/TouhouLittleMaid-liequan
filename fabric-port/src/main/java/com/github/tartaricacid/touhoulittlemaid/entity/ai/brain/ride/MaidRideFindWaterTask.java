package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.ride;

import com.github.tartaricacid.touhoulittlemaid.api.entity.fishing.IFishingType;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidCheckRateTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidWorkSections;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.fishing.DefaultFishingType;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.fishing.FishingTypeManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.MaidFishingHook;
import com.google.common.collect.ImmutableMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class MaidRideFindWaterTask extends MaidCheckRateTask {
    private static final int MAX_DELAY_TIME = 100;

    private final int verticalSearchRange;
    private final int searchRange;

    protected int verticalSearchStart;
    private IFishingType fishingType = null;
    private BlockPos waterPos = null;

    public MaidRideFindWaterTask(int searchRange, int verticalSearchRange) {
        super(ImmutableMap.of());
        this.searchRange = searchRange;
        this.verticalSearchRange = verticalSearchRange;
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        return owner.isPassenger() && super.checkExtraStartConditions(worldIn, owner)
                && owner.fishing == null && !WorkHand.busy(owner);
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        ItemStack mainHandItem = maid.getMainHandItem();
        this.fishingType = FishingTypeManager.getFishingType(mainHandItem);

        if (!this.fishingType.isFishingRod(mainHandItem)) {
            waterPos = null;
            setNextCheckTickCount(10);
            return;
        }
        if (waterPos == null || !canCast(worldIn, maid, mainHandItem, waterPos)) {
            // 换座、移动船只或钓点被遮挡时立即重选，抛竿前仍会复核。
            waterPos = null;
            searchForDestination(worldIn, maid, mainHandItem);
            if (waterPos == null) setNextCheckTickCount(40 + maid.getRandom().nextInt(20));
            return;
        }
        Vec3 centerPos = Vec3.atCenterOf(waterPos);
        MaidFishingHook fishingHook = fishingType.getFishingHook(maid, worldIn, mainHandItem, centerPos);
        if (!worldIn.addFreshEntity(fishingHook)) {
            // 构造时已绑定女仆，入场失败的钩不会再 tick 或被正常移除。
            fishingHook.discard();
            return;
        }
        worldIn.playSound(null, maid.getX(), maid.getY(), maid.getZ(), SoundEvents.FISHING_BOBBER_THROW,
                SoundSource.NEUTRAL, 0.5F, 0.4F / (worldIn.getRandom().nextFloat() * 0.4F + 0.8F));
        WorkHand.swing(maid, InteractionHand.MAIN_HAND);
        maid.getLookControl().setLookAt(centerPos);
    }

    protected final void searchForDestination(ServerLevel worldIn, EntityMaid maid, ItemStack rod) {
        // 有意设置在池心的工作点仍然优先。离家较远时围绕座位找水，不再重复选中够不到的池子。
        BlockPos center = maid.blockPosition();
        if (maid.hasHome() && !center.equals(maid.getHomePosition())) {
            var preferred = maid.getHomePosition().below();
            if (canCast(worldIn, maid, rod, preferred)) {
                aim(maid, preferred);
                return;
            }
        }
        // 只有标准鱼竿能按水标签预筛。联动可能允许在其他液体中垂钓。
        MaidWorkSections sources = null;
        if (fishingType.getClass() == DefaultFishingType.class) {
            sources = new MaidWorkSections(worldIn, center, searchRange, verticalSearchRange + 1,
                    verticalSearchRange, state -> state.getFluidState().is(FluidTags.WATER));
            if (sources.isEmpty()) return;
        }
        var pos = new BlockPos.MutableBlockPos();
        for (int y = verticalSearchStart; y <= verticalSearchRange; y = y > 0 ? -y : 1 - y) {
            for (int i = 0; i < searchRange; ++i) {
                for (int x = 0; x <= i; x = x > 0 ? -x : 1 - x) {
                    for (int z = x < i && x > -i ? i : 0; z <= i; z = z > 0 ? -z : 1 - z) {
                        pos.setWithOffset(center, x, y - 1, z);
                        if (sources != null && !sources.matches(pos, 0)) continue;
                        if (canCast(worldIn, maid, rod, pos)) {
                            aim(maid, pos);
                            return;
                        }
                    }
                }
            }
        }
    }

    private void aim(EntityMaid maid, BlockPos pos) {
        maid.getLookControl().setLookAt(Vec3.atCenterOf(pos));
        waterPos = pos.immutable();
        setNextCheckTickCount(maid.getRandom().nextIntBetweenInclusive(5, 9));
    }

    private boolean canCast(ServerLevel level, EntityMaid maid, ItemStack rod, BlockPos pos) {
        if (!pos.closerToCenterThan(maid.position(), searchRange) || !maid.isWithinHome(pos)
                || !level.getWorldBorder().isWithinBounds(pos) || !level.isLoaded(pos)
                || !fishingType.suitableFishingHook(maid, level, rod, pos)) return false;
        if (fishingType.getClass() == DefaultFishingType.class && (!level.getFluidState(pos.above()).isEmpty()
                || !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty())) return false;
        // 射线路径和鱼钩周围的开阔水域检查都限制在已加载区块内。
        int x = pos.getX(), z = pos.getZ();
        if (!level.hasChunksAt(Math.min(maid.getBlockX(), x - 2), Math.min(maid.getBlockZ(), z - 2),
                Math.max(maid.getBlockX(), x + 2), Math.max(maid.getBlockZ(), z + 2))) return false;
        // 看得见液面即可。瞄准水块中心会让岸壁挡住单格池塘。
        var surface = Vec3.atCenterOf(pos).add(0, 0.4, 0);
        return level.clip(new ClipContext(maid.getEyePosition(), surface, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, maid)).getType() == HitResult.Type.MISS;
    }
}
