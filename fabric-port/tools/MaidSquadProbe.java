package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.CorrectionCone;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;

import static dev.liequan.smoke.MaidVolleyProbe.check;

/** Eight real shooters. Movement speed is zero, but sensors, targeting and weapon use run normally. */
public final class MaidSquadProbe implements DedicatedServerModInitializer {
    private static final int WARMUP = 110, MEASURED = 440, REST = 100;
    private static final int[] LEVELS = {0, 1, 2, 3, 4, 4, 4, 4};
    private final MaidVolleyProbe[] squad = new MaidVolleyProbe[LEVELS.length];
    private final IdentityHashMap<EntityDanmaku, Turn> tracks = new IdentityHashMap<>();
    private final ServerMetrics metrics = new ServerMetrics();
    private final int[] shots = new int[LEVELS.length];
    private final long[] elapsed = new long[MEASURED];
    private ServerLevel course;
    private int tick, chunks, live, peak, markers, errors, turns, pellets;
    private double rate, limit, maxStep, maxTurn;
    private boolean guided;
    private String mode;
    private long started;

    private static final class Turn {
        final int rank;
        Vec3 last;
        double total;

        Turn(int rank, EntityDanmaku shot) {
            this.rank = rank;
            last = shot.getDeltaMovement().normalize();
        }
    }

    @Override
    public void onInitializeServer() {
        for (int i = 0; i < squad.length; i++) {
            squad[i] = new MaidVolleyProbe();
            squad[i].round = 100 * (i + 1);
        }
        CommandRegistrationCallback.EVENT.register((dispatcher, build, selection) -> {
            for (String phase : List.of("squad_off", "squad_on", "squad_tuned", "squad_eight", "squad_report")) {
                dispatcher.register(Commands.literal("tlm_guide_" + phase).requires(source -> source.getEntity() == null)
                        .executes(ctx -> {
                            try {
                                if (phase.equals("squad_report")) report();
                                else start(ctx.getSource().getLevel(), phase);
                                System.out.println("TLM_PROBE ready " + phase);
                                return 1;
                            } catch (RuntimeException | AssertionError failure) {
                                failure.printStackTrace();
                                System.out.println("TLM_PROBE FAIL " + phase + " " + failure);
                                return 0;
                            }
                        }));
            }
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (level != course || !(entity instanceof EntityDanmaku shot)) return;
            for (int i = 0; i < squad.length; i++) {
                if (shot.getOwner() != squad[i].maid) continue;
                shots[i]++;
                peak = Math.max(peak, ++live);
                int rank = guided ? LEVELS[i] : 0;
                if (shot.correctionCone() != CorrectionCone.of(rank)) errors++;
                if (shot.correctionCone() != CorrectionCone.OFF) markers++;
                if (tick < WARMUP) tracks.put(shot, new Turn(rank, shot));
                return;
            }
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            if (level == course && entity instanceof EntityDanmaku shot) {
                live--;
                tracks.remove(shot);
            }
        });
        ServerTickEvents.START_LEVEL_TICK.register(this::begin);
        ServerTickEvents.END_LEVEL_TICK.register(this::end);
    }

