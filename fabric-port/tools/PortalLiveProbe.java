package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.world.effect.MobEffects;

import java.util.UUID;

/** Read only: report one sample per world tick. Never steer either entity or change portal state. */
public final class PortalLiveProbe implements DedicatedServerModInitializer {
    private static final UUID SUBJECT = new UUID(0, 6602);
    private long lastTime = Long.MIN_VALUE;

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var level = server.overworld();
            if (level == null || level.getGameTime() == lastTime || !(level.getEntity(SUBJECT) instanceof EntityMaid maid)) {
                return;
            }
            var owner = maid.getOwner();
            if (owner == null) {
                return;
            }
            lastTime = level.getGameTime();
            var contact = maid.portalProcess;
            var glow = maid.getEffect(MobEffects.GLOWING);
            String state = contact == null ? "none" : contact.isInsidePortalThisTick() ? "pending" : "stale";
            System.out.println("TLM_LIVE " + lastTime + " " + System.nanoTime() + " " + maid.tickCount
                    + " " + state + " " + maid.getPortalCooldown() + " " + (glow == null ? 0 : glow.getDuration())
                    + " " + maid.position() + " " + owner.position() + " " + owner.getBoundingBox().intersects(maid.getBoundingBox()));
        });
    }
}
