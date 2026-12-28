package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.block.BlockPicnicMat;
import com.github.tartaricacid.touhoulittlemaid.block.properties.PicnicMatPart;
import com.github.tartaricacid.touhoulittlemaid.blockentity.*;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemModelSwitcher;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyStack;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

import static dev.liequan.smoke.LegacyWorldProbe.*;

/** Broken links between previously loaded structures must not consume contents or restore unrelated blocks. */
final class LegacyStructureCases {
    private static final String HELD = "LiequanHeldBlockData";
    private static final BlockPos FAR = new BlockPos(28014, 118, -11970);
    private static final BlockPos HERE = new BlockPos(3, 118, 3);
    private static final int FLAGS = Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_CLIENTS;

    private static void read(ServerLevel level, BlockEntityBase block, CompoundTag data) {
        var source = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data);
        block.loadCustomOnly(source);
        block.setChanged();
    }

    private static CompoundTag positions(BlockPos... points) {
        var tag = new CompoundTag();
        var list = new ListTag();
        for (var point : points) list.add(BlockPos.CODEC.encodeStart(NbtOps.INSTANCE, point).getOrThrow());
        tag.put("PosListData", list);
        return tag;
    }

    private static CompoundTag items() {
        var root = new CompoundTag();
        var stored = new CompoundTag();
        var list = new ListTag();
        var item = new CompoundTag();
        item.putString("id", "touhou_little_maid:sealed_legacy_item");
        var fields = new CompoundTag();
        var raw = new CompoundTag();
        raw.putString("id", "removed:old_item");
        raw.putByteArray("Original", new byte[3 << 20]);
        fields.put("touhou_little_maid:sealed_stack", raw);
        item.put("components", fields);
        list.add(item);
        stored.put("stacks", list);
        root.put("StorageItem", stored);
        return root;
    }

    static void run(ServerLevel level) {
        var bad = new ArrayList<String>();
        var access = level.registryAccess();
        var state = InitBlocks.ALTAR.defaultBlockState();
        var matState = InitBlocks.PICNIC_MAT.defaultBlockState();
        var side = matState.setValue(BlockPicnicMat.PART, PicnicMatPart.SIDE);
        check(!level.hasChunkAt(FAR), "unrelated region already present");
        var altar = new BlockEntityAltar(HERE, state);
        var mat = new BlockEntityPicnicMat(HERE, side);
        var broken = new CompoundTag();
        broken.put("StorageBlockList", positions(HERE, FAR));
        broken.put("CanPlaceItemPosList", positions(HERE, FAR, FAR, FAR, FAR, FAR));
        broken.put("StorageBlockStateId", stateFor("minecraft:barrel"));
        broken.putString("Direction", "up");
        read(level, altar, broken);
        if (!altar.getBlockPosList().getData().isEmpty() || !altar.getCanPlaceItemPosList().getData().isEmpty()
                || altar.getStorageState().hasBlockEntity() || !altar.getDirection().getAxis().isHorizontal()
                || !held(level, altar, broken)) bad.add("altar-links");
        var matTag = new CompoundTag();
        matTag.store("CenterPos", BlockPos.CODEC, FAR);
        var ids = new ListTag();
        for (int i = 0; i < 7; i++) ids.add(new CompoundTag());
        matTag.put("SitIds", ids);
        read(level, mat, matTag);
        if (!mat.getCenterPos().equals(HERE) || !held(level, mat, matTag)) bad.add("picnic-links");

        var source = items();
        for (var block : List.of(altar, mat, new BlockEntityShrine(HERE, InitBlocks.SHRINE.defaultBlockState()))) {
            read(level, block, source);
            var full = block.saveCustomOnly(access);
            var shown = block.getUpdateTag(access);
            if (!LegacyRecord.networkable(shown) || shown.contains(HELD)) bad.add("wire-" + block.getClass().getSimpleName());
            var row = full.getCompoundOrEmpty("StorageItem").getListOrEmpty("stacks").getCompoundOrEmpty(0);
            if (!row.getCompoundOrEmpty("components").equals(source.getCompoundOrEmpty("StorageItem")
                    .getListOrEmpty("stacks").getCompoundOrEmpty(0).getCompoundOrEmpty("components"))) {
                bad.add("lost-storage-" + block.getClass().getSimpleName());
            }
            read(level, block, new CompoundTag());
            if (!firstStored(level, block).isEmpty()) bad.add("stale-" + block.getClass().getSimpleName());
            var one = new CompoundTag();
            one.putString("id", "touhou_little_maid:photo");
            var direct = new CompoundTag();
            direct.put("StorageItem", one);
            read(level, block, direct);
            var saved = block.saveCustomOnly(access);
            read(level, block, saved);
            var after = firstStored(level, block);
            if (!after.getStringOr("id", "").equals("touhou_little_maid:sealed_legacy_item")
                    || !after.getCompoundOrEmpty("components").getCompoundOrEmpty("touhou_little_maid:sealed_stack")
                    .getCompoundOrEmpty("LiequanMalformedInventory").equals(direct)) {
                bad.add("malformed-" + block.getClass().getSimpleName());
            }
        }
        largeSwitcher(level, bad);

        var other = HERE.east(2);
        for (var pos : List.of(HERE, other)) {
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), FLAGS);
            level.setBlock(pos, state, FLAGS);
            var data = new CompoundTag();
            data.put("StorageBlockList", pos.equals(HERE) ? positions(pos, other) : positions(pos));
            data.put("StorageBlockStateId", stateFor("minecraft:oak_log"));
            read(level, (BlockEntityAltar) level.getBlockEntity(pos), data);
        }
        InitBlocks.ALTAR.playerWillDestroy(level, HERE, state, owner(level));
        if (!level.getBlockState(other).is(InitBlocks.ALTAR)) bad.add("neighbor-altar");
        for (var pos : List.of(HERE, other)) {
            level.setBlock(pos, matState, FLAGS);
            var center = (BlockEntityPicnicMat) level.getBlockEntity(pos);
            center.setCenterPos(pos);
        }
        InitBlocks.PICNIC_MAT.playerWillDestroy(level, HERE, matState, owner(level));
        if (!level.getBlockState(other).is(InitBlocks.PICNIC_MAT)) bad.add("neighbor-picnic");
        var centerDrops = level.getEntitiesOfClass(ItemEntity.class, new AABB(HERE).inflate(1.0),
                item -> item.getItem().is(InitItems.PICNIC_BASKET));
        if (centerDrops.size() != 1 || centerDrops.getFirst().getItem().getCount() != 1) bad.add("center-basket");
        centerDrops.forEach(ItemEntity::discard);
        for (var pos : List.of(HERE, other)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
        level.setBlock(HERE, side, FLAGS);
        var loose = (BlockEntityPicnicMat) level.getBlockEntity(HERE);
        var oldSide = new CompoundTag();
        var extra = new CompoundTag();
        var stale = new ListTag();
        var treasure = new CompoundTag();
        treasure.putString("id", "minecraft:diamond");
        treasure.putInt("count", 6);
        stale.add(treasure);
        extra.put("stacks", stale);
        oldSide.put("StorageItem", extra);
        oldSide.store("CenterPos", BlockPos.CODEC, FAR);
        read(level, loose, oldSide);
        InitBlocks.PICNIC_MAT.playerWillDestroy(level, HERE, side, owner(level));
        level.setBlock(HERE, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(HERE).inflate(1.0),
                item -> item.getItem().is(Items.DIAMOND) || item.getItem().is(InitItems.PICNIC_BASKET));
        System.out.println("TLM_PROBE CHECK center baskets=" + centerDrops.size() + " then isolated side drops="
                + drops.stream().map(item -> item.getItem().toString()).toList());
        if (drops.size() != 1 || !drops.getFirst().getItem().is(Items.DIAMOND)
                || drops.getFirst().getItem().getCount() != 6) bad.add("lost-loose-mat");
        drops.forEach(ItemEntity::discard);
        if (level.hasChunkAt(FAR)) bad.add("remote-chunk");
        System.out.println("TLM_PROBE CHECK old multi-block links, unrelated centers, 3 large block inventories " + bad);
        check(bad.isEmpty(), "unsafe structure recovery " + bad);
    }

    private static CompoundTag firstStored(ServerLevel level, BlockEntityBase block) {
        return block.saveCustomOnly(level.registryAccess()).getCompoundOrEmpty("StorageItem")
                .getListOrEmpty("stacks").getCompoundOrEmpty(0);
    }

    private static void largeSwitcher(ServerLevel level, List<String> bad) {
        var block = new BlockEntityModelSwitcher(HERE, InitBlocks.MODEL_SWITCHER.defaultBlockState());
        var data = new CompoundTag();
        var rows = new ListTag();
        int max = BlockEntityModelSwitcher.MAX_ROWS;
        for (int i = 0; i < max; i++) {
            var row = new CompoundTag();
            row.putString("model_id", "touhou_little_maid:hakurei_reimu");
            row.putString("text", "旧编号" + i);
            row.putString("direction", "south");
            rows.add(row);
        }
        data.put("InfoList", rows);
        data.putInt("ListIndex", max - 1);
        read(level, block, data);
        var access = level.registryAccess();
        if (block.getInfoList().size() != max || block.saveCustomOnly(access).contains(HELD)
                || !rows.equals(block.getUpdateTag(access).get("InfoList"))) bad.add("short-model-rows");
        var ops = RegistryOps.create(NbtOps.INSTANCE, access);
        var item = ItemModelSwitcher.blockEntityToItemStack(access, block);
        var encoded = ItemStack.CODEC.encodeStart(ops, item).getOrThrow();
        var loaded = LegacyStack.guard(ItemStack.CODEC).parse(ops, encoded).getOrThrow();
        var fresh = new BlockEntityModelSwitcher(HERE, block.getBlockState());
        ItemModelSwitcher.itemStackToBlockEntity(access, loaded, fresh);
        if (!loaded.is(InitItems.MODEL_SWITCHER) || fresh.getInfoList().size() != max
                || fresh.getIndex() != max - 1 || !rows.equals(fresh.saveCustomOnly(access).get("InfoList"))) {
            bad.add("short-model-item");
        }
        System.out.println("TLM_PROBE CHECK switcher " + max + " real short entries, last row and item round trip");
    }

    private static boolean held(ServerLevel level, BlockEntityBase block, CompoundTag source) {
        var access = level.registryAccess();
        var saved = block.saveCustomOnly(access);
        read(level, block, saved);
        var after = block.saveCustomOnly(access);
        var held = after.getCompoundOrEmpty(HELD);
        return saved.equals(after) && !block.getUpdateTag(access).contains(HELD)
                && source.entrySet().stream().allMatch(e -> e.getValue().equals(held.get(e.getKey())));
    }

    private static CompoundTag stateFor(String name) {
        var tag = new CompoundTag();
        tag.putString("Name", name);
        return tag;
    }
}
