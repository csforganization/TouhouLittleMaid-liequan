package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.block.BlockStatue;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityBase;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityGarageKit;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityKeyboard;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityMaidBed;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityStatue;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyStack;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.EntityTypeUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.storage.TagValueInput;

import java.util.ArrayList;
import java.util.List;

import static dev.liequan.smoke.LegacyWorldProbe.*;

final class LegacyDecorationCases {
    private static final BlockPos CORE = new BlockPos(6, 110, 7);
    private static final BlockPos DISTANT = new BlockPos(-11800, 100, 13830);

    static void otherFields(ServerLevel level, List<String> problems) {
        var access = level.registryAccess();
        var broken = new CompoundTag();
        broken.putString("BedColor", "old:absent");
        var bed = new BlockEntityMaidBed(CORE, InitBlocks.BLUE_MAID_BED.defaultBlockState());
        fields(level, bed, broken, problems);
        if (bed.getColor() != DyeColor.BLUE) problems.add("bed-color");
        broken = new CompoundTag();
        broken.putLong("SitId", 17);
        fields(level, new BlockEntityKeyboard(CORE, InitBlocks.KEYBOARD.defaultBlockState()), broken, problems);
        broken = new CompoundTag();
        broken.putString("StatueSize", "old_size");
        broken.putLong("CoreBlock", 4294967297L);
        broken.putIntArray("CoreBlockPos", new int[]{1, 3});
        broken.putInt("ExtraMaidData", 9);
        var statue = new BlockEntityStatue(CORE, InitBlocks.STATUE.defaultBlockState());
        fields(level, statue, broken, problems);
        if (statue.isCoreBlock() || !statue.getCoreBlockPos().equals(CORE)) problems.add("statue-fallback");
        var kit = new BlockEntityGarageKit(CORE, InitBlocks.GARAGE_KIT.defaultBlockState());
        var source = new CompoundTag();
        source.putInt("ExtraData", 21);
        fields(level, kit, source, problems);
        if (!kit.getExtraData().isEmpty()) problems.add("invalid-kit");
        var plain = new CompoundTag();
        var preview = new CompoundTag();
        preview.putString("id", "minecraft:pig");
        plain.put("ExtraData", preview);
        kit.loadAdditional(TagValueInput.create(ProblemReporter.DISCARDING, access, plain));
        if (!plain.equals(kit.saveCustomOnly(access)) || !plain.equals(kit.getUpdateTag(access))) problems.add("healthy-kit");
        var text = new CompoundTag();
        text.putString("ExtraData", "{id:\"minecraft:pig\"}");
        kit.loadAdditional(TagValueInput.create(ProblemReporter.DISCARDING, access, text));
        if (!kit.getExtraData().equals(preview) || kit.saveCustomOnly(access).contains(LegacyRecord.HELD_BLOCK)) {
            problems.add("snbt-kit");
        }
        firedKit(level, problems);
    }

