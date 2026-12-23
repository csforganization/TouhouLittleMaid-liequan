package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.UUID;

/** Isolated server only. Do not supply attack memories, animations or targets to active AI. */
public final class AimProbe implements DedicatedServerModInitializer {
    private static EntityMaid maid(ServerLevel level, int i) {
        var m = (EntityMaid) level.getEntity(new UUID(0, 10200 + i));
        if (m == null || !m.entityTags().contains("aim_test")) throw new IllegalArgumentException("Fixture " + i);
        return m;
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((d, c, s) -> {
            d.register(Commands.literal("tlm_aim_idle").requires(src -> src.getEntity() == null).executes(ctx -> {
                maid(ctx.getSource().getLevel(), 2).setTask(TaskManager.getIdleTask());
                System.out.println("TLM_AIM_IDLE");
                return 1;
            }));
            for (var label : List.of("initial", "fight", "clear", "again", "change", "save", "restart")) {
                d.register(Commands.literal("tlm_aim_" + label).requires(src -> src.getEntity() == null).executes(ctx -> {
                    for (int i = 1; i <= 6; i++) {
                        var m = maid(ctx.getSource().getLevel(), i);
                        var target = m.getTarget();
                        long flags = ((AttachmentTarget) m).getAttachedOrCreate(InitDataAttachment.ANIMATION).booleanValue();
                        System.out.printf("TLM_AIM %s %d %s %b %b %b %b %d %d %d%n", label, i, m.getTask().getUid().getPath(),
                                m.isPassenger(), m.isSwingingArms(), m.isChargingCrossbow(), m.isUsingItem(),
                                target == null ? 0 : target.getUUID().getLeastSignificantBits(), m.getMainHandItem().getDamageValue(), flags);
                    }
                    System.out.println("TLM_AIM_DONE " + label);
                    return 1;
                }));
            }
        });
    }
}
