package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.block.BlockMaidBeacon;
import com.github.tartaricacid.touhoulittlemaid.block.properties.BeaconPosition;
import com.github.tartaricacid.touhoulittlemaid.blockentity.*;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemMaidBeacon;
import com.github.tartaricacid.touhoulittlemaid.item.ItemModelSwitcher;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyStack;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;

import java.util.ArrayList;
import java.util.List;

import static dev.liequan.smoke.LegacyWorldProbe.*;

/** Load pre-existing block and item data, then exercise ordinary updates, drops and save cycles. */
final class LegacyBlockCases {
    private static final String NS = "touhou_little_maid:";
    private static final String HELD = "LiequanHeldBlockData";
    private static final String PRIVATE = "fixture-private-marker";

    private static CompoundTag block(int index) {
        var tag = new CompoundTag();
        switch (index) {
            case 0 -> {
                var list = new ListTag();
                var model = new CompoundTag();
                model.putString("model_id", NS + "hakurei_reimu");
                model.putString("direction", "north");
                model.putString("text", "Reimu");
                list.add(model.copy());
                model.putString("model_id", "Invalid model " + PRIVATE);
                list.add(model);
                tag.put("InfoList", list);
                tag.putInt("ListIndex", 1);
                tag.store("EntityUuid", UUIDUtil.CODEC, id(9991));
            }
            case 1 -> {
                tag.putLong("PotionIndex", 4294967298L);
                tag.putFloat("StoragePower", Float.POSITIVE_INFINITY);
            }
            case 2, 3 -> {
                tag.putString("ChessData", PRIVATE);
                tag.putInt("ChessCounter", Integer.MAX_VALUE);
                tag.putInt("SelectChessPoint", -701);
            }
            case 4 -> {
                var grid = new byte[225];
                grid[29] = -71;
                tag.putByteArray("ChessData", grid);
                var last = new CompoundTag();
                last.putInt("x", Integer.MAX_VALUE);
                last.putInt("y", -35);
                last.putInt("type", 71);
                tag.put("LatestChessPoint", last);
                tag.putInt("ChessCounter", -3);
            }
        }
        return tag;
    }

    private static boolean recovered(CompoundTag saved, CompoundTag source) {
        var held = saved.getCompoundOrEmpty(HELD);
        return !held.contains(HELD) && source.entrySet().stream().allMatch(e -> e.getValue().equals(held.get(e.getKey())));
    }

    static void run(ServerLevel level, String stage) {
        var access = level.registryAccess();
        var cases = List.of(InitBlocks.MODEL_SWITCHER, InitBlocks.MAID_BEACON, InitBlocks.CCHESS, InitBlocks.WCHESS,
                InitBlocks.GOMOKU);
        var problems = new ArrayList<String>();
        for (int i = 0; i < cases.size(); i++) {
            var state = cases.get(i).defaultBlockState();
            if (i == 1) state = state.setValue(BlockMaidBeacon.POSITION, BeaconPosition.UP_N_S);
            var pos = new BlockPos(3 + i * 2, 114, 11);
            var original = block(i);
            if (stage.equals("faults")) {
                int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
                level.setBlock(pos.below(), (i == 1 ? InitBlocks.MAID_BEACON : Blocks.STONE).defaultBlockState(), flags);
                level.setBlock(pos, state, flags);
            }
            var entity = (BlockEntityBase) level.getBlockEntity(pos);
            check(entity != null, "block missing " + i);
            try {
                if (stage.equals("faults")) {
                    var input = TagValueInput.create(ProblemReporter.DISCARDING, access, original);
                    entity.loadCustomOnly(input);
                    entity.setChanged();
                }
                var saved = entity.saveCustomOnly(access);
                if (!original.equals(block(i)) || !recovered(saved, original)) problems.add("raw-" + i);
                if (entity.getUpdateTag(access).contains(HELD)) problems.add("update-" + i);
                if (entity instanceof BlockEntityModelSwitcher model) {
                    if (!model.getInfoList().isEmpty() || model.getModelInfo() != null
                            || !id(9991).equals(model.getUuid())) problems.add("unsafe-model");
                    var item = ItemModelSwitcher.blockEntityToItemStack(access, model);
                    checkDrop(level, item, problems);
                    var placed = new BlockEntityModelSwitcher(pos, state);
                    ItemModelSwitcher.itemStackToBlockEntity(access, item, placed);
                    if (!recovered(placed.saveCustomOnly(access), original)) problems.add("model-drop");
                } else if (entity instanceof BlockEntityMaidBeacon beacon) {
                    if (beacon.getPotionIndex() != -1 || beacon.getStoragePower() != 0) problems.add("unsafe-beacon");
                    var item = ItemMaidBeacon.blockEntityToItemStack(access, beacon);
                    checkDrop(level, item, problems);
                    var placed = new BlockEntityMaidBeacon(pos, state);
                    ItemMaidBeacon.itemStackToBlockEntity(item, placed);
                    if (!recovered(placed.saveCustomOnly(access), original)) problems.add("beacon-drop");
                } else if (entity instanceof BlockEntityBoard) {
                    var clean = entity.getType().create(pos, state);
                    var initial = clean.saveCustomOnly(access);
                    if (!saved.get("ChessData").equals(initial.get("ChessData"))
                            || saved.getIntOr("ChessCounter", -1) != 0) problems.add("unsafe-board-" + i);
                }
            } catch (RuntimeException | LinkageError | StackOverflowError failure) {
                problems.add("read-" + i + "-" + failure.getClass().getSimpleName());
            }
        }
        if (stage.equals("faults")) checkItems(level, problems);
        System.out.println("TLM_PROBE CHECK " + stage + " placed legacy blocks=5 recovery, updates and drops " + problems);
        check(problems.isEmpty(), "block and item recovery " + problems);
    }

