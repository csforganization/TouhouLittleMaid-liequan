package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.debug.target.DebugTarget;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.Target;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

/** One complete, transient overlay per maid. An empty snapshot removes just this maid. */
public record MaidDebugPacket(UUID maidId, Optional<Path> path, List<DebugTarget> targets) implements CustomPacketPayload {
    private static final int MAX_NODES = 1024;
    private static final int MAX_TARGETS = 64;
    private static final int MAX_LABEL = 256;
    private static final StreamCodec<FriendlyByteBuf, DebugTarget> TARGET_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, DebugTarget::pos,
            ByteBufCodecs.INT, DebugTarget::color,
            ByteBufCodecs.stringUtf8(MAX_LABEL), DebugTarget::text,
            ByteBufCodecs.VAR_INT, DebugTarget::lifeTime,
            DebugTarget::new);
    public static final Type<MaidDebugPacket> TYPE = new Type<>(modLoc("maid_debug"));
    public static final StreamCodec<FriendlyByteBuf, MaidDebugPacket> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, MaidDebugPacket::maidId,
            ByteBufCodecs.optional(Path.STREAM_CODEC), MaidDebugPacket::path,
            TARGET_CODEC.apply(ByteBufCodecs.list(MAX_TARGETS)), MaidDebugPacket::targets,
            MaidDebugPacket::new);

    public static MaidDebugPacket clear(UUID maidId) {
        return new MaidDebugPacket(maidId, Optional.empty(), List.of());
    }

    public static MaidDebugPacket snapshot(UUID maidId, @Nullable Path path, List<DebugTarget> targets) {
        List<DebugTarget> markers = targets.stream()
                .filter(t -> t.lifeTime() > 0 && t.text().length() <= MAX_LABEL)
                .limit(MAX_TARGETS)
                .map(t -> new DebugTarget(t.pos().immutable(), t.color(), t.text(), t.lifeTime()))
                .toList();
        return new MaidDebugPacket(maidId, Optional.ofNullable(path).filter(p -> !p.isDone()).map(MaidDebugPacket::copyPath), markers);
    }

    private static Path copyPath(Path path) {
        // Path.copy() shares the navigation's mutable nodes. Encoding may happen after another AI tick.
        int overflow = Math.max(0, path.getNodeCount() - MAX_NODES);
        int first = Math.clamp(path.getNextNodeIndex() - MAX_NODES / 2, 0, overflow);
        int end = Math.min(path.getNodeCount(), first + MAX_NODES);
        List<Node> nodes = new ArrayList<>(end - first);
        for (int i = first; i < end; i++) {
            nodes.add(copyNode(path.getNode(i)));
        }
        BlockPos goal = path.getTarget().immutable();
        Path copy = new Path(nodes, goal, path.canReach());
        copy.setNextNodeIndex(path.getNextNodeIndex() - first);
        // The vanilla codec requires a non-empty target set even for routes started before subscription.
        Path.DebugData data = path.debugData();
        copy.setDebug(data == null ? new Node[0] : copySet(data.openSet()),
                data == null ? new Node[0] : copySet(data.closedSet()),
                Set.of(new Target(goal.getX(), goal.getY(), goal.getZ())));
        return copy;
    }

    private static Node[] copySet(Node[] nodes) {
        return Arrays.stream(nodes).limit(MAX_NODES).map(MaidDebugPacket::copyNode).toArray(Node[]::new);
    }

    private static Node copyNode(Node node) {
        Node copy = new Node(node.x, node.y, node.z);
        // Match Node.writeToStream without carrying the mutable cameFrom chain.
        copy.walkedDistance = node.walkedDistance;
        copy.costMalus = node.costMalus;
        copy.closed = node.closed;
        copy.type = node.type;
        copy.f = node.f;
        return copy;
    }

    @Override
    public Type<MaidDebugPacket> type() {
        return TYPE;
    }
}
