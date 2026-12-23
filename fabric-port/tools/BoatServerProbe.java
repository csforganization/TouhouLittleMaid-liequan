package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.api.event.EntityMountEvent;
import com.github.tartaricacid.touhoulittlemaid.api.mixin.IPlayerMixin;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFollowOwnerVehicleTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.mixin.accessor.EntityAccessor;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.boat.Boat;

import java.util.UUID;

/** Read-only. Distinguish AI requests from collision pickup by observing the actual event caller. */
public final class BoatServerProbe implements DedicatedServerModInitializer {
    private String last = "";

    private static String id(Entity e) {
        if (e == null) return "-";
        if (e instanceof EntityMaid) return "M";
        if (e instanceof ServerPlayer p) return p.getGameProfile().name();
        return e instanceof Boat ? "B" : "other";
    }

    private void observe(ServerLevel level, boolean request) {
        if (!(level.getEntity(new UUID(0, 6802)) instanceof Boat boat)) return;
        for (var e : level.getAllEntities()) {
            if (!(e instanceof EntityMaid maid) || !maid.entityTags().contains("tlm_test")) continue;
            if (!(maid.getOwner() instanceof ServerPlayer p)) continue;
            var state = String.join(" ", id(boat.getFirstPassenger()), id(boat.getPassengers().size() < 2
                    ? null : boat.getPassengers().get(1)), id(maid.getVehicle()), id(maid.getLeashHolder()),
                    Boolean.toString(maid.isRideable()), Boolean.toString(maid.isHomeModeEnable()),
                    Boolean.toString(((IPlayerMixin) p).tlmInRemoveVehicleCooldown()),
                    Boolean.toString(((EntityAccessor) boat).tlmCanAddPassenger(maid)),
                    Boolean.toString(p.getControlledVehicle() == boat), Boolean.toString(maid.isNoAi()));
            if (request || !last.equals(state)) {
                System.out.printf("TLM_BOAT_%s %s %s %s %s %s %s %s %s%n", request ? "READ" : "EDGE",
                        level.getGameTime(), Util.getMillis(), state, maid.distanceTo(boat), maid.distanceTo(p),
                        maid.getBrain().getActiveNonCoreActivity().orElse(null), boat.position(), maid.position());
            }
            if (!request) last = state;
        }
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_boat_view").requires(src -> src.getEntity() == null)
                        .executes(ctx -> {
                            observe(ctx.getSource().getLevel(), true);
                            return 1;
                        })));
        ServerTickEvents.END_SERVER_TICK.register(server -> observe(server.overworld(), false));
        EntityMountEvent.CALLBACK.register(event -> {
            if (!(event.getEntityMounting() instanceof EntityMaid || event.getEntityMounting() instanceof ServerPlayer)) return;
            var ai = StackWalker.getInstance().walk(frames -> frames.anyMatch(f ->
                    f.getClassName().equals(MaidFollowOwnerVehicleTask.class.getName())));
            System.out.printf("TLM_BOAT_EVENT %s %s %s %s %s ai=%s canceled=%s%n", event.getLevel().getGameTime(),
                    Util.getMillis(), id(event.getEntityMounting()), id(event.getEntityBeingMounted()),
                    event.isMounting() ? "on" : "off", ai, event.isCanceled());
        });
    }
}
