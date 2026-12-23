package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.debug.target.DebugTarget;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidDebugPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.ArrowGizmo;
import net.minecraft.gizmos.CuboidGizmo;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;

import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

/** Per connection: compare the actual decoded frames with the individual labels the renderer submitted. */
final class MultiPathView {
    private final boolean guest;
    private final int[] updates = new int[4];
    private final int[] clears = new int[4];
    private final TreeSet<String> active = new TreeSet<>();
    private String[] request;
    private int stable;

    MultiPathView(boolean guest) {
        this.guest = guest;
    }

    void observe(MaidDebugPacket packet) {
        int i = (int) (packet.maidId().getLeastSignificantBits() - 6300);
        if (i < 1 || i > 3 || !packet.maidId().equals(new UUID(0, 6300 + i)) || (i == 3) != guest) {
            throw new AssertionError("Foreign debug frame: " + packet.maidId());
        }
        if (packet.path().isEmpty() && packet.targets().isEmpty()) {
            if (!active.remove("" + i)) throw new AssertionError("Unexpected clear for " + i);
            clears[i]++;
            return;
        }
        var marker = new DebugTarget(new BlockPos(4 * i, 81, 3), 0x9F00FFFF, "Probe-" + i, 2000);
        var path = packet.path().orElseThrow();
        if (!packet.targets().equals(List.of(marker)) || !path.getTarget().equals(new BlockPos(4 * i, 80, 3))
                || path.isDone() || path.getNodeCount() < 4) throw new AssertionError("Mixed routes: " + packet);
        updates[i]++;
        active.add("" + i);
    }

    void request(String action) {
        if (request != null) throw new AssertionError("Pending multi-route action");
        request = action.split(" ");
        stable = 0;
    }

    void tick(Minecraft mc) {
        if (request == null || mc.gameMode == null) return;
        if (mc.getDebugOverlay().showDebugScreen() || mc.player.isSecondaryUseActive()) {
            throw new AssertionError("Expected F3 off and normal interaction");
        }
        for (int i = 1; i <= 3; i++) {
            if (!(mc.level.getEntity(new UUID(0, 6300 + i)) instanceof EntityMaid maid)) return;
            if (maid.isOwnedBy(mc.player) != (guest == (i == 3))) throw new AssertionError("Wrong owner: " + i);
        }
        if (request[1].equals("stick")) {
            if (!mc.player.getMainHandItem().is(Items.DEBUG_STICK)) return;
            int i = Integer.parseInt(request[2]);
            var maid = mc.level.getEntity(new UUID(0, 6300 + i));
            if (mc.player.position().distanceToSqr(maid.position()) > 9) throw new AssertionError("Out of reach");
            mc.gameMode.interact(mc.player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            if (guest != (i == 3)) mc.player.connection.sendCommand("list"); // Fence an interaction with no reply.
            System.out.println("TLM_MULTI stick " + i);
            request = null;
            return;
        }
        if (!request[1].equals("view")) throw new AssertionError(request[1]);
        var labels = new TreeSet<String>();
        int arrows = 0, boxes = 0;
        for (var item : mc.getPerTickGizmos()) {
            if (item.gizmo() instanceof ArrowGizmo) arrows++;
            if (item.gizmo() instanceof TextGizmo label && label.text().startsWith("Probe-")) labels.add(label.text().substring(6));
            if (item.gizmo() instanceof CuboidGizmo box && box.style().fill() == 0x9F00FFFF) boxes++;
        }
        String ids = active.isEmpty() ? "-" : String.join("", active);
        if (!ids.equals(request[2]) || !labels.equals(active) || boxes != active.size() || active.isEmpty() != (arrows == 0)) {
            stable = 0;
            return;
        }
        if (stable++ == 0) {
            mc.gui.toastManager().clear();
            mc.gui.hud.getChat().clearMessages(false);
        }
        if (stable < 5) return;
        String result = "TLM_MULTI view " + ids + " packets=" + counts(updates) + " clear=" + counts(clears)
                + " labels=" + labels + " boxes=" + boxes + " arrows=" + arrows;
        if (request.length == 4) {
            Screenshot.grab(mc.gameDirectory, request[3] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                    ignored -> System.out.println(result));
        } else {
            System.out.println(result);
        }
        request = null;
    }

    private static String counts(int[] values) {
        return values[1] + "," + values[2] + "," + values[3];
    }
}
