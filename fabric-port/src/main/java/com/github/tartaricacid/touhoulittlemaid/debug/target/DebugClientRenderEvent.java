package com.github.tartaricacid.touhoulittlemaid.debug.target;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidDebugPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.debug.PathfindingRenderer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.util.Util;
import net.minecraft.util.VisibleForDebug;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@VisibleForDebug
public class DebugClientRenderEvent {
    private static final long TIMEOUT_MS = 2000;
    private static final Map<UUID, Frame> FRAMES = new HashMap<>();

    private record Frame(MaidDebugPacket packet, long received) {}

    public static void receive(MaidDebugPacket packet) {
        if (packet.path().isEmpty() && packet.targets().isEmpty()) {
            FRAMES.remove(packet.maidId());
        } else {
            FRAMES.put(packet.maidId(), new Frame(packet, Util.getMillis()));
        }
    }

    public static void clear() {
        FRAMES.clear();
    }

    // The game collects gizmos around Minecraft.tick(). Never persist them across a cancel or a level change.
    public static void onClientTick(Minecraft client) {
        if (FRAMES.isEmpty() || client.level == null) {
            return;
        }
        long now = Util.getMillis();
        Vec3 camera = client.gameRenderer.mainCamera().position();
        FRAMES.values().removeIf(frame -> now - frame.received() >= TIMEOUT_MS
                || !(client.level.getEntity(frame.packet().maidId()) instanceof EntityMaid maid) || !maid.isAlive());
        for (Frame frame : FRAMES.values()) {
            frame.packet().path().ifPresent(path -> PathfindingRenderer.renderPath(path, 0.5f, true, true,
                    camera.x, camera.y, camera.z));
            for (DebugTarget target : frame.packet().targets()) {
                if (now - frame.received() < target.lifeTime()) {
                    int outline = target.color() | 0xFF000000;
                    Gizmos.cuboid(new AABB(target.pos()).inflate(0.02), GizmoStyle.strokeAndFill(outline, 2, target.color()));
                    // Farm work targets the soil, a block below the route's node labels.
                    Gizmos.billboardTextOverBlock(target.text(), target.pos(), 4, outline, 0.6f);
                }
            }
        }
    }
}