    private static void firedKit(ServerLevel level, List<String> problems) {
        var pos = CORE.above(6);
        var access = level.registryAccess();
        var state = InitBlocks.STATUE.defaultBlockState().setValue(BlockStatue.IS_TINY, true);
        level.setBlock(pos.below(2), Blocks.NETHERRACK.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(pos.below(), Blocks.FIRE.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(pos, state, Block.UPDATE_ALL);
        var statue = (BlockEntityStatue) level.getBlockEntity(pos);
        statue.setAllData(BlockEntityStatue.Size.TINY, true, pos, List.of(pos), null);
        var data = statue.saveCustomOnly(access);
        data.putInt("ExtraMaidData", 37);
        statue.loadAdditional(TagValueInput.create(ProblemReporter.DISCARDING, access, data));
        ((BlockStatue) InitBlocks.STATUE).randomTick(state, level, pos, level.getRandom());
        var kit = (BlockEntityGarageKit) level.getBlockEntity(pos);
        var drops = Block.getDrops(level.getBlockState(pos), level, pos, kit);
        check(drops.size() == 1 && drops.getFirst().is(InitBlocks.GARAGE_KIT.asItem()), "kit drops");
        var ops = RegistryOps.create(NbtOps.INSTANCE, access);
        var saved = ItemStack.CODEC.encodeStart(ops, drops.getFirst()).getOrThrow();
        var item = LegacyStack.guard(ItemStack.CODEC).parse(ops, saved).getOrThrow();
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(pos, InitBlocks.GARAGE_KIT.defaultBlockState(), Block.UPDATE_ALL);
        InitBlocks.GARAGE_KIT.setPlacedBy(level, pos, level.getBlockState(pos), owner(level), item);
        var restored = (BlockEntityGarageKit) level.getBlockEntity(pos);
        if (!LegacyStack.displayOnly(item) || restored.getUpdateTag(access).contains(LegacyRecord.HELD_BLOCK)
                || restored.saveCustomOnly(access).getCompoundOrEmpty(LegacyRecord.HELD_BLOCK)
                .getIntOr("ExtraMaidData", -1) != 37) problems.add("fired-kit");
        for (int i = 0; i < 3; i++) level.setBlock(pos.below(i), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
    }

    private static void fields(ServerLevel level, BlockEntityBase block, CompoundTag broken, List<String> problems) {
        var access = level.registryAccess();
        var before = broken.copy();
        block.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, access, broken));
        var saved = block.saveCustomOnly(access);
        block.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, access, saved));
        var held = saved.getCompoundOrEmpty(LegacyRecord.HELD_BLOCK);
        if (!broken.equals(before) || !saved.equals(block.saveCustomOnly(access))
                || block.getUpdateTag(access).contains(LegacyRecord.HELD_BLOCK)
                || !broken.entrySet().stream().allMatch(e -> e.getValue().equals(held.get(e.getKey())))) {
            problems.add("fields-" + block.getClass().getSimpleName());
        }
    }

    static void run(ServerLevel level) {
        var access = level.registryAccess();
        var player = owner(level);
        int groups = 0;
        for (var size : BlockEntityStatue.Size.values()) {
            var dim = size.getDimension();
            for (var dir : Direction.Plane.HORIZONTAL) {
                var state = InitBlocks.STATUE.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, dir);
                var shape = new ArrayList<BlockPos>();
                for (int x = 0; x < dim.getX(); x++) {
                    for (int z = 0; z < dim.getZ(); z++) {
                        for (int y = 0; y < dim.getY(); y++) {
                            var pos = switch (dir) {
                                case EAST -> CORE.offset(-x, y, -z);
                                case WEST -> CORE.offset(x, y, z);
                                case SOUTH -> CORE.offset(x, y, -z);
                                default -> CORE.offset(-x, y, z);
                            };
                            check(size.contains(CORE, pos, dir), "statue bounds " + size + "/" + dir);
                            shape.add(pos);
                        }
                    }
                }
                for (var pos : shape) {
                    level.setBlock(pos, state, Block.UPDATE_CLIENTS);
                    var statue = (BlockEntityStatue) level.getBlockEntity(pos);
                    statue.setAllData(size, pos.equals(CORE), CORE, shape, null);
                }
                var broken = shape.getLast();
                InitBlocks.STATUE.playerWillDestroy(level, broken, state, player);
                for (var pos : shape) {
                    check(pos.equals(broken) || level.getBlockState(pos).is(Blocks.CLAY), "intact member " + size + "/" + dir);
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
                groups++;
            }
        }
        var state = InitBlocks.STATUE.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.WEST);
        var neighbor = CORE.east();
        var positions = List.of(CORE, neighbor, DISTANT);
        level.setBlock(CORE, state, Block.UPDATE_CLIENTS);
        level.setBlock(neighbor, state, Block.UPDATE_CLIENTS);
        var root = (BlockEntityStatue) level.getBlockEntity(CORE);
        root.setAllData(BlockEntityStatue.Size.BIG, true, CORE, positions, null);
        var unrelated = (BlockEntityStatue) level.getBlockEntity(neighbor);
        unrelated.setAllData(BlockEntityStatue.Size.BIG, true, neighbor, positions, null);
        check(!level.hasChunkAt(DISTANT), "distant fixture already loaded");
        InitBlocks.STATUE.playerWillDestroy(level, CORE, state, player);
        check(!level.hasChunkAt(DISTANT) && level.getBlockEntity(neighbor) == unrelated, "tampered target reached");
        var raw = root.saveCustomOnly(access);
        var all = new ListTag();
        for (int i = 0; i < 4096; i++) all.add(new IntArrayTag(new int[]{CORE.getX(), i, CORE.getZ()}));
        raw.put("AllBlocks", all);
        var huge = new CompoundTag();
        huge.putByteArray("unknown", new byte[1024 * 1024]);
        raw.put("ExtraMaidData", huge);
        var before = raw.copy();
        root.loadAdditional(TagValueInput.create(ProblemReporter.DISCARDING, access, raw));
        var packet = root.getUpdateTag(access);
        check(root.getAllBlocks().isEmpty() && !packet.contains("AllBlocks") && !packet.contains("ExtraMaidData")
                && root.saveCustomOnly(access).equals(before) && raw.equals(before), "statue invalid blocks not preserved");
        var kit = new BlockEntityGarageKit(CORE, InitBlocks.GARAGE_KIT.defaultBlockState());
        kit.setExtraData(huge);
        check(!kit.getUpdateTag(access).contains("ExtraData") && huge.equals(kit.saveCustomOnly(access).get("ExtraData")),
                "large garage kit packet");
        check(EntityTypeUtil.byString("Not Valid").isEmpty() && EntityTypeUtil.byString("missing_test:vanished").isEmpty(),
                "invalid decoration identifier");
        var data = new CompoundTag();
        data.putString("id", "touhou_little_maid:maid");
        check(LegacyRecord.preview(data, access, true), "minimal preview rejected");
        var schedule = new CompoundTag();
        schedule.putString("Dimension", "INVALID_DIMENSION");
        data.put("MaidSchedulePos", schedule);
        check(!LegacyRecord.preview(data, access, true), "invalid decoration accepted");
        for (var pos : List.of(CORE, neighbor)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        System.out.println("TLM_PROBE CHECK decorations " + groups + " valid shapes, no distant load or neighbor mutation,"
                + " 4096 bad positions + 1 MiB preserved on disk, omitted on wire");
    }
}