    private void start(ServerLevel level, String phase) {
        check(course == null, "overlapping phases");
        mode = phase;
        guided = !phase.equals("squad_off");
        boolean tuned = phase.equals("squad_tuned");
        rate = tuned ? .375 : .625;
        limit = tuned ? 2.25 : 30;
        pellets = phase.equals("squad_eight") ? 8 : 32;
        MaidGoheiConfig.TRAJECTORY_CORRECTION.set(guided);
        MaidGoheiConfig.CORRECTION_DEGREES.set(rate);
        MaidGoheiConfig.TURN_LIMIT.set(limit);
        MaidGoheiConfig.GROUP_FIRE.set(true);
        MaidGoheiConfig.LARGE_BULLETS.set(pellets);
        MaidGoheiConfig.LIFETIME.set(44);
        MaidGoheiConfig.INACCURACY.set(1d);
        tick = live = peak = markers = errors = turns = 0;
        maxStep = maxTurn = 0;
        Arrays.fill(shots, 0);
        var enchant = EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), EnchantmentKeys.TRAJECTORY_CORRECTION);
        for (int i = 0; i < squad.length; i++) {
            var shooter = squad[i];
            shooter.start(level);
            shooter.maid.snapTo(8.5, 80, 9.5 + 2 * i, -90, 0);
            shooter.equip(i % 2 != 0);
            if (LEVELS[i] > 0) shooter.maid.getMainHandItem().enchant(enchant, LEVELS[i]);
        }
        for (int i = 0; i < 96; i++) squad[0].enemy(level, 10 + (i / 12) * 1.5, (i % 12 - 5) * 1.45, false);
        chunks = level.getChunkSource().getLoadedChunksCount();
        course = level;
    }

    private void begin(ServerLevel level) {
        if (level != course || tick >= WARMUP + MEASURED) return;
        if (tick == WARMUP) metrics.start();
        started = System.nanoTime();
        if (tick % 22 == 0) {
            for (var target : squad[0].mobs) target.setHealth(target.getMaxHealth());
        }
    }

    private void end(ServerLevel level) {
        if (level != course || tick >= WARMUP + MEASURED + REST) return;
        if (tick < WARMUP) {
            // Only observe angles during warmup, so the extra trigonometry is outside the measured window.
            tracks.forEach((shot, turn) -> {
                var next = shot.getDeltaMovement().normalize();
                double degrees = Math.toDegrees(Math.acos(Math.clamp(turn.last.dot(next), -1d, 1d)));
                turn.last = next;
                if (degrees <= .00001) return;
                turns++;
                turn.total += degrees;
                maxStep = Math.max(maxStep, degrees);
                maxTurn = Math.max(maxTurn, turn.total);
                if (degrees > turn.rank * rate + .00001 || turn.total > limit + .00001) errors++;
            });
        } else if (tick < WARMUP + MEASURED) {
            elapsed[tick - WARMUP] = System.nanoTime() - started;
        }
        if (++tick == WARMUP) tracks.clear();
        if (tick == WARMUP + MEASURED) {
            metrics.finish(mode, MEASURED);
            for (var shooter : squad) shooter.maid.setNoAi(true);
        }
    }

    private void report() {
        check(course != null && tick == WARMUP + MEASURED + REST, "incomplete squad run");
        int total = Arrays.stream(shots).sum();
        int delta = course.getChunkSource().getLoadedChunksCount() - chunks;
        Arrays.sort(elapsed);
        System.out.printf(Locale.ROOT, "TLM_METRIC squad mode=%s shots=%s total=%d guided=%d turns=%d"
                        + " maxStep=%.4f maxTotal=%.4f live=%d peak=%d errors=%d p95=%.4fms chunkDelta=%d%n",
                mode, Arrays.toString(shots), total, markers, turns, maxStep, maxTurn, live, peak, errors,
                elapsed[95 * MEASURED / 100] / 1e6, delta);
        check(delta == 0 && live == 0 && errors == 0 && tracks.isEmpty(), "chunks, expiry or steering");
        check(markers == (guided ? total - shots[0] : 0) && (turns > 0) == guided, "mixed enchanted shooters");
        check(!guided || maxStep > rate * 3.99, "no measured IV turn");
        if (mode.equals("squad_tuned")) check(Math.abs(maxTurn - limit) < .00001, "partial turn");
        for (int i = 0; i < squad.length; i++) {
            int wear = squad[i].maid.getMainHandItem().getDamageValue();
            check(wear >= 20 && shots[i] == wear * pellets, "shooter " + i + " wear=" + wear + " shots=" + shots[i]);
        }
        course = null;
        for (var shooter : squad) shooter.clear();
    }
}
