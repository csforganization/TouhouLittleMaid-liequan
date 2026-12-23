package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;

/** Console-only, read-only: the live passenger relation and body yaw are not both in player NBT. */
public final class CarryServerProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_carry_view").requires(src -> src.getEntity() == null)
                        .executes(ctx -> {
                            var level = ctx.getSource().getLevel();
                            for (var entity : level.getAllEntities()) {
                                if (entity instanceof EntityMaid maid && maid.entityTags().contains("tlm_test")
                                        && maid.getOwner() instanceof ServerPlayer p) {
                                    System.out.printf("TLM_ANCHOR server %s %s %s %s %s %s %s %s %s %s%n",
                                            level.getGameTime(), p.getId(), maid.getId(), p.getYRot(), p.getYHeadRot(),
                                            p.yBodyRot, p.position(), maid.position(), maid.getVehicle() == p,
                                            p.getFirstPassenger() == maid);
                                    return 1;
                                }
                            }
                            System.out.println("TLM_ANCHOR missing");
                            return 0;
                        })));
    }
}
