package com.github.tartaricacid.touhoulittlemaid.compat.kaleidoscope.crop;

import com.github.tartaricacid.touhoulittlemaid.api.task.ISpecialCropHandler;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.SpecialCropManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class RiceCropHandler implements ISpecialCropHandler {
    public static void addCropHandlers(SpecialCropManager manager) {
        var handler = new RiceCropHandler();
        for (String id : new String[]{"kaleidoscope_cookery:rice", "kaleidoscope_cookery:wild_rice", "farmersdelight:rice"}) {
            BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).ifPresent(seed -> manager.addSeed(seed, handler));
        }
        BuiltInRegistries.BLOCK.getOptional(Identifier.parse("kaleidoscope_cookery:rice_crop"))
                .ifPresent(block -> manager.addCrop(block, handler));
    }

    @Override
    public boolean canHarvest(EntityMaid maid, BlockPos pos, BlockState crop) {
        var properties = crop.getBlock().getStateDefinition();
        return properties.getProperty("location") instanceof IntegerProperty part && crop.getValue(part) == 0
                && properties.getProperty("age") instanceof IntegerProperty age && crop.getValue(age).equals(age.getPossibleValues().getLast());
    }

    @Override
    public void harvest(EntityMaid maid, BlockPos pos, BlockState crop, boolean destroy) {
        if (!canHarvest(maid, pos, crop)) return;
        var age = (IntegerProperty) crop.getBlock().getStateDefinition().getProperty("age");
        var reset = crop.setValue(age, age.getPossibleValues().getFirst());
        if (reset == crop || !maid.level.isLoaded(pos) || maid.level.getBlockState(pos) != crop) return;
        try (var hand = WorkHand.forHarvest(maid)) {
            if (!maid.level.setBlock(pos, reset, Block.UPDATE_ALL)) return;
            maid.dropResourcesToMaidInv(crop, maid.level, pos, null, maid.getMainHandItem());
            hand.swing();
        }
        maid.level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, pos, Block.getId(crop));
        maid.level.gameEvent(maid, GameEvent.BLOCK_CHANGE, pos);
    }

    @Override
    public boolean canPlant(EntityMaid maid, BlockPos basePos, BlockState base, ItemStack seed) {
        BlockPos pos = basePos.above();
        var level = maid.level();
        if (!(seed.getItem() instanceof BlockItem item) || !level.getBlockState(pos).is(Blocks.WATER)
                || !level.getFluidState(pos).isSource() || !level.getBlockState(pos.above()).isAir()) return false;
        // 两系水稻的净空、土壤及上层规则不同，使用各自的放置判定。
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        var context = new BlockPlaceContext(level, null, InteractionHand.MAIN_HAND, seed, hit);
        var planted = item.getBlock().getStateForPlacement(context);
        return planted != null && !planted.is(TagBlock.MAID_FARM_EXCLUDED) && planted.canSurvive(level, pos);
    }
}
