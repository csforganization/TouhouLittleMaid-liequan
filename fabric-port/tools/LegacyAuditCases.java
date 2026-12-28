package com.github.tartaricacid.touhoulittlemaid.migration;

import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.*;
import static com.github.tartaricacid.touhoulittlemaid.migration.WorldFiles.Kind;

/** Test-only. Taint in-memory copies of the actual original save, using the target's live registries. */
public final class LegacyAuditCases implements WorldFiles.Reader {
    private final RegistryAccess registries;
    private Sample near;
    private Sample far;
    private Sample player;
    private Sample index;
    private Sample barrel;
    private final java.util.ArrayList<String> unexpected = new java.util.ArrayList<>();
    private int rejected;

    private record Sample(Kind kind, String dimension, String location, CompoundTag root) {
        void submit(MigrationIndex target, CompoundTag data) throws IOException {
            target.accept(kind, dimension, location, data);
        }
    }

    private LegacyAuditCases(ServerLevel level) {
        registries = level.registryAccess();
    }

    public static void run(ServerLevel level) throws IOException {
        var cases = new LegacyAuditCases(level);
        Path source = level.getServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                .getParent().getParent().resolve("origin");
        new WorldFiles(source, cases, Set.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end")).scan();
        new LegacyRegionCases(source, cases.barrel.root).test();
        cases.test();
    }

    @Override
    public void accept(Kind kind, String dimension, String location, CompoundTag root) {
        if (!dimension.equals("minecraft:overworld") && kind != Kind.INDEX && kind != Kind.PLAYER) return;
        if (kind == Kind.PLAYER) player = new Sample(kind, dimension, location, root);
        if (kind == Kind.INDEX) index = new Sample(kind, dimension, location, root);
        if (kind == Kind.ENTITY && location.endsWith(" [0,0]")) {
            // The full integration path already checks the real death transition. Isolate each mutation below.
            root.getListOrEmpty("Entities").removeIf(t -> t instanceof CompoundTag e
                    && (NS + "maid").equals(e.getStringOr("id", "")) && e.getFloatOr("Health", 20) <= 0);
            near = new Sample(kind, dimension, location, root);
        }
        if (kind == Kind.ENTITY && location.endsWith(" [128,-128]")) far = new Sample(kind, dimension, location, root);
        if (kind == Kind.CHUNK && location.endsWith(" [128,-128]")) barrel = new Sample(kind, dimension, location, root);
    }

    private static CompoundTag tagged(CompoundTag root, String key, String id) {
        for (Tag tag : root.getListOrEmpty(key)) {
            if (tag instanceof CompoundTag row && id.equals(row.getStringOr("id", ""))) return row;
        }
        throw new AssertionError("fixture missing " + id);
    }

    private static CompoundTag maid(CompoundTag root) {
        return tagged(root, "Entities", NS + "maid");
    }

    private static CompoundTag grave(CompoundTag root) {
        return tagged(root, "Entities", NS + "tombstone");
    }

    private static CompoundTag oldBag(CompoundTag root) {
        return maid(root).getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(LegacyBackpack.KEY);
    }

    private static CompoundTag film(CompoundTag root) {
        return tagged(grave(root).getCompoundOrEmpty("TombstoneItems"), "stacks", NS + "film");
    }

    private static CompoundTag wood(CompoundTag chunk) {
        return tagged(chunk, "block_entities", "minecraft:barrel");
    }

    private static CompoundTag box(CompoundTag chunk) {
        return tagged(wood(chunk), "Items", "minecraft:shulker_box");
    }

    private static CompoundTag gem(CompoundTag root) {
        return tagged(maid(root).getCompoundOrEmpty("MaidInventory"), "stacks", "minecraft:diamond");
    }

    private void reject(Sample sample, Consumer<CompoundTag> change, String error) throws IOException {
        var audit = new MigrationIndex(registries);
        var data = sample.root.copy();
        change.accept(data);
        sample.submit(audit, data);
        String reason;
        try {
            audit.worldData();
            audit.archive();
            reason = String.join(" ", audit.errors());
        } catch (IOException expected) {
            reason = expected.getMessage() + " " + String.join(" ", audit.errors());
        }
        if (!reason.contains(error)) unexpected.add("expected " + error + ", got " + reason);
        rejected++;
    }

    private void test() throws IOException {
        for (Sample sample : List.of(near, far, player, barrel)) {
            var audit = new MigrationIndex(registries);
            sample.submit(audit, sample.root);
            if (!audit.errors().isEmpty()) throw new AssertionError(audit.errors());
        }
        reject(near, tag -> gem(tag).putString("id", "absent:gem"), "缺失的物品");
        reject(near, tag -> gem(tag).putInt("count", -4), "物品或组件无法解码");
        reject(near, tag -> gem(tag).getCompoundOrEmpty("components").putInt("absent:gem", 3), "缺失的物品组件");
        reject(near, tag -> gem(tag).getCompoundOrEmpty("components").putInt("minecraft:custom_name", 3), "物品或组件无法解码");
        reject(near, tag -> maid(tag).getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks").remove(0), "槽位数量异常");
        reject(near, tag -> oldBag(tag).putIntArray("ItemSlots", new int[]{1, 1}), "旧背包");
        reject(near, tag -> oldBag(tag).putIntArray("ItemSlots", new int[]{3}), "旧背包");
        reject(far, tag -> oldBag(tag).getCompoundOrEmpty("Tanks").putLong("amount", 5000000), "流体数量越界");
        reject(far, tag -> oldBag(tag).getCompoundOrEmpty("Tanks").getCompoundOrEmpty("variant")
                .putString("fluid", "absent:water"), "流体数量越界或组件缺失，请恢复原联动模组");
        reject(near, tag -> maid(tag).getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "task")
                .putString("task_id", "absent:job"), "缺少女仆任务");
        reject(far, tag -> maid(tag).getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "backpack")
                .putString("type", "absent:bag"), "缺少女仆背包");
        reject(near, tag -> maid(tag).putLong("LiequanGeneration", 1), "已含洌泉数据");
        reject(near, tag -> maid(tag).remove("MaidInventory"), "槽位数量异常");
        reject(near, tag -> maid(tag).remove("MaidHideInventory"), "槽位数量异常");
        reject(near, tag -> maid(tag).putDouble("LiequanGeneration", Double.NaN), "档案代次或修订号无效");
        reject(near, tag -> maid(tag).putLong("LiequanRevision", -1), "档案代次或修订号无效");
        reject(near, tag -> maid(tag).putInt("LiequanCarrierVersion", 9), "转换版本或代次冲突");
        reject(near, tag -> gem(tag).putLong("count", (1L << 32) + 12), "物品数量或 ID 异常");
        reject(near, tag -> oldBag(tag).putLong("BurnTime", (1L << 32) + 9), "熔炉计时损坏");
        reject(far, tag -> oldBag(tag).getCompoundOrEmpty("Tanks").putDouble("amount", Double.NaN), "流体数量越界");
        reject(near, tag -> maid(tag).getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "task")
                .putLong("restrict_radius", (1L << 32) + 7), "女仆活动半径异常");
        reject(near, tag -> {
            var equipment = new CompoundTag();
            equipment.put("mainhand", gem(tag).copy());
            film(tag).getCompoundOrEmpty("components").getCompoundOrEmpty(INFO).put("equipment", equipment);
        }, "胶片内仍有未移交的装备");
        reject(near, tag -> maid(tag).getCompoundOrEmpty("MaidSchedulePos").putString("Dimension", "bad dim"), "日程维度无效");
        reject(near, tag -> maid(tag).getCompoundOrEmpty("MaidSchedulePos").putIntArray("Idle", new int[2]), "日程坐标损坏");
        reject(near, tag -> maid(tag).getListOrEmpty("Pos").set(0, net.minecraft.nbt.DoubleTag.valueOf(Double.NaN)), "坐标无效");
        reject(near, tag -> maid(tag).getListOrEmpty("Motion").set(2, net.minecraft.nbt.DoubleTag.valueOf(Double.NaN)), "向量数值异常");
        reject(near, tag -> maid(tag).getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "task")
                .putInt("restrict_radius", Integer.MAX_VALUE), "女仆活动半径异常");
        reject(near, tag -> maid(tag).getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "profile")
                .putString("sound_pack_id", "a".repeat(32768)), "声音标识过长");
        reject(near, tag -> maid(tag).getCompoundOrEmpty(ATTACHMENTS).putInt("bad id", 0), "附件名称无效");
        reject(near, tag -> maid(tag).putInt("CustomName", 1), "名称无法解析");
        reject(near, tag -> grave(tag).putInt("MaidName", 1), "名称无法解析");
        reject(near, tag -> grave(tag).getListOrEmpty("Pos").set(1, net.minecraft.nbt.DoubleTag.valueOf(Double.NaN)), "坐标无效");
        reject(near, tag -> {
            var part = maid(tag);
            for (int i = 0; i < 153; i++) {
                var next = new CompoundTag();
                part.put("too_deep", next);
                part = next;
            }
        }, "实体数据超限");
        reject(near, tag -> tag.getListOrEmpty("Entities").add(maid(tag).copy()), "女仆 UUID 重复");
        reject(near, tag -> tag.getListOrEmpty("Entities").add(grave(tag).copy()), "重复墓碑");
        reject(near, tag -> grave(tag).remove("OwnerId"), "缺失或无效 UUID");
        reject(near, tag -> grave(tag).getCompoundOrEmpty("TombstoneItems").getListOrEmpty("stacks")
                .remove(255), "槽位数量异常");
        reject(near, tag -> film(tag).putInt("count", 2), "载体异常堆叠");
        reject(near, tag -> film(tag).remove("components"), "墓碑胶片 maid_info 缺失");
        reject(near, tag -> film(tag).getCompoundOrEmpty("components").getCompoundOrEmpty(INFO).remove("UUID"), "墓碑胶片身份缺失");
        reject(near, tag -> {
            maid(tag).remove("equipment");
            maid(tag).putFloat("Health", 0.0f);
        }, "死亡过渡缺少");
        reject(near, tag -> tagged(tag, "Entities", "minecraft:chest_minecart").putString("id", "absent:cart"), "缺失的实体");
        reject(barrel, tag -> tagged(tag, "block_entities", "minecraft:barrel").putString("id", "absent:crate"), "缺失的方块实体");
        reject(player, tag -> tag.getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "power")
                .putFloat("power", 900000f), "玩家 P 点异常");
        reject(player, tag -> tag.getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "power")
                .putFloat("power", Float.NaN), "玩家数值附件损坏");
        reject(player, tag -> tag.getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "maid_num")
                .putLong("num", (1L << 32) + 5), "玩家数值附件损坏");
        reject(player, tag -> tag.getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "chat_tokens")
                .putDouble("num", 2.75), "玩家数值附件损坏");
        reject(player, tag -> tag.put("Unverified", film(near.root).copy()), "无法确认是实物还是模板");
        reject(index, tag -> {}, "仅有索引");
        reject(index, tag -> {
            var rows = tag.getCompoundOrEmpty("data").getCompoundOrEmpty("MaidInfos").values().stream()
                    .filter(v -> v instanceof net.minecraft.nbt.ListTag list && !list.isEmpty()).findFirst().orElseThrow();
            ((net.minecraft.nbt.ListTag) rows).getCompoundOrEmpty(0).putString("Dimension", "bad dim");
        }, "旧世界索引不能完整解码");
        reject(near, tag -> maid(tag).getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "profile")
                .putString("model_id", "bad name"), "模型标识无效");
        reject(near, tag -> maid(tag).getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "task")
                .putInt("restrict_radius", -2), "活动半径异常");
        reject(near, tag -> maid(tag).getCompoundOrEmpty("MaidAIChat").putInt("LLMSite", 5), "聊天设置损坏");
        reject(near, tag -> maid(tag).getListOrEmpty("MaidHistoryChat").getCompoundOrEmpty(0).remove("game_time"), "聊天记录");
        reject(near, tag -> maid(tag).putInt("YsmModelId", 5), "旧模型字段异常");
        reject(barrel, tag -> tag.getListOrEmpty("sections").getCompoundOrEmpty(0)
                .getCompoundOrEmpty("biomes").getListOrEmpty("palette")
                .set(0, net.minecraft.nbt.StringTag.valueOf("absent:marsh")),
                "区段生物群系或压缩数据无法解码");
        reject(barrel, tag -> {
            var biomes = tag.getListOrEmpty("sections").getCompoundOrEmpty(0).getCompoundOrEmpty("biomes");
            biomes.getListOrEmpty("palette").add(net.minecraft.nbt.StringTag.valueOf("minecraft:desert"));
            biomes.remove("data");
        }, "区段生物群系或压缩数据无法解码");
        reject(barrel, tag -> {
            tag.remove("block_entities");
            tag.getListOrEmpty("sections").getCompoundOrEmpty(0).getCompoundOrEmpty("block_states")
                    .getListOrEmpty("palette").getCompoundOrEmpty(0).putString("Name", "absent:bricks");
        }, "区段缺失方块 absent:bricks");
        reject(barrel, tag -> {
            var props = new CompoundTag();
            props.putString("obsolete", "north");
            tag.getListOrEmpty("sections").getCompoundOrEmpty(0).getCompoundOrEmpty("block_states")
                    .getListOrEmpty("palette").getCompoundOrEmpty(0).put("Properties", props);
        }, "方块属性无法还原");
        reject(barrel, tag -> tag.getListOrEmpty("sections").getCompoundOrEmpty(0)
                .getCompoundOrEmpty("block_states").remove("data"), "区段方块状态或压缩数据无法解码");
        reject(barrel, tag -> {
            var blocks = tag.getListOrEmpty("sections").getCompoundOrEmpty(0).getCompoundOrEmpty("block_states");
            var packed = blocks.getLongArray("data").orElseThrow().clone();
            packed[0] |= 15L;
            blocks.putLongArray("data", packed);
        }, "区段方块状态或压缩数据无法解码");
        reject(barrel, tag -> {
            var climate = tag.getListOrEmpty("sections").getCompoundOrEmpty(0).getCompoundOrEmpty("biomes");
            var palette = climate.getListOrEmpty("palette");
            palette.add(net.minecraft.nbt.StringTag.valueOf("minecraft:desert"));
            palette.add(net.minecraft.nbt.StringTag.valueOf("minecraft:badlands"));
            climate.putLongArray("data", new long[]{0L, 3L});
        }, "区段生物群系或压缩数据无法解码");
        reject(barrel, tag -> wood(tag).putInt("x", 2052), "方块与方块实体不匹配");
        reject(barrel, tag -> wood(tag).putInt("x", 0), "方块实体位置重复或越界");
        reject(barrel, tag -> tag.getListOrEmpty("block_entities").add(wood(tag).copy()), "方块实体位置重复或越界");
        reject(barrel, tag -> box(tag).putByte("Slot", (byte) 27), "重复或越界");
        reject(barrel, tag -> box(tag).putByte("Slot", (byte) 12), "重复或越界");
        reject(barrel, tag -> box(tag).remove("id"), "容器槽位缺少物品");
        reject(barrel, tag -> box(tag).getCompoundOrEmpty("components").getListOrEmpty("minecraft:container")
                .getCompoundOrEmpty(1).putInt("slot", 0), "重复或越界");
        reject(barrel, tag -> box(tag).getCompoundOrEmpty("components").getListOrEmpty("minecraft:container")
                .getCompoundOrEmpty(1).putInt("slot", 40), "重复或越界");
        reject(player, tag -> tag.getListOrEmpty("Inventory").getCompoundOrEmpty(0).remove("Slot"), "重复或越界");
        reject(player, tag -> tag.getListOrEmpty("EnderItems").getCompoundOrEmpty(0).putByte("Slot", (byte) 30), "重复或越界");
        reject(player, tag -> tag.getCompoundOrEmpty("equipment").put("bad_slot", gem(near.root).copy()), "装备槽位异常");
        reject(near, tag -> tagged(tag, "Entities", "minecraft:chest_minecart").getListOrEmpty("Items")
                .getCompoundOrEmpty(0).remove("Slot"), "重复或越界");
        // Old death animation and the matching real film must yield only one record.
        var data = near.root.copy();
        var ghost = film(data).getCompoundOrEmpty("components").getCompoundOrEmpty(INFO).copy();
        ghost.put("Pos", maid(data).getListOrEmpty("Pos").copy());
        ghost.getCompoundOrEmpty(ATTACHMENTS).put(NS + "backpack",
                maid(far.root).getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(NS + "backpack").copy());
        ghost.putFloat("Health", 0.0f);
        ghost.putShort("DeathTime", (short) 9);
        data.getListOrEmpty("Entities").add(ghost);
        var audit = new MigrationIndex(registries);
        near.submit(audit, data);
        var alive = new MigrationIndex(registries);
        near.submit(alive, near.root);
        if (!audit.errors().isEmpty() || !audit.archive().equals(alive.archive())) throw new AssertionError(audit.errors());
        reject(near, tag -> {
            var orphan = ghost.copy();
            orphan.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks").set(12, gem(tag).copy());
            tag.getListOrEmpty("Entities").add(orphan);
        }, "死亡过渡库存与胶片不符");
        reject(near, tag -> {
            var wrong = ghost.copy();
            wrong.getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(LegacyBackpack.KEY)
                    .getCompoundOrEmpty("Tanks").putLong("amount", 12);
            tag.getListOrEmpty("Entities").add(wrong);
        }, "死亡过渡功能背包与胶片不符");
        // Unlinked grave inventories are real, even when no source can be inferred. Never guess by name.
        for (int n : List.of(0, 1, 2)) {
            var root = near.root.copy();
            var pile = grave(root).getCompoundOrEmpty("TombstoneItems").getListOrEmpty("stacks");
            var original = film(root);
            if (n == 0) pile.set(pile.indexOf(original), new CompoundTag());
            if (n == 1) grave(root).putIntArray("OwnerId", new int[]{0, 1, 0, 801});
            if (n == 2) {
                var another = original.copy();
                another.getCompoundOrEmpty("components").getCompoundOrEmpty(INFO).putIntArray("UUID", new int[]{0, 2, 0, 99});
                pile.set(255, another);
            }
            var unknown = new MigrationIndex(registries);
            near.submit(unknown, root);
            if (!unknown.errors().isEmpty() || unknown.graveDetails.size() != 1) throw new AssertionError(unknown.errors());
            var grave = unknown.graveDetails.values().iterator().next();
            if (grave.films() != n || grave.info().maidId().isPresent() || grave.units() <= 0
                    || unknown.entries.size() != alive.entries.size() - 1 + n) throw new AssertionError("unlinked grave " + n);
        }
        if (!unexpected.isEmpty()) throw new AssertionError(unexpected);
        System.out.println("TLM_PROBE CHECK migration negative=" + rejected + " matching death animation=1 unlinked graves=3");
    }
}
