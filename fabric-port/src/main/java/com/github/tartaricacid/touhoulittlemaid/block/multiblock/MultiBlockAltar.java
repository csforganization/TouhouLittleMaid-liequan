package com.github.tartaricacid.touhoulittlemaid.block.multiblock;

import com.github.tartaricacid.touhoulittlemaid.api.block.IMultiBlock;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityAltar;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipeSerializer;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.util.PosListData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.util.HashSet;

public class MultiBlockAltar implements IMultiBlock {
    private static final Identifier ALTAR_SOUTH = IdentifierUtil.modLoc("altar_south");
    private static final Identifier ALTAR_NORTH = IdentifierUtil.modLoc("altar_north");
    private static final Identifier ALTAR_EAST = IdentifierUtil.modLoc("altar_east");
    private static final Identifier ALTAR_WEST = IdentifierUtil.modLoc("altar_west");

    private static final BlockPos SOUTH_POS = new BlockPos(-4, -3, 0);
    private static final BlockPos NORTH_POS = new BlockPos(-3, -3, -7);
    private static final BlockPos EAST_POS = new BlockPos(0, -3, -3);
    private static final BlockPos WEST_POS = new BlockPos(-7, -3, -4);

    @Override
    public boolean isCoreBlock(BlockState blockState) {
        return blockState.is(TagBlock.ALTAR_TORII);
    }

    @Override
    public boolean isMatch(Level world, BlockPos posStart, Direction direction, StructureTemplate template) {
        if (template.palettes.isEmpty() || template.palettes.getFirst().blocks().size() > PosListData.MAX_SIZE) {
            return false;
        }
        var size = template.getSize();
        var positions = new HashSet<BlockPos>();
        int base = 0;
        int posts = 0;
        for (var info : template.palettes.getFirst().blocks()) {
            BlockPos pos = info.pos();
            if (pos.getX() < 0 || pos.getX() >= size.getX() || pos.getY() < 0 || pos.getY() >= size.getY()
                    || pos.getZ() < 0 || pos.getZ() >= size.getZ() || !positions.add(pos)) {
                return false;
            }
            BlockState actual = world.getBlockState(posStart.offset(pos));
            // 祭坛只保存原方块状态，无法还原容器等方块实体的数据。
            if (actual.isAir() || actual.hasBlockEntity() || !matchesMaterial(info.state(), actual)) {
                return false;
            }
            if (pos.getY() == 0) base++;
            if (isOfferingPost(info)) posts++;
        }
        // 合成中心按八个底座求均值，供台数量与配方一致，渲染锚点必须在结构内。
        return base == 8 && posts == AltarRecipeSerializer.MAX_INGREDIENTS
                && positions.contains(BlockPos.ZERO.subtract(getCenterPos(direction)));
    }

    private static boolean matchesMaterial(BlockState expected, BlockState actual) {
        if (expected.is(Blocks.OAK_LOG)) return actual.is(TagBlock.ALTAR_PILLAR);
        if (expected.is(Blocks.WOOL.red())) return actual.is(TagBlock.ALTAR_TORII);
        return actual.equals(expected);
    }

    private static boolean isOfferingPost(StructureTemplate.StructureBlockInfo info) {
        return info.pos().getY() == 2 && info.state().is(Blocks.OAK_LOG);
    }

    @Override
    public void build(Level worldIn, BlockPos posStart, Direction direction, StructureTemplate template) {
        if (!isMatch(worldIn, posStart, direction, template)) {
            return;
        }
        PosListData posList = new PosListData();
        PosListData canPlaceItemPosList = new PosListData();
        StructureTemplate.Palette palette = template.palettes.getFirst();

        for (StructureTemplate.StructureBlockInfo blockInfo : palette.blocks()) {
            posList.add(posStart.offset(blockInfo.pos()));
            if (isOfferingPost(blockInfo)) {
                canPlaceItemPosList.add(posStart.offset(blockInfo.pos()));
            }
        }

        BlockPos currentCenterPos = posStart.subtract(getCenterPos(direction));
        for (StructureTemplate.StructureBlockInfo blockInfo : palette.blocks()) {
            BlockPos currentPos = posStart.offset(blockInfo.pos());
            BlockState currentState = worldIn.getBlockState(currentPos);
            worldIn.setBlock(currentPos, InitBlocks.ALTAR.defaultBlockState(), Block.UPDATE_ALL);
            BlockEntity te = worldIn.getBlockEntity(currentPos);
            if (te instanceof BlockEntityAltar altar) {
                boolean isRender = currentPos.equals(currentCenterPos);
                boolean canPlaceItem = isOfferingPost(blockInfo);
                altar.setData(currentState, isRender,
                        canPlaceItem, direction, posList, canPlaceItemPosList);
            }
        }
    }

    @Override
    public boolean directionIsSuitable(Direction direction) {
        return direction != Direction.DOWN && direction != Direction.UP;
    }

    @Override
    public BlockPos getCenterPos(Direction facing) {
        return switch (facing) {
            case NORTH -> SOUTH_POS;
            case EAST -> WEST_POS;
            case WEST -> EAST_POS;
            default -> NORTH_POS;
        };
    }

    @Override
    public StructureTemplate getTemplate(ServerLevel world, Direction facing) {
        return switch (facing) {
            case NORTH -> getAltarTemplate(world, ALTAR_SOUTH);
            case EAST -> getAltarTemplate(world, ALTAR_WEST);
            case WEST -> getAltarTemplate(world, ALTAR_EAST);
            default -> getAltarTemplate(world, ALTAR_NORTH);
        };
    }

    private StructureTemplate getAltarTemplate(ServerLevel world, Identifier location) {
        // 查询缺失的朝向时不能在原版结构管理器中注册空模板。
        return world.getStructureManager().get(location).orElseGet(StructureTemplate::new);
    }
}
