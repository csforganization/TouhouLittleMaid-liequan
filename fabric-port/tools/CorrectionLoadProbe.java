package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.PlayerDanmaku;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Method;
import java.util.*;

/** Compare real target lookup to an independent full search. No projectiles are tracked. */
public final class CorrectionLoadProbe implements DedicatedServerModInitializer {
    private static final int BURST = 32;
    private record Sample(PlayerDanmaku shot, EntityDanmaku bullet, Vec3 axis, Vec3 expected) {}

    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_cone_load").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS cone load");
                    } catch (Throwable err) {
                        err.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + err);
                    }
                    return 1;
                })));
    }

    private static Vec3 expected(List<Mob> mobs, Vec3 origin, Vec3 axis, int level, double range) {
        double radius = Math.min(range, 4 + 2 * level);
        double best = Math.cos(Math.toRadians(4 + 4 * level));
        Vec3 aim = null;
        for (var mob : mobs) {
            if (mob.getType() != EntityTypes.CREEPER) continue;
            var to = mob.getBoundingBox().getCenter().subtract(origin);
            if (to.length() > radius) continue;
            double score = to.normalize().dot(axis);
            if (score > best) {
                best = score;
                aim = to.normalize();
            }
        }
        return aim;
    }

    private static Vec3 acquire(Sample sample, Player shooter, Method find) throws Exception {
        return (Vec3) find.invoke(sample.shot, sample.bullet, shooter, sample.axis);
    }

    private static void obstacles(ServerLevel level, Method find, java.lang.reflect.Field origin) throws Exception {
        var shooter = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "TlmWall"));
        shooter.snapTo(8.5, 93, 2.5, 0, 0);
        var hits = new HashSet<Integer>();
        var shot = new PlayerDanmaku(hits, 4, 0, 32);
        var bullet = new EntityDanmaku(level, shooter).playerShot(shot);
        origin.set(shot, bullet.position());
        var mobs = new ArrayList<Mob>();
        var wall = new BlockPos(8, 94, 7);
        if (!level.getBlockState(wall).isAir()) throw new AssertionError("occupied wall");
        try {
            for (double x : new double[]{8.5, 6.5, 10.5}) {
                var mob = EntityTypes.CREEPER.create(level, EntitySpawnReason.COMMAND);
                mob.setNoAi(true);
                mob.snapTo(x, bullet.getY() - mob.getBbHeight() / 2, 12.5, 0, 0);
                if (!level.addFreshEntity(mob)) throw new AssertionError("wall spawn");
                mobs.add(mob);
            }
            // Same shot across successive calls. A change to the world must apply immediately.
            int[] results = {0, 1, 2, 2, -1, 1, 0, 1, -1, 0};
            for (int i = 0; i < results.length; i++) {
                switch (i) {
                    case 1 -> level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                    case 2 -> mobs.get(1).setInvisible(true);
                    case 3 -> { mobs.get(1).setInvisible(false); hits.add(mobs.get(1).getId()); }
                    case 4 -> mobs.get(2).setInvulnerable(true);
                    case 5 -> hits.clear();
                    case 6 -> level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
                    case 7 -> mobs.getFirst().setPos(8.5, mobs.getFirst().getY(), 14.501);
                    case 8, 9 -> {
                        double range = i == 8 ? 9.999 : 10.0;
                        mobs.getFirst().setPos(8.5, mobs.getFirst().getY(), 12.5);
                        shot = new PlayerDanmaku(hits, 4, 0, range);
                        origin.set(shot, bullet.position());
                    }
                }
                int selected = -1;
                double best = Math.cos(Math.toRadians(20));
                Vec3 aim = null;
                for (int m = 0; m < mobs.size(); m++) {
                    var mob = mobs.get(m);
                    var center = mob.getBoundingBox().getCenter();
                    var to = center.subtract(bullet.position());
                    if (to.length() > (i == 8 ? 9.999 : i == 9 ? 10 : 12) || mob.isInvisibleTo(shooter)
                            || hits.contains(mob.getId()) || mob.isInvulnerable() || !mob.canBeHitByProjectile()) continue;
                    if (level.clip(new ClipContext(bullet.position(), center, ClipContext.Block.COLLIDER,
                            ClipContext.Fluid.NONE, bullet)).getType() != HitResult.Type.MISS) continue;
                    if (to.normalize().z > best) {
                        aim = to.normalize();
                        selected = m;
                        best = aim.z;
                    }
                }
                Vec3 actual = acquire(new Sample(shot, bullet, Vec3.Z_AXIS, aim), shooter, find);
                if (selected != results[i] || !Objects.equals(actual, aim))
                    throw new AssertionError("case " + i + " selected=" + selected + " expected=" + aim + " got=" + actual);
            }
            System.out.println("TLM_PROBE dynamic checks=10: occlusion, tie, invisible, previous hit, invulnerable, movement and range");
        } finally {
            mobs.forEach(Entity::discard);
            level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
        }
    }

    private static void compareFlight(ServerLevel level, Player player) {
        var metrics = new ServerMetrics();
        var wall = new BlockPos(8, 111, 8);
        var plain = new EntityDanmaku(level, player);
        var shot = new EntityDanmaku(level, player).playerShot(new PlayerDanmaku(Set.of(), 4, 0, 32));
        var movements = new Vec3[256];
        var rng = new Random(261706);
        for (int i = 0; i < movements.length; i++) {
            movements[i] = new Vec3(rng.nextDouble(-.25, .25), rng.nextDouble(-.25, .25), 1.8);
        }
        for (var bullet : List.of(plain, shot)) bullet.setPos(8.5, 111.5, 7.125);
        for (boolean blocked : new boolean[]{false, true}) {
            level.setBlock(wall, blocked ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(),
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            for (int pass = -3; pass < 5; pass++) {
                for (int n = 0; n < 2; n++) {
                    var bullet = ((n + pass) & 1) == 0 ? plain : shot;
                    int count = 65536;
                    int hits = 0;
                    if (pass >= 0) metrics.start();
                    for (int i = 0; i < count; i++) {
                        bullet.setDeltaMovement(movements[i & 255]);
                        var hit = ProjectileUtil.getHitResultOnMoveVector(bullet, entity -> false);
                        if (hit.getType() == HitResult.Type.BLOCK) hits++;
                    }
                    if (pass >= 0) metrics.finish("clip-" + (blocked ? "wall-" : "open-")
                            + (bullet == shot ? "player" : "plain"), count);
                    if (hits != (blocked ? count : 0)) throw new AssertionError("clip hits " + hits);
                }
            }
        }
        level.setBlock(wall, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private static boolean trajectory(ServerLevel level, EntityDanmaku bullet, Vec3 start, Vec3 end) {
        bullet.setPos(start);
        bullet.setDeltaMovement(end.subtract(start));
        // ProjectileUtil computes the endpoint from velocity; re-add it to preserve the exact rounding.
        var context = new ClipContext(start, start.add(bullet.getDeltaMovement()), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, bullet);
        var expected = level.clipIncludingBorder(context);
        var actual = ProjectileUtil.getHitResultOnMoveVector(bullet, entity -> false);
        if (!(actual instanceof BlockHitResult hit) || hit.getType() != expected.getType()
                || !hit.getLocation().equals(expected.getLocation()) || hit.isInside() != expected.isInside()
                || hit.isWorldBorderHit() != expected.isWorldBorderHit() || hit.getDirection() != expected.getDirection()
                || !hit.getBlockPos().equals(expected.getBlockPos())) {
            throw new AssertionError("Projectile " + start + " -> " + end + " expected " + expected + " got " + actual);
        }
        return expected.isWorldBorderHit();
    }

    private static void sight(ServerLevel level, Player player, java.lang.reflect.Field origin) throws Exception {
        var visible = PlayerDanmaku.class.getDeclaredMethod("visible", EntityDanmaku.class, Vec3.class);
        visible.setAccessible(true);
        var shot = new PlayerDanmaku(Set.of(), 4, 0, 32);
        var bullet = new EntityDanmaku(level, player).playerShot(shot);
        var rng = new Random(261703);
        var blocks = List.of(Blocks.AIR.defaultBlockState(), Blocks.CAVE_AIR.defaultBlockState(),
                Blocks.STONE.defaultBlockState(), Blocks.WATER.defaultBlockState(), Blocks.GLASS.defaultBlockState(),
                Blocks.IRON_BARS.defaultBlockState(), Blocks.OAK_SLAB.defaultBlockState(), Blocks.OAK_STAIRS.defaultBlockState(),
                Blocks.OAK_TRAPDOOR.defaultBlockState(), Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(BlockStateProperties.OPEN, true),
                Blocks.OAK_DOOR.defaultBlockState(), Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.OPEN, true),
                Blocks.OAK_FENCE.defaultBlockState(), Blocks.COBWEB.defaultBlockState(), Blocks.AIR.defaultBlockState());
        for (int x = -1; x <= 0; x++) for (int z = -1; z <= 0; z++) level.getChunk(x, z);
        int chunks = level.getChunkSource().getLoadedChunksCount();
        int total = 0, blocked = 0;
        for (int n : new int[]{-7, -1, 0, 7}) {
            var cell = new BlockPos(n, 111, n);
            for (var state : blocks) {
                level.setBlock(cell, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                for (int i = 0; i < 384; i++) {
                    double y = i % 4 == 0 ? i % 16 * 0.0625 : rng.nextDouble();
                    double x = i % 3 == 0 ? 0 : i % 5 == 0 ? 1 : rng.nextDouble();
                    var mid = new Vec3(n + x, 111 + y, n + rng.nextDouble());
                    var diff = switch (i % 6) {
                        case 0 -> new Vec3(0, 5.5, 0);
                        case 1 -> new Vec3(2, 0, 0);
                        case 2 -> new Vec3(0, 0, -3);
                        default -> new Vec3(rng.nextDouble(-3, 3), rng.nextDouble(-3, 3), rng.nextDouble(-3, 3));
                    };
                    var start = mid.subtract(diff);
                    var end = mid.add(diff);
                    origin.set(shot, start);
                    var context = new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bullet);
                    boolean clear = level.clip(context).getType() == HitResult.Type.MISS;
                    if ((boolean) visible.invoke(shot, bullet, end) != clear) {
                        throw new AssertionError("Sight " + state + " " + start + " " + end);
                    }
                    trajectory(level, bullet, start, end);
                    if (!clear) blocked++;
                    total++;
                }
            }
        }
        var border = level.getWorldBorder();
        var size = border.getSize();
        int borders = 0;
        try {
            border.setSize(12);
            var plain = new EntityDanmaku(level, player);
            for (var projectile : List.of(bullet, plain)) {
                for (double x : new double[]{-8, -6, -5, 0, 5, 6, 8}) {
                    for (double dx : new double[]{-4, -1, 0, 1, 4}) {
                        var start = new Vec3(x, 112.75, 2.5);
                        if (trajectory(level, projectile, start, start.add(dx, 0, 0))) borders++;
                    }
                }
            }
        } finally {
            border.setSize(size);
        }
        if (borders == 0) throw new AssertionError("No world border hits");
        System.out.printf("TLM_PROBE trajectory=%d borders=%d%n", total + 70, borders);
        if (blocked < 2000 || blocked > total - 2000 || chunks != level.getChunkSource().getLoadedChunksCount())
            throw new AssertionError("sight coverage " + total + "/" + blocked);
        System.out.printf("TLM_PROBE sight=%d clear=%d blocked=%d chunkDelta=0%n", total, total - blocked, blocked);
    }

    private static void run(ServerLevel level) throws Exception {
        var shooter = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "TlmCone"));
        shooter.snapTo(8.5, 93, 8.5, 0, 0);
        var find = PlayerDanmaku.class.getDeclaredMethod("findTarget", EntityDanmaku.class, Player.class, Vec3.class);
        find.setAccessible(true);
        var origin = PlayerDanmaku.class.getDeclaredField("origin");
        origin.setAccessible(true);
        var mobs = new ArrayList<Mob>();
        var random = new Random(261702);
        sight(level, shooter, origin);
        compareFlight(level, shooter);
        int before = level.getChunkSource().getLoadedChunksCount();
        obstacles(level, find, origin);
        try {
            for (int i = 0; i < 192; i++) {
                var type = i % 3 == 0 ? EntityTypes.COW : EntityTypes.CREEPER;
                var mob = type.create(level, EntitySpawnReason.COMMAND);
                mob.setNoAi(true);
                mob.snapTo(0.5 + random.nextDouble() * 15, 89 + random.nextDouble() * 10,
                        0.5 + random.nextDouble() * 15, 0, 0);
                if (!level.addFreshEntity(mob)) throw new AssertionError("mob");
                mobs.add(mob);
            }
            for (int rank = 1; rank <= 4; rank++) {
                var samples = new ArrayList<Sample>();
                for (int i = 0; i < 512; i++) {
                    double distance = i % 4 == 0 ? random.nextDouble() * 9 + 1 : 32;
                    var shot = new PlayerDanmaku(Set.of(), rank, 0, distance);
                    var bullet = new EntityDanmaku(level, shooter).playerShot(shot);
                    var direction = i % 61 == 0 ? Vec3.Y_AXIS : i % 53 == 0 ? Vec3.Y_AXIS.reverse()
                            : Vec3.directionFromRotation((float) (random.nextDouble() * 168 - 84), random.nextInt(360)).normalize();
                    origin.set(shot, bullet.position());
                    var sample = new Sample(shot, bullet, direction, expected(mobs, bullet.position(), direction, rank, distance));
                    if (!Objects.equals(acquire(sample, shooter, find), sample.expected)) throw new AssertionError("target " + rank + ":" + i);
                    samples.add(sample);
                }
                var metrics = new ServerMetrics();
                int hits = 0;
                var times = new long[512];
                for (int n = -256; n < times.length; n++) {
                    if (n == 0) {
                        hits = 0;
                        metrics.start();
                    }
                    long start = System.nanoTime();
                    for (int i = 0; i < BURST; i++) {
                        var sample = samples.get(Math.floorMod(n * BURST + i, samples.size()));
                        if (acquire(sample, shooter, find) != null) hits++;
                    }
                    if (n >= 0) times[n] = System.nanoTime() - start;
                }
                metrics.finish("rank-" + rank, times.length * BURST);
                Arrays.sort(times);
                System.out.printf(Locale.ROOT, "TLM_PROBE rank=%d checks=512 mobs=%d batch=%d p50=%.4fms p95=%.4fms p99=%.4fms hits=%d%n",
                        rank, mobs.size(), BURST, times[times.length / 2] / 1e6, times[times.length * 95 / 100] / 1e6,
                        times[times.length * 99 / 100] / 1e6, hits);
            }
            if (before != level.getChunkSource().getLoadedChunksCount()) throw new AssertionError("loaded chunks");
        } finally {
            mobs.forEach(Entity::discard);
        }
    }
}
