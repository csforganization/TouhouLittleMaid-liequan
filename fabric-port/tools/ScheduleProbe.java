package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitPoi;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.village.poi.PoiManager;

/** Console-only diagnosis. Neither calls a task setter nor drives a behavior. */
public final class ScheduleProbe implements DedicatedServerModInitializer {
    private static String bound(Brain<?> brain) {
        try {
            var schedule = Brain.class.getDeclaredField("schedule");
            schedule.setAccessible(true);
            Object value = schedule.get(brain);
            for (var shift : MaidSchedule.values()) {
                if (value == shift.getEnvironmentAttribute()) return shift.name();
            }
            return "OTHER";
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_shift").requires(src -> src.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    int seen = 0;
                    for (var entity : level.getAllEntities()) {
                        if (!(entity instanceof EntityMaid maid)) continue;
                        var brain = maid.getBrain();
                        long pois = level.getPoiManager().getInRange(t -> t.value().equals(InitPoi.HOME_MEAL_BLOCK),
                                maid.getBrainSearchPos(), maid.getHomeRadius(), PoiManager.Occupancy.ANY).count();
                        System.out.println("TLM_SHIFT " + maid.entityTags() + " saved=" + maid.getSchedule().name()
                                + " bound=" + bound(brain) + " expected=" + maid.getScheduleDetail()
                                + " active=" + brain.getActiveNonCoreActivity().orElse(null)
                                + " canMove=" + maid.canBrainMoving() + " pois=" + pois + " at=" + maid.blockPosition());
                        seen++;
                    }
                    System.out.println("TLM_SHIFT_END " + seen);
                    return seen;
                })));
    }
}
