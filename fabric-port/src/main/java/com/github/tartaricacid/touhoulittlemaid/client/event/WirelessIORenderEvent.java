package com.github.tartaricacid.touhoulittlemaid.client.event;

import com.github.tartaricacid.touhoulittlemaid.item.WirelessBinding;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.AABB;

public final class WirelessIORenderEvent {
    public static void onClientTick(Minecraft mc) {
        if (mc.player == null || mc.level == null) {
            return;
        }
        BlockPos pos = WirelessBinding.resolve(mc.player.getMainHandItem(), mc.level, mc.player.getUUID());
        if (pos != null && mc.level.hasChunkAt(pos)) {
            Gizmos.cuboid(new AABB(pos).inflate(0.005), GizmoStyle.stroke(0xFFFF0000, 2));
        }
    }
}
