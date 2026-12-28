package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTaskEnableEvent;
import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.TabIndex;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.task.TaskConfigContainer;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record MaidTaskPackage(int id, int containerId, Identifier uid) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<MaidTaskPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("maid_task"));
    public static final StreamCodec<ByteBuf, MaidTaskPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, MaidTaskPackage::id,
            ByteBufCodecs.VAR_INT, MaidTaskPackage::containerId,
            Identifier.STREAM_CODEC, MaidTaskPackage::uid,
            MaidTaskPackage::new
    );

    public MaidTaskPackage(AbstractMaidContainer menu, Identifier uid) {
        this(menu.getMaid().getId(), menu.containerId, uid);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(MaidTaskPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer sender = context.player();
            if (!(sender.containerMenu instanceof AbstractMaidContainer menu)
                    || menu.containerId != message.containerId || !menu.isValidFor(sender, message.id)) {
                return;
            }
            EntityMaid maid = menu.getMaid();
            // An unknown request is not an explicit choice of idle. Saved task fallback is separate.
            IMaidTask task = TaskManager.findTask(message.uid).orElse(null);
            if (task == null || ServerConfig.taskDisabled(message.uid.toString())) {
                return;
            }
            boolean idle = task == TaskManager.getIdleTask();
            if (!idle) {
                MaidTaskEnableEvent event = new MaidTaskEnableEvent(task, maid);
                MaidTaskEnableEvent.CALLBACK.invoker().onMaidTaskEnable(event);
                if (event.isCanceled()) {
                    return;
                }
            }
            if (!task.isEnable(maid)) {
                return;
            }
            maid.setTask(task);
            if (!idle) {
                InitTrigger.MAID_EVENT.trigger(sender, TriggerType.SWITCH_TASK);
            }
            if (menu instanceof TaskConfigContainer) {
                maid.openMaidGui(sender, TabIndex.TASK_CONFIG);
            }
        });
    }
}
