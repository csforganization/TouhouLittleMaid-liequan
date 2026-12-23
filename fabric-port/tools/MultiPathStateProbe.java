package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.debug.target.DebugMaidManager;
import com.github.tartaricacid.touhoulittlemaid.debug.target.DebugTarget;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Disposable server extension. Never touches subscriptions or sends packets. */
public final class MultiPathStateProbe implements ILittleMaid {
    public MultiPathStateProbe() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (boolean seed : new boolean[]{true, false}) {
                dispatcher.register(Commands.literal(seed ? "tlm_test_routes" : "tlm_test_subscriptions")
                        .requires(src -> src.getEntity() == null).executes(ctx -> inspect(ctx.getSource().getLevel(), seed)));
            }
        });
    }

    private static DebugTarget marker(int i) {
        return new DebugTarget(new BlockPos(4 * i, 81, 3), 0x9F00FFFF, "Probe-" + i, 2000);
    }

    @Override
    public List<Function<EntityMaid, List<DebugTarget>>> getMaidDebugTargets() {
        return List.of(maid -> {
            for (int i = 1; i <= 3; i++) {
                if (maid.getUUID().equals(new UUID(0, 6300 + i))) return List.of(marker(i));
            }
            return List.of();
        });
    }

    private static int inspect(ServerLevel level, boolean seed) {
        var forward = new HashMap<UUID, Set<UUID>>();
        var reverse = new HashMap<UUID, Set<UUID>>();
        var ids = new StringBuilder();
        for (int i = 1; i <= 3; i++) {
            var id = new UUID(0, 6300 + i);
            if (!(level.getEntity(id) instanceof EntityMaid maid) || !maid.isNoAi() || maid.getOwnerReference() == null) {
                throw new IllegalStateException("Missing test maid or owner: " + id);
            }
            var nav = maid.getNavigation();
            var goal = new BlockPos(4 * i, 80, 3);
            if (seed && !nav.moveTo(nav.createPath(goal, 0), 0.8)) throw new IllegalStateException("No route " + i);
            var path = nav.getPath();
            if (path == null || path.isDone() || !goal.equals(path.getTarget()) || path.getNodeCount() < 4
                    || !DebugMaidManager.getDebugTargets(maid).equals(List.of(marker(i)))) {
                throw new IllegalStateException("Lost route or custom marker: " + id);
            }

            // getDebuggingMaid can itself revoke stale entries. Read raw maps and the non-mutating side only.
            var recipients = DebugMaidManager.getDebuggingPlayer(maid);
            if (!recipients.isEmpty()) {
                var owner = maid.getOwnerReference().getUUID();
                if (recipients.size() != 1 || !owner.equals(recipients.getFirst().getUUID())) {
                    throw new IllegalStateException("Unexpected recipient: " + id);
                }
                forward.computeIfAbsent(owner, k -> new HashSet<>()).add(id);
                reverse.put(id, Set.of(owner));
                ids.append(i);
            }
        }
        if (!forward.equals(DebugMaidManager.PLAYER_DEBUGGING_MAID) || !reverse.equals(DebugMaidManager.MAID_DEBUGGING_PLAYER)) {
            throw new IllegalStateException("Stale or asymmetric index: " + DebugMaidManager.PLAYER_DEBUGGING_MAID
                    + " / " + DebugMaidManager.MAID_DEBUGGING_PLAYER);
        }
        System.out.println("TLM_SUBS debug=" + TouhouLittleMaid.DEBUG + " ids=" + (ids.isEmpty() ? "-" : ids)
                + " forward=" + forward.size() + " reverse=" + reverse.size());
        return 1;
    }
}
