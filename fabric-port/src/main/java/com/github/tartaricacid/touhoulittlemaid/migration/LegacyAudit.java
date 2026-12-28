package com.github.tartaricacid.touhoulittlemaid.migration;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.data.BackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static com.github.tartaricacid.touhoulittlemaid.migration.WorldFiles.require;

/** 全量预检和载体首次出现时都先严格检查，避免宽松解码把损坏槽当作空槽。 */
final class LegacyAudit {
    static final String NS = "touhou_little_maid:";
    static final String INFO = NS + "maid_info";
    static final String ATTACHMENTS = "fabric:attachments";
    static final Map<String, Integer> INVENTORIES = Map.of(
            "MaidInventory", 36, "MaidBaubleInventory", 30, "MaidTaskInventory", 9, "MaidHideInventory", 1);
    private static final List<AttachmentType<?>> MAID_TYPES = List.of(
            InitDataAttachment.PROFILE, InitDataAttachment.STATS, InitDataAttachment.TASK,
            InitDataAttachment.CONFIG, InitDataAttachment.ANIMATION, InitDataAttachment.ATTACK_LIST,
            InitDataAttachment.GAME, InitDataAttachment.BACKPACK, InitDataAttachment.LEGACY_BACKPACK);
    private static final List<AttachmentType<?>> PLAYER_TYPES = List.of(
            InitDataAttachment.POWER_NUM, InitDataAttachment.MAID_NUM, InitDataAttachment.CHAT_TOKENS);
    private static final Codec<List<LLMMessage>> CHAT = LLMMessage.CODEC.listOf();
    final RegistryOps<Tag> ops;
    long stacks, units;
    int furnaces, tanks, compactTanks, legacyBoards, ysm, unknownVoice, playerBalances, policies;

    LegacyAudit(RegistryAccess registries) {
        ops = RegistryOps.create(NbtOps.INSTANCE, registries);
    }

    private void validate(CompoundTag attachments, List<AttachmentType<?>> types) throws IOException {
        for (var type : types) {
            String key = type.identifier().toString();
            Tag tag = attachments.get(key);
            if (tag != null) require(type.persistenceCodec().parse(ops, tag).isSuccess(), "无法读取附件 " + key);
        }
    }

    void player(CompoundTag root) throws IOException {
        LegacyContainers.player(root);
        require(!root.contains(ATTACHMENTS) || root.get(ATTACHMENTS) instanceof CompoundTag, "玩家附件损坏");
        var data = root.getCompoundOrEmpty(ATTACHMENTS);
        require(LegacyPlayerData.valid(data), "玩家数值附件损坏");
        validate(data, PLAYER_TYPES);
        if (data.get(NS + "power") instanceof CompoundTag power) {
            float value = power.getFloatOr("power", Float.NaN);
            require(Float.isFinite(value) && value >= 0 && value <= ServerConfig.playerPowerLimit(),
                    "玩家 P 点异常或高于目标服上限，请先核对上限");
            playerBalances++;
        }
    }

    void maidAttachments(CompoundTag data) throws IOException {
        validate(data, MAID_TYPES);
        if (data.get(NS + "config") instanceof CompoundTag config) {
            float frequency = config.getFloatOr("sound_freq", Float.NaN);
            require(frequency >= 0 && frequency <= 1, "女仆音量频率越界");
        }
    }

    void maid(CompoundTag tag, boolean film) throws IOException {
        maid(tag, film, false);
    }

