package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.api.event.PotentialSpawnsEvent;
import cn.sh1rocu.touhoulittlemaid.util.neoforge.EventHooks;
import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.random.Weighted;
import net.minecraft.util.random.WeightedList;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.MobSpawnSettings.SpawnerData;
import net.minecraft.world.level.chunk.ChunkGenerator;

import java.util.ArrayList;
import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.config.subconfig.MiscConfig.MAID_FAIRY_BLACKLIST_DIMENSION;
import static com.github.tartaricacid.touhoulittlemaid.config.subconfig.MiscConfig.MAID_FAIRY_SPAWN_PROBABILITY;

public final class SpawnRuleProbe implements DedicatedServerModInitializer {
    private static final BlockPos POSITION = new BlockPos(8, 80, 8);
    private static volatile long sink;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (var suffix : List.of("control", "check")) {
                dispatcher.register(Commands.literal("tlm_spawns_" + suffix).requires(s -> s.getEntity() == null).executes(ctx -> {
                    var oldLimit = MAID_FAIRY_SPAWN_PROBABILITY.get();
                    var oldList = MAID_FAIRY_BLACKLIST_DIMENSION.get();
                    try {
                        run(ctx.getSource().getLevel(), suffix.equals("control"));
                        System.out.println("TLM_PROBE PASS fairy rules");
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    } finally {
                        MAID_FAIRY_SPAWN_PROBABILITY.set(oldLimit);
                        MAID_FAIRY_BLACKLIST_DIMENSION.set(oldList);
                    }
                    return 1;
                }));
            }
        });
    }

    private static void check(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }

    private static WeightedList<SpawnerData> query(ServerLevel level, WeightedList<SpawnerData> source) {
        return EventHooks.getPotentialSpawns(level, MobCategory.MONSTER, POSITION, source);
    }

    private static Weighted<SpawnerData> fairy(int weight) {
        return new Weighted<>(new SpawnerData(InitEntities.FAIRY, 2, 4), weight);
    }

    private static void equivalent(WeightedList<SpawnerData> source, WeightedList<SpawnerData> result, int amount) {
        var entries = new ArrayList<>(source.unwrap());
        entries.add(fairy(amount));
        check(entries.equals(result.unwrap()), "spawn order or weight " + result.unwrap());
        var expected = WeightedList.of(entries);
        var a = RandomSource.create(1726);
        var b = RandomSource.create(1726);
        for (int i = 0; i < 4096; i++) {
            check(expected.getRandomOrThrow(a).equals(result.getRandomOrThrow(b)), "seeded choice " + i);
        }
        check(a.nextLong() == b.nextLong(), "random consumption");
    }

    private static void measure(ServerLevel level, String label, MobCategory category, WeightedList<SpawnerData> a,
                                WeightedList<SpawnerData> b) {
        var metrics = new ServerMetrics();
        int n = 32768;
        long sum = 0;
        for (int round = -1; round < 4; round++) {
            metrics.start();
            for (int i = 0; i < n; i++) {
                var result = EventHooks.getPotentialSpawns(level, category, POSITION, (i & 1) == 0 ? a : b);
                sum += result.unwrap().size();
            }
            if (round >= 0) metrics.finish("spawn-" + label, n);
        }
        sink = sum;
    }

    @SuppressWarnings("unchecked")
    private static void run(ServerLevel level, boolean control) throws Exception {
        var zombie = new Weighted<>(new SpawnerData(EntityTypes.ZOMBIE, 1, 4), 19);
        var spider = new Weighted<>(new SpawnerData(EntityTypes.SPIDER, 1, 3), 7);
        var ordinary = WeightedList.of(List.of(spider, zombie));
        var other = WeightedList.of(List.of(zombie));
        var noZombies = WeightedList.of(List.of(spider));
        var empty = WeightedList.<SpawnerData>of();
        var nether = level.getServer().getLevel(Level.NETHER);
        check(nether != null, "missing Nether");
        check(MAID_FAIRY_SPAWN_PROBABILITY.get() == 70, "default weight");
        check(query(nether, ordinary) == ordinary, "blacklist");
        check(query(level, empty) == empty && query(level, noZombies) == noZombies, "no zombies");
        for (var kind : MobCategory.values()) if (kind != MobCategory.MONSTER) {
            check(EventHooks.getPotentialSpawns(level, kind, POSITION, ordinary) == ordinary, "category " + kind);
        }
        equivalent(ordinary, query(level, ordinary), 70);
        equivalent(other, query(level, other), 70);
        if (!control) {
            var current = query(level, ordinary);
            check(query(level, ordinary) == current, "no reuse after warmup");
            if (FabricLoader.getInstance().isModLoaded("lithium")) {
                // Only touch synthetic tables. Certain backends replace List.copyOf with mutable lists.
                try {
                    ordinary.unwrap().set(1, spider);
                    check(query(level, ordinary) == ordinary, "stale source");
                    ordinary.unwrap().set(1, zombie);
                    current = query(level, ordinary);
                    current.unwrap().set(2, spider);
                    equivalent(ordinary, query(level, ordinary), 70);
                    System.out.println("TLM_PROBE changed source and derived lists in place");
                } catch (UnsupportedOperationException immutable) {
                    System.out.println("TLM_PROBE immutable spawn entries");
                }
            }
            var crowded = new ArrayList<>(ordinary.unwrap());
            for (int i = 0; i < 80; i++) crowded.add(spider);
            var large = WeightedList.of(crowded);
            equivalent(large, query(level, large), 70);
            var zero = WeightedList.of(List.of(new Weighted<>(zombie.value(), 0)));
            equivalent(zero, query(level, zero), 70);
            System.out.println("TLM_PROBE table reuse, large input and zero-weight zombie");
        }
        MAID_FAIRY_SPAWN_PROBABILITY.set(0);
        check(query(level, ordinary) == ordinary, "disabled");
        MAID_FAIRY_SPAWN_PROBABILITY.set(3);
        equivalent(ordinary, query(level, ordinary), 3);
        MAID_FAIRY_BLACKLIST_DIMENSION.set(List.of("minecraft:overworld"));
        check(query(level, ordinary) == ordinary, "live blacklist");
        equivalent(ordinary, query(nether, ordinary), 3);
        MAID_FAIRY_SPAWN_PROBABILITY.set(70);
        MAID_FAIRY_BLACKLIST_DIMENSION.set(List.of("minecraft:the_nether", "minecraft:the_end", "twilightforest:twilight_forest"));
        check(query(nether, ordinary) == ordinary, "reloaded Nether");
        check(ordinary.unwrap().equals(List.of(spider, zombie)), "mutated original");
        var biome = level.getBiome(POSITION);
        var generator = level.getChunkSource().getGenerator();
        var category = MobCategory.MONSTER;
        var base = generator.getMobsAt(biome, level.structureManager(), category, POSITION);
        var lookup = NaturalSpawner.class.getDeclaredMethod("mobsAt", ServerLevel.class, StructureManager.class,
                ChunkGenerator.class, MobCategory.class, BlockPos.class, Holder.class);
        lookup.setAccessible(true);
        var result = (WeightedList<SpawnerData>) lookup.invoke(null, level, level.structureManager(), generator, category, POSITION, biome);
        check(base.unwrap().stream().anyMatch(v -> v.value().type() == EntityTypes.ZOMBIE), "test biome");
        equivalent(base, result, 70);
        System.out.println("TLM_PROBE actual natural spawner " + base.unwrap().size() + " -> " + result.unwrap().size());
        measure(level, "plain", category, base, base);
        measure(level, "alternate", category, ordinary, other);
        measure(level, "passive", MobCategory.CREATURE, base, base);
        measure(nether, "blocked", category, base, base);
        measure(level, "none", category, noZombies, noZombies);
        MAID_FAIRY_SPAWN_PROBABILITY.set(Integer.MAX_VALUE);
        if (control) {
            try {
                query(level, ordinary);
                System.out.println("TLM_PROBE control accepted max weight");
            } catch (IllegalArgumentException e) {
                System.out.println("TLM_PROBE control max weight rejected " + e.getMessage());
            }
        } else {
            equivalent(ordinary, query(level, ordinary), Integer.MAX_VALUE - 26);
            var saturated = WeightedList.of(List.of(new Weighted<>(zombie.value(), Integer.MAX_VALUE)));
            check(query(level, saturated) == saturated, "saturated original");
            System.out.println("TLM_PROBE max combined weight, saturated source PASS");
        }
        MAID_FAIRY_SPAWN_PROBABILITY.set(70);
        var phase = Identifier.parse("tlm_probe:earlier");
        var after = Identifier.parse("tlm_probe:later");
        var callbacks = PotentialSpawnsEvent.CALLBACK;
        int[] recorded = new int[2];
        // Register after the cache is warm. Vary the outcome even for an identical source and position.
        callbacks.addPhaseOrdering(phase, Event.DEFAULT_PHASE);
        callbacks.addPhaseOrdering(Event.DEFAULT_PHASE, after);
        callbacks.register(phase, e -> {
            if (e.getLevel() != level || !e.getPos().equals(POSITION)) return;
            int op = recorded[0]++ % 4;
            if (op == 0) e.removeSpawnerData(zombie, zombie.weight());
            if (op == 1) e.setCanceled(true);
            if (op == 2) e.addSpawnerData(spider);
        });
        callbacks.register(after, e -> {
            if (e.getLevel() != level || !e.getPos().equals(POSITION)) return;
            if (recorded[1]++ % 4 == 3) e.removeSpawnerData(fairy(70), 70);
        });
        for (int n = 0; n < 128; n++) {
            var actual = query(level, other).unwrap();
            var expected = switch (n % 4) {
                case 0, 1 -> List.of();
                case 2 -> List.of(zombie, spider, fairy(70));
                default -> List.of(zombie);
            };
            // Some Lithium lists compare by identity. Compare the immutable entries by value instead.
            check(expected.equals(actual), "event order " + n + " " + actual + " vs " + expected);
        }
        check(recorded[0] == 128 && recorded[1] == 128 && other.unwrap().equals(List.of(zombie)), "listener counts");
        System.out.println("TLM_PROBE 128 changes after warmup, early/late observers, removal, cancellation, no source writes");
        if (!control) {
            // The early and late listeners keep working. A second mod also appends its own identical fairy group.
            MAID_FAIRY_SPAWN_PROBABILITY.set(Integer.MAX_VALUE);
            var theirs = fairy(3);
            callbacks.register(after, e -> {
                if (e.getLevel() == level && e.getPos().equals(POSITION)) e.addSpawnerData(theirs);
            });
            check(List.of(theirs).equals(query(level, other).unwrap()), "removed zombie");
            check(query(level, other).unwrap().isEmpty(), "canceled after additions");
            var resultWithOther = query(level, other).unwrap();
            check(List.of(zombie, spider, fairy(Integer.MAX_VALUE - 29), theirs).equals(resultWithOther)
                    && resultWithOther.getLast() == theirs, "late contribution");
            var almostFull = new Weighted<>(zombie.value(), Integer.MAX_VALUE - 3);
            check(List.of(almostFull, theirs).equals(query(level, WeightedList.of(List.of(almostFull))).unwrap()),
                    "must drop only our own entry when later listeners fill the table");
            System.out.println("TLM_PROBE max weight with late additions, external fairy instance and saturated total PASS");
        }
    }
}
