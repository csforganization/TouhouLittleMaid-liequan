package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntitySit;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record MaidConfigPackage(int id, int containerId, Action action) implements CustomPacketPayload {
    public enum Action {
        HOME, PICKUP, RIDE, SCHEDULE
    }

    public static final CustomPacketPayload.Type<MaidConfigPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("maid_config"));
    public static final StreamCodec<ByteBuf, MaidConfigPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, MaidConfigPackage::id,
            ByteBufCodecs.VAR_INT, MaidConfigPackage::containerId,
            ByteBufCodecs.STRING_UTF8.map(Action::valueOf, Action::name), MaidConfigPackage::action,
            MaidConfigPackage::new
    );

    public MaidConfigPackage(AbstractMaidContainer menu, Action action) {
        this(menu.getMaid().getId(), menu.containerId, action);
    }

    public static void handle(MaidConfigPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer sender = context.player();
            if (!(sender.containerMenu instanceof AbstractMaidContainer menu)
                    || menu.containerId != message.containerId || !menu.isValidFor(sender, message.id)) {
                return;
            }
            // Resolve every click against the latest server state, never a snapshot of the other buttons.
            EntityMaid maid = menu.getMaid();
            switch (message.action) {
                case HOME -> handleHome(sender, maid);
                case PICKUP -> maid.setPickup(!maid.isPickup());
                case RIDE -> {
                    maid.setRideable(!maid.isRideable());
                    Entity vehicle = maid.getVehicle();
                    if (!maid.isRideable() && vehicle != null && !isStopRideBlocklist(vehicle)) {
                        maid.stopRiding();
                    }
                }
                case SCHEDULE -> {
                    MaidSchedule[] modes = MaidSchedule.values();
                    maid.setSchedule(modes[(maid.getSchedule().ordinal() + 1) % modes.length]);
                    InitTrigger.MAID_EVENT.trigger(sender, TriggerType.SWITCH_SCHEDULE);
                }
            }
        });
    }

    private static boolean isStopRideBlocklist(Entity vehicle) {
        // 娱乐方块骑乘不受影响
        boolean isSit = vehicle instanceof EntitySit;
        // 飞行中的扫帚不能脱离，有风险
        boolean isBroom = vehicle instanceof EntityBroom broom && !broom.onGround();
        return isSit || isBroom;
    }

    private static void handleHome(ServerPlayer sender, EntityMaid maid) {
        switch (maid.getSchedulePos().changeHomeMode(maid, !maid.isHomeModeEnable())) {
            case WRONG_DIMENSION -> ServerPlayNetworking.send(sender,
                    new CheckSchedulePosPacket("message.touhou_little_maid.check_schedule_pos.dimension"));
            case TOO_FAR -> ServerPlayNetworking.send(sender,
                    new CheckSchedulePosPacket("message.touhou_little_maid.check_schedule_pos.too_far"));
            case SUCCESS -> { }
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
