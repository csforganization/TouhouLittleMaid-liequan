package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.CauldronSupply;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 只在一道菜缺水、有空桶且其他用料可用时查找接水点。不会记住区块、实体或物品引用。 */
final class KitchenWater {
    private static final Identifier WATER = Identifier.withDefaultNamespace("water");
    private BlockPos candidate;
    private long nextScan;
    private Identifier dimension;
    private BlockPos center;
    private int radius;

    static boolean water(Identifier id) {
        return WATER.equals(id);
    }

    static boolean connected(Level level, BlockPos pos) {
        return CauldronSupply.supply(level, pos) == Items.WATER_BUCKET;
    }

    static boolean open(ServerLevel level, BlockPos pos) {
        return CauldronSupply.open(level, pos);
    }

    static boolean full(BlockState state) {
        return CauldronSupply.filledBucket(state) == Items.WATER_BUCKET;
    }

    static boolean usable(ServerLevel level, EntityMaid maid, BlockPos pos) {
        if (!level.isLoaded(pos) || !KitchenRoute.inRange(maid, pos)) return false;
        var state = level.getBlockState(pos);
        if (!state.is(Blocks.CAULDRON) && !state.is(Blocks.WATER_CAULDRON)) return false;
        if (!full(state) && (!connected(level, pos.above()) || !KitchenRoute.inRange(maid, pos.above()))) return false;
        return CauldronSupply.canDraw(level, pos);
    }

    static boolean needsBucket(Kitchen.Dish dish, ItemStack water) {
        if (Kitchen.needs(dish.base(), water)) return true;
        for (var item : dish.ingredients()) if (item.test(water)) return true;
        return false;
    }

    // 只更改规划副本。空桶换水桶的实际操作始终由原版炼药锅完成。
    static List<ItemStack> preview(List<ItemStack> inventory) {
        for (int slot = 0; slot < inventory.size(); slot++) {
            var bucket = inventory.get(slot);
            if (!bucket.is(Items.BUCKET)) continue;
            var result = new ArrayList<>(inventory);
            if (bucket.getCount() == 1) result.remove(slot);
            else result.set(slot, bucket.copyWithCount(bucket.getCount() - 1));
            result.add(new ItemStack(Items.WATER_BUCKET));
            return result;
        }
        return List.of();
    }

    @Nullable
    BlockPos find(ServerLevel level, EntityMaid maid, Map<BlockPos, Long> blocked) {
        var here = KitchenRoute.center(maid);
        int range = Math.clamp(maid.getHomeRadius(), 4, 32);
        long now = level.getGameTime();
        if (dimension == level.dimension().identifier() && here.equals(center) && range == radius && now < nextScan
                && (candidate == null || !blocked.containsKey(candidate) && connected(level, candidate.above())
                && usable(level, maid, candidate))) {
            return candidate;
        }
        dimension = level.dimension().identifier();
        center = here.immutable();
        radius = range;
        nextScan = now + 60;
        candidate = CauldronSupply.receiver(level, center, radius, 6, maid.position(),
                pos -> !blocked.containsKey(pos) && connected(level, pos.above()) && usable(level, maid, pos));
        if (candidate == null) {
            candidate = CauldronSupply.nearestFull(level, center, radius, 6, maid.position(), KitchenWater::full,
                    pos -> !blocked.containsKey(pos) && usable(level, maid, pos));
        }
        return candidate;
    }
}
