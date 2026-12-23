package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

import java.util.UUID;

/** Observe loaded health before the first world tick, then only changes. */
public final class NimbleLoadProbe implements DedicatedServerModInitializer {
    private static final UUID TARGET = new UUID(0, 6511);
    private float health;

    @Override
    public void onInitializeServer() {
        ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
            if (e instanceof EntityMaid maid && TARGET.equals(maid.getUUID())) {
                health = maid.getHealth();
                System.out.println("TLM_INITIAL " + maid.tickCount + " " + health);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.overworld() != null && server.overworld().getEntity(TARGET) instanceof EntityMaid maid
                    && health != maid.getHealth()) {
                System.out.println("TLM_CHANGE " + maid.tickCount + " " + health + " " + maid.getHealth());
                health = maid.getHealth();
            }
        });
    }
}
