package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidDebugPacket;
import com.github.tartaricacid.touhoulittlemaid.network.message.OpenMaidGuiPackage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.gizmos.ArrowGizmo;
import net.minecraft.gizmos.CuboidGizmo;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.util.Util;

import java.util.function.Supplier;

/** Observe the decoded clientbound stream and the game's drained tick gizmos independently. */
final class PathProbe extends AdminProbe {
    private final boolean guest;
    private MaidDebugPacket latest;
    private int received;
    private int clears;
    private int stable;
    private String pending;
    private boolean opening;
    private boolean sentTask;
    private long deliveredAt;
    private MultiPathView multi;

    PathProbe(boolean guest) {
        this.guest = guest;
    }

    @SuppressWarnings("unchecked")
    static void observeReceiver(Supplier<SessionProbe.Scenario> active) {
        var type = MaidDebugPacket.TYPE;
        var original = (ClientPlayNetworking.PlayPayloadHandler<MaidDebugPacket>)
                ClientPlayNetworking.unregisterGlobalReceiver(type.id());
        if (original == null || !ClientPlayNetworking.registerGlobalReceiver(type, (packet, context) -> {
            if (!(active.get() instanceof PathProbe current)) {
                original.receive(packet, context);
                return;
            }
            if (current.multi != null) {
                current.multi.observe(packet);
                original.receive(packet, context);
                return;
            }
            current.received++;
            current.latest = packet;
            if (packet.targets().isEmpty() && packet.path().isEmpty()) current.clears++;
            if ("PATH gap".equals(current.pending)) return; // Simulate a stalled stream, without synthesizing a clear.
            original.receive(packet, context);
            current.deliveredAt = Util.getMillis();
        })) throw new AssertionError("Packaged overlay receiver unavailable");
        System.out.println("TLM_PATH receiver installed");
    }

    @Override
    void request(String command) {
        if (pending != null) throw new AssertionError("Unfinished: " + pending);
        if (command.startsWith("MULTI ")) {
            if (received != 0) throw new AssertionError("Unexpected packets before multi-route test");
            if (multi == null) multi = new MultiPathView(guest);
            multi.request(command);
        } else if (command.startsWith("PATH ")) {
            if (multi != null) throw new AssertionError("Mixed single and multi-route tests");
            pending = command;
            stable = 0;
        } else {
            super.request(command);
        }
    }

    @Override
    public void tick(Minecraft mc) {
        super.tick(mc);
        if (mc.level == null || mc.player == null || (mc.gui.screen() != null && !opening)) return;
        if (guest && received != 0) throw new AssertionError("Visitor received " + received + " debug packets");
        if (multi != null) {
            multi.tick(mc);
            return;
        }
        if (pending == null) return;
        var maids = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(24));
        if (maids.size() != 1) return;
        var maid = maids.getFirst();
        if (maid.isOwnedBy(mc.player) == guest) throw new AssertionError("Unexpected owner");
        if (latest != null && !latest.maidId().equals(maid.getUUID())) throw new AssertionError("Wrong maid");
        if (pending.equals("PATH farm")) {
            if (opening) {
                sentTask = FarmProbe.selectFarm(mc, maid);
                opening = !sentTask;
            } else if (!sentTask) {
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                opening = true;
            } else if (maid.isHomeModeEnable() && maid.isPickup() && maid.getTask().getUid().equals(FarmProbe.FARM)) {
                System.out.println("TLM_PATH farm selected");
                pending = null;
            }
            return;
        }
        inspect(mc, maid);
    }

    private void inspect(Minecraft mc, EntityMaid maid) {
        if (mc.getDebugOverlay().showDebugScreen()) throw new AssertionError("Should not need F3");
        String[] args = pending.split(" ");
        int arrows = 0, labels = 0, boxes = 0;
        for (var item : mc.getPerTickGizmos()) {
            if (item.gizmo() instanceof ArrowGizmo) arrows++;
            if (item.gizmo() instanceof TextGizmo label && label.text().equals("Target Pos")) labels++;
            if (item.gizmo() instanceof CuboidGizmo box && box.style().fill() == 0x9FFFFF00) boxes++;
        }
        boolean route = latest != null && latest.path().isPresent();
        boolean target = latest != null && latest.targets().size() == 1;
        boolean marked = target && labels > 0 && boxes > 0;
        boolean blank = arrows + labels + boxes == 0;
        long age = Util.getMillis() - deliveredAt;
        if (args[1].equals("gap") && blank && age < 1900) throw new AssertionError("Early expiry: " + age);
        boolean matches = switch (args[1]) {
            case "quiet" -> received == 0 && blank;
            case "gap" -> route && target && blank && age >= 2000;
            case "empty" -> clears > 0 && !route && !target && blank;
            case "marker" -> marked && !route && arrows == 0;
            case "route" -> marked && route && arrows >= 4;
            case "moving" -> marked && route && arrows > 0 && maid.position().distanceToSqr(8.5, 80, 8.5) > 0.09;
            default -> throw new AssertionError(pending);
        };
        if (!matches) {
            stable = 0;
            return;
        }
        if (stable++ == 0) {
            mc.gui.toastManager().clear();
            mc.gui.hud.getChat().clearMessages(false);
        }
        if (stable < (args[1].equals("moving") ? 2 : 6)) return;
        if (marked) {
            var marker = latest.targets().getFirst();
            if (!marker.text().equals("Target Pos") || marker.color() != 0x9FFFFF00 || marker.lifeTime() != 2000
                    || marker.pos().getX() != 12 || marker.pos().getZ() != 3
                    || marker.pos().getY() != (sentTask ? 79 : 80)) throw new AssertionError(marker);
        }
        String result = "TLM_PATH " + args[1] + " packets=" + received + " clear=" + clears + " arrows=" + arrows
                + " labels=" + labels + " boxes=" + boxes + " age=" + (latest == null ? "-" : age)
                + " maid=" + maid.getUUID() + " pos=" + maid.position();
        pending = null;
        if (args.length == 3) {
            Screenshot.grab(mc.gameDirectory, args[2] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                    ignored -> System.out.println(result));
        } else {
            System.out.println(result);
        }
    }
}
