package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;

/** 庭灯和模型切换器用普通 Screen 而非菜单，需自行检查原方块是否仍可操作。 */
public final class BlockEditorAccess {
    private BlockEditorAccess() {
    }

    public static boolean stillValid(BlockEntity block, @Nullable Player player) {
        if (player == null || !player.isAlive() || player.isSpectator() || block.isRemoved()) {
            return false;
        }
        var level = player.level();
        var pos = block.getBlockPos();
        return block.getLevel() == level && level.isLoaded(pos) && level.mayInteract(player, pos)
                && Container.stillValidBlockEntity(block, player);
    }

    public static void open(ServerPlayer player, BlockEntity block, CustomPacketPayload screen) {
        if (stillValid(block, player)) {
            // 只记住该玩家最后打开的实例，不让坐标相同的替换件接收原窗口的修改。
            player.setAttached(InitDataAttachment.BLOCK_EDITOR, new WeakReference<>(block));
            ServerPlayNetworking.send(player, screen);
        }
    }

    @Nullable
    public static BlockEntity current(ServerPlayer player, BlockPos pos) {
        var opened = player.getAttached(InitDataAttachment.BLOCK_EDITOR);
        var block = opened == null ? null : opened.get();
        return block != null && pos.equals(block.getBlockPos()) && stillValid(block, player) ? block : null;
    }
}
