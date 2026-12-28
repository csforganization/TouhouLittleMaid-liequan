package com.github.tartaricacid.touhoulittlemaid.migration;

import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.Strategy;

import java.io.IOException;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;

import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.NS;
import static com.github.tartaricacid.touhoulittlemaid.migration.WorldFiles.require;

/** Check physical slots before ItemStack codecs or vanilla loading can silently collapse duplicate entries. */
final class LegacyContainers {
    private static final Codec<PalettedContainerRO<BlockState>> BLOCKS = PalettedContainer.codecRO(
            BlockState.CODEC, Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY), Blocks.AIR.defaultBlockState());

    private final Codec<PalettedContainerRO<Holder<Biome>>> biomes;

    LegacyContainers(RegistryAccess registries) {
        Registry<Biome> registry = registries.lookupOrThrow(Registries.BIOME);
        biomes = PalettedContainer.codecRO(registry.holderByNameCodec(),
                Strategy.createForBiomes(registry.asHolderIdMap()), registry.getOrThrow(Biomes.PLAINS));
    }

    static void player(CompoundTag player) throws IOException {
        slots(player, "Inventory", 36);
        slots(player, "EnderItems", 27);
        equipment(player);
    }

    static void equipment(CompoundTag entity) throws IOException {
        if (!entity.contains("equipment")) return;
        require(entity.get("equipment") instanceof CompoundTag, "装备表格式损坏");
        for (var entry : entity.getCompoundOrEmpty("equipment").entrySet()) {
            require(EquipmentSlot.CODEC.byName(entry.getKey()) != null && entry.getValue() instanceof CompoundTag item
                    && (item.isEmpty() || item.getString("id").isPresent()), "装备槽位异常 " + entry.getKey());
        }
    }

    static void container(CompoundTag tag, String id) throws IOException {
        int size = switch (id) {
            case "minecraft:barrel", "minecraft:chest", "minecraft:trapped_chest", "minecraft:shulker_box",
                    "minecraft:chest_minecart", NS + "snack_cabinet" -> 27;
            case "minecraft:dispenser", "minecraft:dropper", "minecraft:crafter" -> 9;
            case "minecraft:hopper", "minecraft:hopper_minecart", "minecraft:brewing_stand" -> 5;
            case "minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker" -> 3;
            case "minecraft:chiseled_bookshelf" -> 6;
            case "minecraft:campfire" -> 4;
            default -> id.startsWith("minecraft:") && (id.endsWith("_chest_boat") || id.endsWith("_chest_raft")) ? 27 : -1;
        };
        if (size > 0) slots(tag, "Items", size);
        if (id.equals(NS + "shrine") || id.equals(NS + "altar") || id.equals(NS + "picnic_mat")) {
            LegacyAudit.checkSlots(tag, "StorageItem", id.equals(NS + "picnic_mat") ? 9 : 1);
        }
    }

    static void component(CompoundTag components, String item) throws IOException {
        if (!components.contains("minecraft:container")) return;
        int size = item.startsWith("minecraft:") && item.endsWith("shulker_box") ? 27
                : item.equals(NS + "picnic_basket") ? 9 : 256;
        slots(components, "minecraft:container", size);
    }

    static void slots(CompoundTag tag, String key, int size) throws IOException {
        if (!tag.contains(key)) return;
        boolean wrapped = key.equals("minecraft:container");
        require(tag.get(key) instanceof ListTag, "无效容器列表 " + key);
        var seen = new BitSet(size);
        int index = 0;
        for (var value : tag.getListOrEmpty(key)) {
            require(value instanceof CompoundTag, "容器条目类型错误 " + key);
            var row = (CompoundTag) value;
            var slotKey = wrapped ? "slot" : "Slot";
            int slot = row.getIntOr(slotKey, -1);
            require(LegacyRecord.integer(row.get(slotKey), 0, size - 1) && !seen.get(slot),
                    "重复或越界的容器槽位 " + key + "[" + index + "] slot=" + slot);
            var item = wrapped ? row.getCompoundOrEmpty("item") : row;
            require(item.getString("id").filter(id -> !id.isEmpty()).isPresent(), "容器槽位缺少物品 " + key + "[" + index + "]");
            seen.set(slot);
            index++;
        }
    }

    private static void palette(CompoundTag raw, int y) throws IOException {
        var entries = raw.getListOrEmpty("palette");
        if (entries.isEmpty() || entries.size() > 4096) throw new IOException("方块调色板大小异常 Y=" + y);
        for (Tag entry : entries) {
            if (!(entry instanceof CompoundTag state)) throw new IOException("方块条目损坏 Y=" + y);
            var name = Identifier.tryParse(state.getStringOr("Name", ""));
            if (name == null || !BuiltInRegistries.BLOCK.containsKey(name)) {
                throw new IOException("区段缺失方块 " + name);
            }
            if (!state.contains("Properties")) continue;
            if (!(state.get("Properties") instanceof CompoundTag values)) throw new IOException("方块属性损坏 " + name);
            var definition = BuiltInRegistries.BLOCK.getValue(name).getStateDefinition();
            for (var field : values.entrySet()) {
                var property = definition.getProperty(field.getKey());
                var value = field.getValue().asString();
                if (property == null || value.isEmpty() || property.getValue(value.get()).isEmpty()) {
                    throw new IOException("方块属性无法还原 " + name + " " + field.getKey() + " Y=" + y);
                }
            }
        }
    }

    // 26.2 的本地调色板按 long 对齐。原版能解码存储长度正确、但实际引用不存在条目的区段。
    private static boolean validIndices(CompoundTag raw, int cells, int minimumBits) {
        int count = raw.getListOrEmpty("palette").size();
        if (count < 1 || count > cells) return false;
        if (count == 1) return !raw.contains("data") || raw.get("data") instanceof LongArrayTag array && array.size() == 0;
        if (!(raw.get("data") instanceof LongArrayTag array)) return false;
        int bits = Math.max(minimumBits, Integer.SIZE - Integer.numberOfLeadingZeros(count - 1));
        int perWord = Long.SIZE / bits;
        if (array.size() != Math.ceilDiv(cells, perWord)) return false;
        if (count == (1 << bits)) return true;
        long mask = (1L << bits) - 1;
        for (long word : array.getAsLongArray()) {
            for (int i = 0; i < perWord && cells > 0; i++, cells--) {
                if ((word & mask) >= count) return false;
                word >>>= bits;
            }
        }
        return true;
    }

    /** A valid chest tag under air or the wrong block is discarded by the game even if all its items decode. */
    int blocks(CompoundTag chunk, RegistryOps<Tag> ops) throws IOException {
        require(!chunk.contains("sections") || chunk.get("sections") instanceof ListTag, "区段列表损坏");
        var palettes = new HashMap<Integer, PalettedContainerRO<BlockState>>();
        for (Tag entry : chunk.getListOrEmpty("sections")) {
            if (!(entry instanceof CompoundTag section)) throw new IOException("区段条目损坏");
            if (!section.contains("block_states")) continue; // light-only sections
            int y = section.getIntOr("Y", Integer.MIN_VALUE);
            if (y == Integer.MIN_VALUE || palettes.containsKey(y)) throw new IOException("区段坐标异常");
            var raw = section.getCompoundOrEmpty("block_states");
            palette(raw, y);
            if (!validIndices(raw, 4096, 4)) throw new IOException("区段方块状态或压缩数据无法解码 Y=" + y);
            var states = BLOCKS.parse(ops, raw).result()
                    .orElseThrow(() -> new IOException("区段方块状态或压缩数据无法解码 Y=" + y));
            if (!section.contains("biomes")) throw new IOException("区段缺少生物群系数据 Y=" + y);
            var climate = section.getCompoundOrEmpty("biomes");
            if (!validIndices(climate, 64, 1) || biomes.parse(ops, climate).result().isEmpty()) {
                throw new IOException("区段生物群系或压缩数据无法解码 Y=" + y);
            }
            palettes.put(y, states);
        }
        if (!chunk.contains("block_entities")) return palettes.size();
        require(chunk.get("block_entities") instanceof ListTag, "方块实体列表损坏");
        var entities = chunk.getListOrEmpty("block_entities");
        if (entities.isEmpty()) return palettes.size();
        var positions = new HashSet<BlockPos>();
        for (Tag entry : entities) {
            require(entry instanceof CompoundTag, "方块实体条目损坏");
            var tag = (CompoundTag) entry;
            String id = tag.getStringOr("id", "");
            int x = tag.getIntOr("x", Integer.MIN_VALUE);
            int y = tag.getIntOr("y", Integer.MIN_VALUE);
            int z = tag.getIntOr("z", Integer.MIN_VALUE);
            var pos = new BlockPos(x, y, z);
            require(x >> 4 == chunk.getIntOr("xPos", -1) && z >> 4 == chunk.getIntOr("zPos", -1)
                    && positions.add(pos), "方块实体位置重复或越界 " + pos.toShortString());
            if (id.equals("DUMMY")) continue; // vanilla generation placeholder
            var key = Identifier.tryParse(id);
            require(key != null && BuiltInRegistries.BLOCK_ENTITY_TYPE.containsKey(key), "缺失的方块实体 " + id);
            int sectionY = y >> 4;
            var states = palettes.get(sectionY);
            require(states != null, "缺少方块实体所在的区段 " + pos.toShortString());
            var state = states.get(x & 15, y & 15, z & 15);
            require(BuiltInRegistries.BLOCK_ENTITY_TYPE.getValue(key).isValid(state),
                    "方块与方块实体不匹配 " + id + " @ " + pos.toShortString());
        }
        return palettes.size();
    }
}
