package com.github.tartaricacid.touhoulittlemaid.init;

import com.github.tartaricacid.touhoulittlemaid.data.ChatTokensAttachment;
import com.github.tartaricacid.touhoulittlemaid.data.MaidNumAttachment;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.data.*;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.ref.WeakReference;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public interface InitDataAttachment {
    static void init() {

    }

    // 玩家相关数据
    AttachmentType<MaidNumAttachment> MAID_NUM = MaidNumAttachment.TYPE;
    AttachmentType<PowerAttachment> POWER_NUM = PowerAttachment.TYPE;
    AttachmentType<ChatTokensAttachment> CHAT_TOKENS = ChatTokensAttachment.TYPE;
    // 只随异常玩家存档，绝不向客户端同步旧值或附件正文。重生与换维度继续保留。
    AttachmentType<CompoundTag> HELD_PLAYER_DATA = AttachmentRegistry.create(modLoc("held_player_data"),
            builder -> builder.persistent(CompoundTag.CODEC).copyOnDeath());
    // 仅服务端当前玩家对象持有，不存盘、不同步、不在重生时复制，也不保留区块。
    AttachmentType<WeakReference<BlockEntity>> BLOCK_EDITOR = AttachmentRegistry.create(modLoc("block_editor"));

    // 女仆相关数据

    // 模型和声音包 ID
    AttachmentType<ProfileData> PROFILE = ProfileData.TYPE;
    // 饥饿值、好感度、经验和雷击状态
    AttachmentType<StatsData> STATS = StatsData.TYPE;
    // 工作模式相关
    AttachmentType<TaskData> TASK = TaskData.TYPE;
    // 动画状态相关
    AttachmentType<AnimationData> ANIMATION = AnimationData.TYPE;
    // 女仆行为配置
    AttachmentType<ConfigData> CONFIG = ConfigData.TYPE;
    // 攻击目标列表
    AttachmentType<AttackListData> ATTACK_LIST = AttackListData.TYPE;
    // 背包类型
    AttachmentType<BackpackData> BACKPACK = BackpackData.TYPE;
    // 原 26.2 Fabric 专服保存的功能背包。只在读档时消费，不初始化、不同步。
    AttachmentType<CompoundTag> LEGACY_BACKPACK = AttachmentRegistry.createPersistent(
            modLoc("backpack_state"), CompoundTag.CODEC);
    // 对弈记录和当前对弈状态
    AttachmentType<GameData> GAME = GameData.TYPE;
}
