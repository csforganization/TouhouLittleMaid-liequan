package com.github.tartaricacid.touhoulittlemaid.entity.task;

import com.github.tartaricacid.touhoulittlemaid.api.task.IFarmTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.util.TaskEquipUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.TallGrassBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

public class TaskGrass implements IFarmTask {
    public static final Identifier UID = IdentifierUtil.modLoc("grass");

    @Override
    public Identifier getUid() {
        return UID;
    }

    @Override
    public ItemStack getIcon() {
        return Items.SHORT_GRASS.getDefaultInstance();
    }

    @Override
    public boolean isSeed(ItemStack stack) {
        return false;
    }

    @Override
    public boolean canHarvest(EntityMaid maid, BlockPos cropPos, BlockState cropState) {
        return isGrass(cropState);
    }

    public static boolean isGrass(BlockState cropState) {
        Block block = cropState.getBlock();
        return block == Blocks.LEAF_LITTER || block instanceof TallGrassBlock || block instanceof FlowerBlock || block instanceof DoublePlantBlock;
    }

    @Override
    public @Nullable Predicate<ItemStack> harvestTool(EntityMaid maid, BlockState cropState) {
        boolean cut = cropState.getBlock() instanceof TallGrassBlock || cropState.is(Blocks.TALL_GRASS)
                || cropState.is(Blocks.LARGE_FERN);
        return cut ? TaskEquipUtil::shears : null;
    }

    @Override
    public void harvest(EntityMaid maid, BlockPos cropPos, BlockState cropState) {
        TaskEquipUtil.harvestBlock(maid, cropPos, cropState, harvestTool(maid, cropState), true);
    }

    @Override
    public boolean canPlant(EntityMaid maid, BlockPos basePos, BlockState baseState, ItemStack seed) {
        return false;
    }

    @Override
    public ItemStack plant(EntityMaid maid, BlockPos basePos, BlockState baseState, ItemStack seed) {
        return seed;
    }

    @Override
    public String getMaidActionSummary() {
        return "Clear grass, flowers and leaf litter";
    }
}