    void maid(CompoundTag tag, boolean film, boolean converted) throws IOException {
        LegacyRecord.maid(tag, ops);
        LegacyContainers.equipment(tag);
        require(!tag.contains("LiequanGeneration") && !tag.contains("LiequanRevision")
                && (converted || !tag.contains("MaidBackpackState") && !tag.contains(LegacyEncounter.CONVERTED)
                && !tag.contains("MaidAutomation")), "已含洌泉数据，不能当作原版迁移");
        if (converted) {
            require(!tag.getCompoundOrEmpty(ATTACHMENTS).contains(LegacyBackpack.KEY), "重复的背包状态");
            require(!tag.contains("MaidBackpackState") || tag.get("MaidBackpackState") instanceof CompoundTag,
                    "背包状态损坏");
            var state = tag.getCompoundOrEmpty("MaidBackpackState");
            require(state.size() <= 1 && (state.isEmpty() || state.get("tank") instanceof CompoundTag
                    || state.get("furnace") instanceof CompoundTag), "未知或重复的背包状态");
            if (state.contains("tank")) {
                var tank = state.getCompoundOrEmpty("tank");
                LegacyContainers.slots(tank, "Items", 2);
                fluid(tank.getCompoundOrEmpty("fluid"));
            }
            if (state.contains("furnace")) LegacyContainers.slots(state.getCompoundOrEmpty("furnace"), "Items", 3);
        }
        for (var inventory : INVENTORIES.entrySet()) {
            // 1.0.24 世界、备份、照片和魂符固定写出四组库存。只有胶片可能剔除整张空表。
            if (!film || tag.contains(inventory.getKey())) checkSlots(tag, inventory.getKey(), inventory.getValue());
        }
        if (tag.contains("MaidAIChat")) {
            require(tag.get("MaidAIChat") instanceof CompoundTag chat
                    && chat.values().stream().allMatch(value -> value instanceof StringTag), "女仆聊天设置损坏");
        }
        require(!tag.contains("MaidHistorySummary") || tag.get("MaidHistorySummary") instanceof StringTag, "摘要损坏");
        for (String field : List.of("YsmModelId", "YsmModelTexture", "YsmModelName")) {
            require(!tag.contains(field) || tag.get(field) instanceof StringTag, "旧模型字段异常 " + field);
        }
        if (tag.contains("MaidHistoryChat")) {
            require(tag.getListOrEmpty("MaidHistoryChat").size() <= 512
                    && CHAT.parse(ops, tag.get("MaidHistoryChat")).isSuccess(), "聊天记录超限或无法解析");
        }
        if (tag.getBooleanOr("IsYsmModel", false) || !tag.getStringOr("YsmModelId", "").isEmpty()) ysm++;
        require(!tag.contains(ATTACHMENTS) || tag.get(ATTACHMENTS) instanceof CompoundTag, "女仆附件损坏");
        var data = tag.getCompoundOrEmpty(ATTACHMENTS);
        maidAttachments(data);
        if (data.get(NS + "profile") instanceof CompoundTag profile) {
            if (!profile.contains("sound_pack_id")) unknownVoice++;
        }
        if (data.get(NS + "config") instanceof CompoundTag config) {
            if (config.contains("combat_response_policy")) policies++;
        }
        if (data.get(NS + "task") instanceof CompoundTag task) {
            var id = Identifier.tryParse(task.getStringOr("task_id", ""));
            require(id != null && TaskManager.findTask(id).isPresent(), "缺少女仆任务 " + id);
        }
        var type = data.getCompoundOrEmpty(BackpackData.KEY).getStringOr("type", NS + "empty");
        var bag = Identifier.tryParse(type);
        require(bag != null && BackpackManager.findBackpack(bag).isPresent(), "缺少女仆背包 " + bag);
        if (converted) {
            var state = tag.getCompoundOrEmpty("MaidBackpackState");
            require(!state.contains("tank") || type.equals(LegacyBackpack.TANK), "储罐状态和背包类型不符");
            require(!state.contains("furnace") || type.equals(LegacyBackpack.FURNACE), "熔炉状态和背包类型不符");
            require(!film || state.isEmpty(), "胶片仍有功能背包状态");
        }
        if (film) {
            require(tag.getCompoundOrEmpty("equipment").values().stream()
                    .noneMatch(value -> value instanceof CompoundTag item && !item.isEmpty()), "胶片内仍有未移交的装备");
        }
        if (data.get(LegacyBackpack.KEY) instanceof CompoundTag old && !old.isEmpty()) {
            if (film) {
                // 1.0.24 leaves a copy of the tank in the film after giving its backpack to the grave.
                require(old.getList("Items").filter(ListTag::isEmpty).isPresent(), "胶片内仍有未移交的功能槽物品");
                if (old.contains("Tanks")) {
                    require(old.get("Tanks") instanceof CompoundTag, "胶片流体状态损坏");
                    fluid(old.getCompoundOrEmpty("Tanks"));
                }
            } else {
                require(LegacyBackpack.convert(type, old) != null, "旧背包类型、物品或槽号异常 " + bag);
                if (type.equals(LegacyBackpack.TANK)) {
                    fluid(old.getCompoundOrEmpty("Tanks"));
                    tanks++;
                    if (old.getListOrEmpty("Items").size() == 1) compactTanks++;
                } else {
                    for (String field : List.of("BurnTime", "CookTime", "CookTimeTotal")) {
                        require(LegacyRecord.integer(old.get(field), 0, Integer.MAX_VALUE), "熔炉计时损坏 " + field);
                    }
                    furnaces++;
                }
            }
        }
    }

    static ListTag checkSlots(CompoundTag tag, String key, int size) throws IOException {
        var slots = tag.getCompoundOrEmpty(key).getList("stacks").orElse(null);
        require(slots != null && slots.size() == size, "槽位数量异常 " + key);
        for (int i = 0; i < slots.size(); i++) {
            if (!(slots.get(i) instanceof CompoundTag item) || !item.isEmpty() && item.getString("id").isEmpty()) {
                throw new IOException("无效槽位 " + key + "[" + i + "]");
            }
        }
        return slots;
    }

    private void fluid(CompoundTag fluid) throws IOException {
        require(LegacyComponents.fluid(fluid, ops), "流体数量越界或组件缺失，请恢复原联动模组");
    }

    void item(CompoundTag tag, String id) throws IOException {
        var key = Identifier.tryParse(id);
        require(key != null && BuiltInRegistries.ITEM.containsKey(key), "缺失的物品 " + key);
        require(!tag.contains("components") || tag.get("components") instanceof CompoundTag, "物品组件损坏 " + key);
        if (tag.contains("components")) {
            require(LegacyRecord.portableItem(tag), "物品或同步数据超限");
            require(LegacyComponents.valid(tag.getCompoundOrEmpty("components"), ops), "物品组件超限或数值异常 " + key);
        }
        LegacyContainers.component(tag.getCompoundOrEmpty("components"), id);
        for (String name : tag.getCompoundOrEmpty("components").keySet()) {
            var component = Identifier.tryParse(name.startsWith("!") ? name.substring(1) : name);
            require(component != null && BuiltInRegistries.DATA_COMPONENT_TYPE.containsKey(component),
                    "缺失的物品组件 " + component + " 物品 " + key);
        }
        var result = ItemStack.CODEC.parse(ops, tag).result();
        require(result.isPresent(), "物品或组件无法解码 " + key);
        var stack = result.get();
        require(!stack.isEmpty() && (!tag.contains("count") || LegacyRecord.integer(tag.get("count"), stack.getCount(), stack.getCount()))
                && BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(key), "物品数量或 ID 异常 " + key);
        if (tag.getCompoundOrEmpty("components").get(NS + "board_state") instanceof CompoundTag board
                && !board.contains("display")) legacyBoards++;
        stacks++;
        units += stack.getCount();
    }
}
