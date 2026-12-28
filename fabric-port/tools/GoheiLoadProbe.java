package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Isolated server only. Real Item.use and entity ticks, no network clients or per-tick entity scans. */
public final class GoheiLoadProbe implements DedicatedServerModInitializer {
    private static final int WARM = 600, SAMPLES = 2400, DRAIN = 60;
    private final List<ServerPlayer> shooters = new ArrayList<>();
    private final List<Mob> mobs = new ArrayList<>();
    private final long[] times = new long[SAMPLES];
    private final ServerMetrics metrics = new ServerMetrics();
    private long start;
    private int tick, phase, loaded, unloaded, peak, hits, chunks;
    private boolean running;
    private boolean above;

    @Override
    public void onInitializeServer() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (running && entity instanceof EntityDanmaku) {
                loaded++;
                peak = Math.max(peak, loaded - unloaded);
            }
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            if (running && entity instanceof EntityDanmaku) unloaded++;
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            dispatcher.register(Commands.literal("tlm_burst_release").requires(s -> s.getEntity() == null).executes(ctx -> {
                if (running || mobs.size() != 96 || shooters.size() != 8) {
                    System.out.println("TLM_PROBE FAIL volley still active or missing participants");
                    return 0;
                }
                // Clear targets as well. A living victim can legitimately retain its last damage source.
                for (var mob : mobs) mob.discard();
                mobs.clear();
                shooters.clear();
                System.out.println("TLM_PROBE released 96 targets");
                return 1;
            }));
            dispatcher.register(Commands.literal("tlm_burst_above").requires(s -> s.getEntity() == null).executes(ctx -> {
                if (!shooters.isEmpty()) throw new IllegalStateException("Course already in use");
                above = true;
                System.out.println("TLM_PROBE above course");
                return 1;
            }));
            for (int mode : new int[]{0, 1, 4}) {
                dispatcher.register(Commands.literal("tlm_burst_" + mode).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        prepare(ctx.getSource().getLevel(), mode);
                        System.out.println("TLM_PROBE ready mode=" + mode);
                    } catch (RuntimeException | AssertionError error) {
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                }));
            }
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (!running) return;
            if (tick == WARM) metrics.start();
            start = System.nanoTime();
            if (tick % 10 == 0) {
                for (var mob : mobs) {
                    if (!mob.isAlive()) throw new AssertionError("lost fixture mob");
                    if (mob.getHealth() < mob.getMaxHealth()) {
                        hits++;
                        mob.setHealth(mob.getMaxHealth());
                    }
                }
            }
            if (tick >= WARM + SAMPLES || phase == 0) return;
            for (var player : shooters) {
                player.getCooldowns().tick();
                if (tick % 10 == 0 && !player.getMainHandItem().use(server.overworld(), player, InteractionHand.MAIN_HAND).consumesAction()) {
                    throw new AssertionError("failed to fire at " + tick);
                }
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!running || start == 0) return;
            if (tick >= WARM && tick < WARM + SAMPLES) times[tick - WARM] = System.nanoTime() - start;
            if (tick == WARM + SAMPLES - 1) metrics.finish("volley-" + phase, SAMPLES);
            if (++tick == WARM + SAMPLES + DRAIN) finish(server.overworld());
        });
    }

    private void prepare(ServerLevel level, int mode) {
        if (running) throw new AssertionError("previous phase active");
        if (shooters.isEmpty()) {
            ServerConfig.GOHEI_COST.set(0.0);
            for (int lane = 0; lane < 8; lane++) {
                var player = FakePlayer.get(level, new GameProfile(new UUID(6, lane + 1), "TlmLoad" + lane));
                player.snapTo(5.5 + lane * 3, above ? 102 : 80, 2, 0, 0);
                player.setYHeadRot(0);
                player.setOldPosAndRot();
                shooters.add(player);
                for (int row = 0; row < 12; row++) {
                    var type = row % 3 == 0 ? EntityTypes.COW : EntityTypes.CREEPER;
                    var mob = type.create(level, EntitySpawnReason.COMMAND);
                    mob.setNoAi(true);
                    mob.setNoGravity(true);
                    mob.setPersistenceRequired();
                    mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1.0);
                    mob.snapTo(5.5 + lane * 3 + (row % 2 == 0 ? 1.1 : -1.1), 80.3, 9 + row * 2.2, 0, 0);
                    if (!level.addFreshEntity(mob)) throw new AssertionError("spawn");
                    mobs.add(mob);
                }
            }
        }
        for (int i = 0; i < shooters.size(); i++) {
            var player = shooters.get(i);
            var stack = (i % 2 == 0 ? InitItems.HAKUREI_GOHEI : InitItems.SANAE_GOHEI).getDefaultInstance();
            stack.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.MULTISHOT), 1);
            if (mode == 4) stack.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), EnchantmentKeys.TRAJECTORY_CORRECTION), 4);
            for (int j = 0; j < 10; j++) player.getCooldowns().tick();
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        }
        phase = mode;
        start = tick = loaded = unloaded = peak = hits = 0;
        chunks = level.getChunkSource().getLoadedChunksCount();
        running = true;
    }

    private void finish(ServerLevel level) {
        running = false;
        int expected = phase == 0 ? 0 : (WARM + SAMPLES) / 10 * shooters.size() * 3;
        int delta = level.getChunkSource().getLoadedChunksCount() - chunks;
        Arrays.sort(times);
        boolean ok = loaded == expected && unloaded == loaded && delta == 0 && (phase == 0 || (above ? hits == 0 : hits > 0));
        System.out.printf(Locale.ROOT, "TLM_PROBE %s mode=%d mobs=%d shots=%d unloaded=%d peak=%d damageWindows=%d chunkDelta=%d ticks=%d p50=%.4fms p95=%.4fms p99=%.4fms%n",
                ok ? "PASS" : "FAIL", phase, mobs.size(), loaded, unloaded, peak, hits, delta, SAMPLES,
                times[SAMPLES / 2] / 1e6, times[95 * SAMPLES / 100] / 1e6, times[99 * SAMPLES / 100] / 1e6);
        start = 0;
    }
}
