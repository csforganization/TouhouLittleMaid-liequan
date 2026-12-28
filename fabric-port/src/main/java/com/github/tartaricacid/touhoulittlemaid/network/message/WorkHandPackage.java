package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;

/** 临时工作动作只传实体和物品的注册 ID，不发送物品组件、容器内容或还原包。 */
public record WorkHandPackage(int maidId, Item item) implements CustomPacketPayload {
    public static final Type<WorkHandPackage> TYPE = new Type<>(IdentifierUtil.modLoc("work_hand"));
    public static final StreamCodec<RegistryFriendlyByteBuf, WorkHandPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, WorkHandPackage::maidId, ByteBufCodecs.registry(Registries.ITEM), WorkHandPackage::item,
            WorkHandPackage::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** 没有近处观察者时，不为烹饪预备动作查询背包或盒袋。 */
    public static boolean hasViewer(EntityMaid maid) {
        if (!(maid.level() instanceof ServerLevel level) || level.players().isEmpty()) return false;
        for (var player : PlayerLookup.tracking(maid)) {
            if (player.distanceToSqr(maid) <= 48 * 48) return true;
        }
        return false;
    }

    public static void show(EntityMaid maid, Item item) {
        showIfTracked(maid, item);
    }

    public static boolean showIfTracked(EntityMaid maid, Item item) {
        if (!(maid.level() instanceof ServerLevel level) || level.players().isEmpty()) return false;
        WorkHandPackage packet = null;
        for (var player : PlayerLookup.tracking(maid)) {
            if (player.distanceToSqr(maid) > 48 * 48) continue;
            if (packet == null) packet = new WorkHandPackage(maid.getId(), item);
            ServerPlayNetworking.send(player, packet);
        }
        return packet != null;
    }

    public static void handle(WorkHandPackage message, ClientPlayNetworking.Context context) {
        context.client().execute(() -> {
            var level = context.client().level;
            if (level != null && level.getEntity(message.maidId()) instanceof EntityMaid maid) {
                maid.getAnimationManager().showWorkItem(message.item());
            }
        });
    }
}
