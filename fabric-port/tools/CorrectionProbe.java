package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.CorrectionGizmo;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.CorrectionTrails;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityDanmakuRenderState;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.CorrectionCone;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemGohei;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.SimpleGizmoCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

/** Remote-client checks for the F3 sector, sampled paths, shared cooldown and HUD. */
public final class CorrectionProbe implements ClientModInitializer {
    private final LinkedBlockingQueue<String> commands = new LinkedBlockingQueue<>();
    private int delay;
    private int sprintTicks;
    private Vec3 lastPosition;

    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        Thread.startVirtualThread(() -> {
            try (var in = new BufferedReader(new InputStreamReader(System.in))) {
                for (String line; (line = in.readLine()) != null;) commands.add(line);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        System.out.println("TLM_TEST ready");
    }

    private static void check(boolean pass, String msg) {
        if (!pass) throw new AssertionError(msg);
    }

    private static void geometry(CorrectionGizmo debug, int level, boolean nearEnd, boolean vertical) {
        check(debug.cone() == CorrectionCone.of(level), "wrong cone");
        check(Math.abs(Math.toDegrees(debug.cone().halfAngle()) - 4 - 4 * level) < 1e-6, "half angle");
        check(nearEnd ? debug.reach() > 0 && debug.reach() < 4 + 2 * level : debug.reach() == 4 + 2 * level, "reach " + debug.reach());
        check((Math.abs(debug.axis().y) > 0.999) == vertical, "axis " + debug.axis());
        class Lines extends DrawableGizmoPrimitives {
            int sides, lines;
            void edge(Vec3 v) {
                var diff = v.subtract(debug.origin());
                check(Math.abs(diff.length() - debug.reach()) < 1e-6, "outside sphere");
                check(diff.normalize().dot(debug.axis()) >= debug.cone().cosine() - 1e-6, "outside angle");
            }
            @Override public void addLine(Vec3 a, Vec3 b, int color, float width) {
                lines++;
                edge(b);
                if (a.equals(debug.origin())) {
                    sides++;
                    check(Math.abs(b.subtract(a).normalize().dot(debug.axis()) - debug.cone().cosine()) < 1e-6, "wrong rim");
                } else edge(a);
            }
        }
        var out = new Lines();
        debug.emit(out, 1.0f);
        check(out.sides == 4 && out.lines >= 24, "missing sector edges");
        System.out.println("TLM_DEBUG level=" + level + " axis=" + debug.axis() + " reach=" + debug.reach() + " lines=" + out.lines);
    }

    private static List<SimpleGizmoCollector.GizmoInstance> paths(DeltaTracker delta) {
        var collector = new SimpleGizmoCollector();
        try (var ignored = Gizmos.withCollector(collector)) {
            CorrectionTrails.extract(delta);
        }
        return collector.drainGizmos();
    }

    private static class Track extends DrawableGizmoPrimitives {
        Vec3 start, first, last;
        int lines, points;
        double bend;

        @Override public void addLine(Vec3 a, Vec3 b, int color, float width) {
            check((color & 0xffffff) == 0xffaa33 && width > 2, "wrong trail style");
            // Server corrections can cover more than one local movement step in a single frame.
            check(a.distanceToSqr(b) > 0 && a.distanceToSqr(b) < 16, "impossible segment " + a + " to " + b);
            if (lines == 0) {
                start = a;
                first = b.subtract(a).normalize();
            } else {
                // The renderer omits segments shorter than 1/10000 block after a movement correction.
                check(last.distanceToSqr(a) < 1e-8, "gap in the trail " + last + " to " + a);
                bend = Math.max(bend, first.cross(b.subtract(a).normalize()).length());
            }
            lines++;
            last = b;
        }

        @Override public void addPoint(Vec3 pos, int color, float width) {
            points++;
        }
    }

    private static void trail(EntityDanmaku shot, String kind) {
        var active = paths(DeltaTracker.ONE);
        check(active.size() == 1, "expected one path, got " + active.size());
        var all = new Track();
        active.getFirst().gizmo().emit(all, 1);
        check(all.lines >= 2 && all.points > 0, "trail too short " + all.lines);
        check(all.last.distanceToSqr(shot.position()) < 1e-8, "tip beyond projectile " + all.last);
        var before = new Track();
        paths(DeltaTracker.ZERO).getFirst().gizmo().emit(before, 1);
        check(before.lines == all.lines - 1 && before.last.distanceToSqr(shot.oldPosition()) < 1e-8, "interpolation");
        if (kind.equals("turn")) {
            check(all.bend > 0.01 && all.last.y < all.start.y - 0.5 && shot.getDeltaMovement().y < 0, "no turn detected");
        }
        if (kind.equals("straight")) check(all.bend < 0.0001, "spurious turn");
        if (kind.equals("spread")) {
            // Oblique network positions are quantized. Check the full path against the actual launch axis.
            var flight = all.last.subtract(all.start);
            Vec3 facing = Math.abs(flight.y) > 5 ? Vec3.Y_AXIS : Vec3.Z_AXIS;
            check(flight.normalize().dot(facing) >= Math.cos(Math.toRadians(1.03)), "outside launch cone " + flight);
            check(flight.cross(shot.getDeltaMovement().normalize()).length() < 0.01, "trajectory misaligned " + flight);
        }
        if (kind.equals("resume")) check(all.start.z > 5, "hidden history restored");
        System.out.println("TLM_DEBUG trail=" + kind + " lines=" + all.lines + " points=" + all.points
                + " bend=" + all.bend + " from=" + all.start + " to=" + all.last);
    }

    // Exercise the display budget locally. Only the marker comes from the real projectile.
    private static void stress(Minecraft mc, EntityDanmaku real) {
        CorrectionTrails.clear();
        var marker = real.getEntityData().getNonDefaultValues();
        for (int i = 0; i < 96; i++) {
            var shot = new EntityDanmaku(mc.level, -i, 90, 0);
            shot.getEntityData().assignValues(marker);
            for (int k = 1; k <= 200; k++) {
                shot.tickCount = k;
                shot.setOldPosAndRot();
                shot.setPos(-i, 90, k / 100.0);
                CorrectionTrails.sample(mc, shot);
            }
        }
        var limited = paths(DeltaTracker.ONE);
        check(limited.size() == 64, "trail budget " + limited.size());
        int total = 0;
        for (var path : limited) {
            var out = new Track();
            path.gizmo().emit(out, 1);
            check(out.lines <= 48 && out.start.z == 0 && out.last.z == 2, "lost endpoints");
            check(out.start.x == out.last.x && out.start.x <= -32, "tracks mixed");
            total += out.lines;
        }
        CorrectionTrails.clear();
        check(paths(DeltaTracker.ONE).isEmpty(), "trails after clear");
        System.out.println("TLM_DEBUG stress 96 x 200 retained=" + limited.size() + " lines=" + total);
    }

    private static float remaining(Minecraft mc, boolean sanae) {
        var item = sanae ? InitItems.SANAE_GOHEI : InitItems.HAKUREI_GOHEI;
        return mc.player.getCooldowns().getCooldownPercent(item.getDefaultInstance(), 0);
    }

    private void tick(Minecraft mc) {
        if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) {
            mc.stop();
            return;
        }
        String cmd = commands.peek();
        if (cmd == null || mc.player == null || mc.level == null || delay-- > 0) return;
        if (mc.gui.screen() != null && !(mc.gui.screen() instanceof InventoryScreen)) return;
        String[] a = cmd.split(" ");
        switch (a[0]) {
            case "SPRINT" -> {
                if (mc.player.getX() < 27 || !mc.player.onGround()) return;
                if (sprintTicks++ < 30) {
                    mc.options.keyUp.setDown(true);
                    mc.options.keySprint.setDown(true);
                    lastPosition = mc.player.position();
                    return;
                }
                double speed = mc.player.position().subtract(lastPosition).horizontalDistance();
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                System.out.println("TLM_DEBUG normal sprint=" + speed + " blocksPerSecond=" + (20 * speed));
                check(mc.player.isSprinting() && Math.abs(speed - 0.2806167401) < 0.00001, "sprint baseline " + speed);
            }
            case "HUD" -> {
                if (!mc.player.getMainHandItem().is(InitItems.HAKUREI_GOHEI)
                        || !mc.player.getOffhandItem().is(InitItems.SANAE_GOHEI)
                        || mc.player.getAttackStrengthScale(0) < 1) return;
                mc.options.attackIndicator().set(AttackIndicatorStatus.CROSSHAIR);
                mc.gui.toastManager().clear();
            }
            case "USE" -> {
                var hand = InteractionHand.valueOf(a[1]);
                if (!ItemGohei.isGohei(mc.player.getItemInHand(hand)) || remaining(mc, true) > 0 || remaining(mc, false) > 0) return;
                check(mc.gameMode.useItem(mc.player, hand).consumesAction(), "use " + hand);
            }
            case "INDICATOR" -> mc.options.attackIndicator().set(AttackIndicatorStatus.valueOf(a[1]));
            case "MELEE" -> mc.player.resetAttackStrengthTicker();
            case "HIDE" -> mc.gui.hud.toggle();
            case "CAMERA" -> mc.options.setCameraType(CameraType.valueOf(a[1]));
            case "INVENTORY" -> mc.gui.setScreen(new InventoryScreen(mc.player));
            case "CLOSE" -> mc.player.closeContainer();
            case "READY" -> {
                if (remaining(mc, true) > 0 || remaining(mc, false) > 0 || mc.player.getAttackStrengthScale(0) < 1) return;
            }
            case "F3" -> {
                if (mc.options.guiScale().get() != 1) {
                    mc.options.guiScale().set(1);
                    mc.resizeGui();
                }
                if (mc.debugEntries.isOverlayVisible() != Boolean.parseBoolean(a[1])) mc.debugEntries.toggleDebugOverlay();
            }
            case "FIRE" -> {
                var held = mc.player.getMainHandItem();
                if (!ItemGohei.isGohei(held) || mc.player.getCooldowns().isOnCooldown(held)
                        || Math.abs(mc.player.getXRot() - Float.parseFloat(a[2])) > 0.1
                        || EnchantmentKeys.getEnchantmentLevel(mc.level.registryAccess(), EnchantmentKeys.TRAJECTORY_CORRECTION, held)
                        != Integer.parseInt(a[1])) return;
                check(mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND).consumesAction(), "shoot");
            }
            case "CONE" -> {
                var shots = mc.level.getEntitiesOfClass(EntityDanmaku.class, mc.player.getBoundingBox().inflate(50));
                if (shots.size() != 1) return;
                var shot = shots.getFirst();
                int level = Integer.parseInt(a[1]);
                var state = (EntityDanmakuRenderState) mc.getEntityRenderDispatcher().extractEntity(shot, 1);
                check(shot.correctionCone() == CorrectionCone.of(level), "wrong marker " + shot.correctionCone());
                boolean show = Boolean.parseBoolean(a[2]);
                check((state.correction != null) == show, "F3 gate " + cmd + " rem=" + shot.clientRemaining());
                if (show) {
                    check(state.correction.axis().equals(shot.getDeltaMovement().normalize()), "cone axis differs from flight");
                    if (a[3].equals("maid")) {
                        check(shot.getOwner() instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid
                                && shot.clientRemaining() == Double.POSITIVE_INFINITY, "not a maid shot");
                    }
                    geometry(state.correction, level, a[3].equals("end"), a[3].equals("vertical"));
                }
            }
            case "NETHER" -> {
                if (mc.level.dimension() != Level.NETHER) return;
                check(mc.debugEntries.isOverlayVisible() && paths(DeltaTracker.ONE).isEmpty(), "trail crossed dimension");
            }
            case "VOLLEY" -> {
                if (Math.abs(mc.gameRenderer.mainCamera().position().x - 25.5) > 0.25) return;
                var shots = mc.level.getEntitiesOfClass(EntityDanmaku.class, mc.player.getBoundingBox().inflate(50));
                if (shots.size() != 3) return;
                var ends = new HashSet<Vec3>();
                for (var shot : shots) ends.add(shot.position());
                var active = paths(DeltaTracker.ONE);
                check(active.size() == 3, "missing paths in multishot");
                for (var path : active) {
                    var out = new Track();
                    path.gizmo().emit(out, 1);
                    System.out.println("TLM_DEBUG volley start=" + out.start + " end=" + out.last + " lines=" + out.lines);
                    check(out.lines >= 3 && out.start.z > 5 && ends.removeIf(pos -> pos.distanceToSqr(out.last) < 1e-8),
                            "incorrect volley endpoints " + ends);
                }
                check(ends.isEmpty(), "duplicate paths");
            }
            case "TRAIL" -> {
                var shots = mc.level.getEntitiesOfClass(EntityDanmaku.class, mc.player.getBoundingBox().inflate(50));
                if (a[1].equals("empty")) {
                    check(paths(DeltaTracker.ONE).isEmpty(), "unexpected trail");
                } else if (a[1].equals("fading") || a[1].equals("expired")) {
                    if (!shots.isEmpty()) return;
                    if (a[1].equals("fading")) check(paths(DeltaTracker.ONE).size() == 1, "missing afterglow");
                    else if (!paths(DeltaTracker.ONE).isEmpty()) return;
                } else {
                    if (shots.size() != 1) return;
                    if (a[1].equals("stress")) stress(mc, shots.getFirst());
                    else trail(shots.getFirst(), a[1]);
                }
            }
            case "SNAP" -> {
                if (a.length > 2) {
                    float min = Float.parseFloat(a[2]);
                    float main = remaining(mc, false);
                    float other = remaining(mc, true);
                    if (min > 0 && (main == 0 || other == 0 || 1 - main < min)) return;
                    check(min > 0 || main == 0 && other == 0, "unexpected cooldown " + cmd);
                    check(Math.abs(main - other) < 0.02f, "cooldowns out of sync " + cmd);
                    System.out.println("TLM_DEBUG hud " + a[1] + " hakurei=" + main + " sanae=" + other);
                }
                commands.remove();
                Screenshot.grab(mc.gameDirectory, a[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                        ignored -> System.out.println("TLM_DEBUG done " + cmd));
                return;
            }
            default -> throw new AssertionError(cmd);
        }
        commands.remove();
        delay = 5;
        System.out.println("TLM_DEBUG done " + cmd);
    }
}
