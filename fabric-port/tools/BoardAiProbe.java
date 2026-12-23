package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityBoard;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskBoardGames;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.init.InitPoi;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.schedule.Activity;

import java.util.UUID;

/** Test-only. Observe the normal scheduler, never start a behavior or force a seat. */
public final class BoardAiProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String op : new String[]{"choose", "status"}) {
                dispatcher.register(Commands.literal("tlm_board_ai_" + op).requires(s -> s.getEntity() == null).executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    for (int i = 0; i < 18; i++) {
                        if (!(level.getEntity(new UUID(0, 15000 + i)) instanceof EntityMaid m)) continue;
                        if (op.equals("choose")) {
                            if (i / 3 == 4) m.setTask(new TaskBoardGames());
                        } else inspect(level, i, m);
                    }
                    System.out.println("TLM_AI end " + op);
                    return 1;
                }));
            }
        });
    }

    private static void inspect(ServerLevel level, int i, EntityMaid m) {
        var brain = m.getBrain();
        var owner = m.getOwner();
        var pos = m.getHomePosition();
        var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        var dir = walk == null ? "-" : walk.getTarget() instanceof EntityTracker e && e.getEntity() == owner ? "owner" : "other";
        int dist = owner == null ? -1 : m.blockPosition().distManhattan(owner.blockPosition());
        boolean poi = level.getPoiManager().getInRange(t -> t.value().equals(InitPoi.JOY_BLOCK), m.getBrainSearchPos(),
                m.getHomeRadius(), PoiManager.Occupancy.ANY).anyMatch(p -> p.getPos().equals(pos));
        var board = (BlockEntityBoard) level.getBlockEntity(pos);
        var seat = board.seatedMaid();
        String activity = brain.isActive(Activity.WORK) ? "work" : brain.isActive(InitBrains.RIDE_WORK) ? "ride" : "other";
        System.out.println("TLM_AI " + i + " " + m.getTask().getUid().getPath() + " " + activity + " radius=" + m.getHomeRadius()
                + " walk=" + dir + " stop=" + (walk == null ? -1 : walk.getCloseEnoughDist()) + " dist=" + dist
                + " poi=" + poi + " near=" + (pos.distToCenterSqr(m.position()) < 4) + " can=" + m.canBrainMoving()
                + " target=" + brain.hasMemoryValue(InitBrains.TARGET_POS) + " seat=" + (seat == m ? "self" : seat == null ? "empty" : "foreign")
                + " pos=" + xyz(m.blockPosition()));
    }

    private static String xyz(BlockPos pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }
}
