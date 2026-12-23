package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.debug.target.DebugMaidManager;
import com.github.tartaricacid.touhoulittlemaid.debug.target.DebugTarget;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidDebugPacket;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Disposable console fixture. No network sends: only the packaged player tick can publish the route. */
public final class PathStateProbe implements DedicatedServerModInitializer {
    private static final BlockPos GOAL = new BlockPos(12, 80, 3);

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            var command = Commands.literal("tlm_test_path").requires(src -> src.getEntity() == null);
            for (String mode : new String[]{"route", "marker", "empty", "state"}) {
                command.then(Commands.literal(mode).executes(ctx -> {
                    try {
                        return check(ctx.getSource().getLevel(), mode);
                    } catch (RuntimeException e) {
                        e.printStackTrace(); // The vanilla command boundary otherwise hides the failed assertion.
                        throw e;
                    }
                }));
            }
            dispatcher.register(command);
        });
    }

    private static EntityMaid onlyMaid(ServerLevel level) {
        EntityMaid maid = null;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof EntityMaid candidate) {
                if (maid != null) throw new IllegalStateException("Expected a single test maid");
                maid = candidate;
            }
        }
        if (maid == null) throw new IllegalStateException("Missing test maid");
        return maid;
    }

    private static int check(ServerLevel level, String mode) {
        var maid = onlyMaid(level);
        var nav = maid.getNavigation();
        if (!mode.equals("state")) {
            if (!maid.isNoAi()) throw new IllegalStateException("Do not change an active task");
            nav.stop();
            if (mode.equals("route") && !nav.moveTo(nav.createPath(GOAL, 0), 0.8)) {
                throw new IllegalStateException("Navigation rejected the route: " + nav + ", grounded=" + maid.onGround());
            }
            if (mode.equals("empty")) maid.getBrain().eraseMemory(InitBrains.TARGET_POS);
            else maid.getBrain().setMemory(InitBrains.TARGET_POS, new BlockPosTracker(GOAL));
        }
        if (mode.equals("route")) {
            window(maid.getUUID(), 900, 850, 0);
            window(maid.getUUID(), 2200, 1200, 688);
            window(maid.getUUID(), 1100, 1090, 76);
        }
        verifyRoute(maid, nav.getPath(), mode);
        return 1;
    }

    private static void window(UUID id, int length, int next, int first) {
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < length; i++) nodes.add(new Node(i, 80, 0));
        var source = new Path(nodes, new BlockPos(length - 1, 80, 0), true);
        source.setNextNodeIndex(next);
        source.getNextNode().costMalus = 5;
        var pos = new BlockPos.MutableBlockPos(12, 80, 3);
        List<DebugTarget> markers = new ArrayList<>();
        markers.add(new DebugTarget(pos, -1, "x".repeat(257), 20));
        markers.add(new DebugTarget(pos, -1, "expired", 0));
        for (int i = 0; i < 70; i++) markers.add(new DebugTarget(pos, -1, "target " + i, 2000));
        var packet = MaidDebugPacket.snapshot(id, source, markers);
        source.getNextNode().costMalus = -1;
        source.setNextNodeIndex(length);
        pos.set(0, 0, 0);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            MaidDebugPacket.STREAM_CODEC.encode(buf, packet);
            var decoded = MaidDebugPacket.STREAM_CODEC.decode(buf);
            var path = decoded.path().orElseThrow();
            if (buf.isReadable() || path.getNodeCount() != Math.min(length, 1024) || path.getNode(0).x != first
                    || path.getNextNode().x != next || path.getNextNode().costMalus != 5 || source.debugData() != null
                    || decoded.targets().size() != 64 || !decoded.targets().getLast().text().equals("target 63")
                    || !decoded.targets().getFirst().pos().equals(GOAL)
                    || MaidDebugPacket.snapshot(id, source, List.of()).path().isPresent()) {
                throw new IllegalStateException("Unstable path window or marker limit: " + length);
            }
        } finally {
            buf.release();
        }
    }

    private static void verifyRoute(EntityMaid maid, Path source, String mode) {
        var data = source == null ? null : source.debugData();
        var targets = DebugMaidManager.getDebugTargets(maid);
        var packet = MaidDebugPacket.snapshot(maid.getUUID(), source, targets);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            MaidDebugPacket.STREAM_CODEC.encode(buf, packet);
            int size = buf.readableBytes();
            var decoded = MaidDebugPacket.STREAM_CODEC.decode(buf);
            if (buf.isReadable() || !decoded.maidId().equals(maid.getUUID()) || !decoded.targets().equals(targets)
                    || decoded.path().isPresent() != (source != null && !source.isDone())) {
                throw new IllegalStateException("Overlay codec lost data");
            }
            if (decoded.path().isPresent()) {
                var path = decoded.path().get();
                if (!path.sameAs(source) || !path.getTarget().equals(source.getTarget())
                        || path.getNextNodeIndex() != source.getNextNodeIndex() || data != source.debugData()
                        || packet.path().get().getNode(0) == source.getNode(0)) {
                    throw new IllegalStateException("Route mismatch, shared node or navigation mutation");
                }
            }
            System.out.println("TLM_PATH " + mode + " maid=" + maid.getUUID() + " nodes="
                    + (source == null ? 0 : source.getNodeCount()) + " captured=" + (data != null)
                    + " markers=" + targets.size() + " subscribers=" + DebugMaidManager.getDebuggingPlayer(maid).size()
                    + " bytes=" + size + " pos=" + maid.position());
        } finally {
            buf.release();
        }
    }
}
