package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;

import java.util.UUID;

/** Console observations only. Read the index for the first time after the server restarts. */
public final class RecallProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (boolean index : new boolean[]{false, true}) {
                dispatcher.register(Commands.literal(index ? "tlm_recall_index" : "tlm_recall_visible")
                        .requires(source -> source.getEntity() == null).executes(ctx -> {
                            var level = ctx.getSource().getLevel();
                            var data = index ? MaidWorldData.get(level) : null;
                            for (int id = 6801; id <= 6808; id++) {
                                var uuid = new UUID(0, id);
                                var entity = level.getEntity(uuid);
                                String state = entity instanceof EntityMaid maid
                                        ? "pos=" + maid.position() + " ticks=" + maid.tickCount + " home=" + maid.isHomeModeEnable()
                                        + " movable=" + maid.canBrainMoving() + " ai=" + !maid.isNoAi()
                                        + " ownerOnline=" + (maid.getOwner() != null)
                                        + " ticking=" + level.isPositionEntityTicking(maid.blockPosition()) : "absent";
                                System.out.println("TLM_RECALL id=" + id + " " + state
                                        + " indexed=" + (index ? data.containsMaid(uuid) : "unread"));
                            }
                            return 1;
                        }));
            }
        });
    }
}
