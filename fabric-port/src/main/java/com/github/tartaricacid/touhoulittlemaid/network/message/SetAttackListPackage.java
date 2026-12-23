package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.entity.data.AttackListData;
import com.github.tartaricacid.touhoulittlemaid.entity.misc.MonsterType;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.task.AttackTaskConfigContainer;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;

import java.util.HashMap;
import java.util.Map;

import static com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment.ATTACK_LIST;
import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record SetAttackListPackage(int entityId, int containerId,
                                   Map<Identifier, MonsterType> attackGroups) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SetAttackListPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("set_attack_list"));
    public static final StreamCodec<ByteBuf, Map<Identifier, MonsterType>> LIST_STREAM_CODEC = ByteBufCodecs.map(HashMap::new,
            Identifier.STREAM_CODEC,
            ByteBufCodecs.fromCodec(MonsterType.CODEC),
            65536
    );

    public static final StreamCodec<ByteBuf, SetAttackListPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, SetAttackListPackage::entityId,
            ByteBufCodecs.VAR_INT, SetAttackListPackage::containerId,
            LIST_STREAM_CODEC, SetAttackListPackage::attackGroups,
            SetAttackListPackage::new
    );

    public static void handle(SetAttackListPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> writeList(message, context.player()));
    }

    private static void writeList(SetAttackListPackage message, Player sender) {
        if (sender.containerMenu instanceof AttackTaskConfigContainer menu
                && menu.isValidFor(sender, message.entityId, message.containerId)) {
            menu.getMaid().setAttached(ATTACK_LIST, new AttackListData(message.attackGroups));
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
