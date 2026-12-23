package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidStealEdibleMoveBlockTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.schedule.Activity;

import java.util.UUID;

/** Read-only snapshots, plus a separate command for the fourth (directed) case only. */
public final class ActivityProbe implements ILittleMaid {
    public ActivityProbe() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_activity_snack").requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    if (level.getEntity(new UUID(0, 4504)) instanceof EntityMaid maid && maid.getBrain().isActive(Activity.IDLE)) {
                        if (!maid.getBrain().hasMemoryValue(InitBrains.TARGET_POS)) {
                            new MaidStealEdibleMoveBlockTask(.6f).tryStart(level, maid, level.getGameTime());
                        }
                        if (maid.getBrain().hasMemoryValue(InitBrains.TARGET_POS)) {
                            System.out.println("TLM_SNACK ready");
                            return 1;
                        }
                    }
                    System.out.println("TLM_SNACK failed");
                    return 0;
                })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_activity").requires(s -> s.getEntity() == null).executes(ctx -> {
                    for (int i = 1; i <= 4; i++) {
                        if (!(ctx.getSource().getLevel().getEntity(new UUID(0, 4500 + i)) instanceof EntityMaid maid)) continue;
                        var brain = maid.getBrain();
                        var target = brain.getMemory(InitBrains.TARGET_POS).orElse(null);
                        var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
                        var active = brain.getActiveNonCoreActivity().orElse(null);
                        String phase = active == Activity.WORK ? "work" : active == Activity.IDLE ? "idle"
                                : active == Activity.REST ? "rest" : active == InitBrains.RIDE_WORK ? "ride_work"
                                : active == InitBrains.RIDE_IDLE ? "ride_idle" : active == InitBrains.RIDE_REST ? "ride_rest" : "other";
                        System.out.println("TLM_PHASE " + i + " " + phase + " target=" + (target == null ? "-" : xyz(target.currentBlockPosition()))
                                + " walk=" + (walk == null ? "-" : walk.getTarget() == target ? "same" : xyz(walk.getTarget().currentBlockPosition()))
                                + " bed=" + maid.getSleepingPos().map(ActivityProbe::xyz).orElse("-") + " pos=" + xyz(maid.blockPosition())
                                + " home=" + xyz(maid.getHomePosition()) + "/" + maid.getHomeRadius()
                                + " food=" + brain.getMemory(InitBrains.MAID_EDIBLE_BLOCK_ACTION));
                    }
                    System.out.println("TLM_PHASE end");
                    return 1;
                })));
    }

    private static String xyz(BlockPos pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }
}
