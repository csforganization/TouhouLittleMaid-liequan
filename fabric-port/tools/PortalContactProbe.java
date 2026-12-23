package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;

/** Observe transient contact and recall interpolation, neither of which is in saved NBT. */
public final class PortalContactProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_portal_contact").requires(src -> src.getEntity() == null)
                        .executes(ctx -> {
                            for (var entity : ctx.getSource().getLevel().getAllEntities()) {
                                if (entity instanceof EntityMaid maid && maid.entityTags().contains("tlm_test")) {
                                    var contact = maid.portalProcess;
                                    String state = contact == null ? "none" : contact.isInsidePortalThisTick() ? "pending" : "stale";
                                    var movement = maid.getInterpolation();
                                    System.out.println("TLM_PORTAL_CONTACT " + state + " moving="
                                            + movement.hasActiveInterpolation() + " " + maid.getUUID()
                                            + " pos=" + maid.position() + " target=" + movement.position());
                                    return 1;
                                }
                            }
                            System.out.println("TLM_PORTAL_CONTACT missing");
                            return 0;
                        })));
    }
}
