package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;

import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.AddonKitchen.read;
import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Action.*;

/** 果盆只在实体真正落地时榨汁。已投入的份数 = 盆中剩余原料 + 实际果汁折合的份数。 */
final class PressingWork {
    private PressingWork() {}

    static int added(BlockEntity block, Kitchen.Dish dish) {
        int amount = (int) read(block, "getFluidAmount");
        int unit = 1000 / dish.ingredients().size();
        if (amount < 0 || amount > 1000 || amount % unit != 0) return -1;
        if (amount > 0 && (!(read(read(block, "getFluid"), "getFluid") instanceof net.minecraft.world.level.material.Fluid fluid)
                || !dish.result().is(fluid.getBucket()))) return -1;
        return amount / unit + ((Container) block).getItem(0).getCount();
    }

    static boolean clear(ServerLevel level, EntityMaid maid, BlockPos pos) {
        double r = Math.max(0.25, maid.getBbWidth() * 0.5);
        var space = new AABB(pos.getX() + 0.5 - r, pos.getY() + 0.51, pos.getZ() + 0.5 - r,
                pos.getX() + 0.5 + r, pos.getY() + 1.55 + maid.getBbHeight(), pos.getZ() + 0.5 + r);
        return level.getFluidState(pos).isEmpty() && level.noBlockCollision(maid, space);
    }

    static Kitchen.Action step(ServerLevel level, BlockEntity block, EntityMaid maid, Kitchen.Dish dish,
                               List<ItemStack> plan, int added) {
        var pos = block.getBlockPos();
        if (AddonKitchen.flag(block, "tilt") || added != added(block, dish)) return ABORT;
        var fruit = ((Container) block).getItem(0);
        if (!fruit.isEmpty()) {
            if (added == 0 || !CookingItems.same(fruit, plan.get(added - 1))) return ABORT;
            if (!clear(level, maid, pos) || maid.isPassenger() || maid.isInWater()) return MOVING;
            double x = pos.getX() + 0.5, z = pos.getZ() + 0.5;
            double dx = x - maid.getX(), dz = z - maid.getZ();
            double distance = dx * dx + dz * dz;
            if (distance > 0.065 || maid.getY() < pos.getY() + 0.24) {
                // 靠近时收步。只给移动控制器目标，不瞬移，也不伪造下落距离。
                if (maid.onGround()) maid.getMoveControl().setWantedPosition(x, pos.getY() + 0.5, z,
                        distance > 0.5 ? 0.65 : 0.36);
                return MOVING;
            }
            if (!maid.onGround() || maid.getY() > pos.getY() + 0.51
                    || maid.getDeltaMovement().horizontalDistanceSqr() > 0.0025) return MOVING;
            maid.getJumpControl().jump();
            return JUMPED;
        }
        if (added < plan.size()) {
            if (!clear(level, maid, pos)) return ABORT;
            var input = plan.get(added);
            int count = 1;
            while (added + count < plan.size() && CookingItems.same(input, plan.get(added + count))) count++;
            if (!Kitchen.use(maid, pos, s -> CookingItems.same(s, input), count)) return WAIT;
            return added(block, dish) == added + count ? ADDED : ABORT;
        }
        if (!maid.onGround()) return MOVING;
        var space = CookingItems.checkSpace(maid, dish.result(), dish.carrier(), 1);
        if (space != DONE) return space;
        if (!Kitchen.use(maid, pos, dish.carrier(), 1)) return NO_VESSEL;
        return (int) read(block, "getFluidAmount") == 0 ? DONE : WAIT;
    }
}