    private static void checkDrop(ServerLevel level, ItemStack item, List<String> problems) {
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        try {
            ItemStack.STREAM_CODEC.encode(buf, item);
            var copy = ItemStack.STREAM_CODEC.decode(buf);
            if (buf.isReadable() || !LegacyStack.displayOnly(item) || !LegacyStack.displayOnly(copy)
                    || !item.get(InitDataComponent.STORAGE_DATA_TAG).contains(HELD)
                    || copy.get(InitDataComponent.STORAGE_DATA_TAG).contains(HELD)) problems.add("drop-wire");
        } finally {
            buf.release();
        }
    }

    private static void checkItems(ServerLevel level, List<String> problems) {
        var bad = List.of("sakuya_bell_tip", "model_id", "mounted_height", "track_info",
                "kappa_compass_activity_pos", "storage_data", "tanks", "board_state", "tanks", "tanks");
        var ids = List.of("servant_bell", "chair", "chair", "servant_bell", "kappa_compass",
                "model_switcher", "tank_backpack", "wchess_board_state", "tank_backpack", "tank_backpack");
        var longText = "a".repeat(40000);
        for (int i = 0; i < bad.size(); i++) {
            var raw = new CompoundTag();
            var fields = new CompoundTag();
            var name = NS + bad.get(i);
            var part = new CompoundTag();
            switch (i) {
                case 0, 1 -> fields.putString(name, longText);
                case 2 -> fields.putFloat(name, Float.NaN);
                case 3 -> {
                    part.putString("dimension", longText);
                    part.store("position", BlockPos.CODEC, BlockPos.ZERO);
                }
                case 4 -> part.store(longText, BlockPos.CODEC, BlockPos.ZERO);
                case 5, 6 -> part.putByteArray("future", new byte[3 << 20]);
                case 7 -> part.putString("data", longText);
                case 8 -> part.putLong("amount", Long.MAX_VALUE);
                case 9 -> {
                    part.putLong("amount", 81000);
                    part.putString("variant", "missing:old_fluid");
                }
            }
            if (!part.isEmpty()) fields.put(name, part);
            raw.putString("id", NS + ids.get(i));
            raw.put("components", fields);
            var root = new CompoundTag();
            root.put("Item", raw);
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
            try {
                var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), root);
                var stack = input.read("Item", ItemStack.CODEC).orElse(ItemStack.EMPTY);
                ItemStack.STREAM_CODEC.encode(buf, stack);
                var decoded = ItemStack.STREAM_CODEC.decode(buf);
                if (!stack.is(InitItems.SEALED_LEGACY_ITEM) || !decoded.is(InitItems.SEALED_LEGACY_ITEM)
                        || !stack.get(InitDataComponent.SEALED_STACK).copyTag().equals(raw)
                        || buf.isReadable()) problems.add("component-" + i);
            } catch (RuntimeException | LinkageError | StackOverflowError failure) {
                problems.add("component-" + i + "-" + failure.getClass().getSimpleName());
            } finally {
                buf.release();
            }
        }
        System.out.println("TLM_PROBE CHECK malformed mod item components=" + bad.size() + " wire and raw preservation");
    }
}
