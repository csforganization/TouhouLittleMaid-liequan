package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation.MaidNodeEvaluator;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.registry.LandPathTypeRegistry;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Console-only, in a frozen test world. Keep the entities and release the individual searches. */
public final class NavigationMemoryProbe implements DedicatedServerModInitializer {
    private final List<EntityMaid> maids = new ArrayList<>();
    private final ServerMetrics metrics = new ServerMetrics();
    private int visited;
    private long checksum;
    private int chunks;
    private PathType hazard = PathType.FIRE;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, environment) -> {
            for (String phase : List.of("spawn", "small", "wide", "repeat", "water", "return", "terrain")) {
                dispatcher.register(Commands.literal("tlm_nav_" + phase).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel(), phase);
                    } catch (RuntimeException | AssertionError ex) {
                        ex.printStackTrace();
                        System.out.println("TLM_NAV FAIL " + ex);
                    }
                    return 1;
                }));
            }
        });
    }

    private void run(ServerLevel level, String phase) {
        if (!level.tickRateManager().isFrozen()) throw new AssertionError("freeze the test world");
        if (phase.equals("terrain")) {
            compareTerrain(level);
            if (level.getChunkSource().getLoadedChunksCount() != chunks) throw new AssertionError("new chunks");
            System.out.println("TLM_NAV terrain ok");
            return;
        }
        if (phase.equals("spawn")) {
            if (!maids.isEmpty()) throw new AssertionError("already started");
            chunks = level.getChunkSource().getLoadedChunksCount();
            for (int i = 0; i < 48; i++) {
                var maid = new EntityMaid(level);
                maid.snapTo(28.5 + i % 8, 80, 21.5 + i / 8, 0, 0);
                maid.setNoAi(true);
                maid.setOnGround(true);
                maid.getNavigationManager().resetNavigation();
                if (!level.addFreshEntity(maid)) throw new AssertionError("spawn " + i);
                maids.add(maid);
            }
        }
        boolean water = phase.equals("water");
        if (water) {
            compareRegion(level, new BlockPos(31, 80, 23));
            compareRegion(level, new BlockPos(-1, 80, 0));
            compareRegion(level, new BlockPos(-8192, 80, 8192));
        }
        int radius = switch (phase) {
            case "spawn" -> 0;
            case "small", "return" -> 12;
            case "water" -> 5;
            default -> 28;
        };
        visited = 0;
        checksum = 0;
        metrics.start();
        for (var maid : maids) {
            if (!maid.isAlive() || maid.isRemoved()) throw new AssertionError("removed");
            var manager = maid.getNavigationManager();
            if (phase.equals("return")) manager.resetNavigation();
            if (maid.getRawNavigation() != manager.getBasicNavigation()) throw new AssertionError("lost ground navigation");
            if (radius == 0) continue;
            var center = maid.blockPosition();
            var nav = water ? manager.getWaterNavigation() : manager.getBasicNavigation();
            if (water && (nav != manager.getWaterNavigation() || !level.isWaterAt(center))) {
                throw new AssertionError("water navigation or pool");
            }
            float cost = maid.getPathfindingMalus(PathType.WALKABLE);
            var goal = center.offset(4, 0, 0);
            var path = nav.createPath(goal, 0);
            if (path == null || !path.canReach()) throw new AssertionError("no route to " + goal);
            var search = new MaidPathFindingBFS(nav.getNodeEvaluator(), level, maid, center, radius, 7);
            try {
                if (search.find(this::visit).isPresent() || !search.canPathReach(goal)) throw new AssertionError("bad reachability");
            } finally {
                search.finish();
            }
            if (maid.getPathfindingMalus(PathType.WALKABLE) != cost || path.getEndNode() == null
                    || !path.getEndNode().asBlockPos().equals(goal) || path.getNodeCount() < 4) {
                throw new AssertionError("route or pathfinding cost changed");
            }
        }
        metrics.finish(phase, maids.size());
        if (maids.size() != 48 || level.getChunkSource().getLoadedChunksCount() != chunks) throw new AssertionError("fixture changed");
        System.out.printf(Locale.ROOT, "TLM_NAV %s count=%d radius=%d visited=%d checksum=%d chunks=0%n",
                phase, maids.size(), radius, visited, checksum);
    }

    private void compareTerrain(ServerLevel level) {
        if (LandPathTypeRegistry.getPathTypeProvider(Blocks.LAPIS_BLOCK) != null) {
            throw new AssertionError("Unexpected path type provider");
        }
        LandPathTypeRegistry.registerDynamic(Blocks.LAPIS_BLOCK, (state, view, pos, adjacent) -> hazard);
        BlockPos center = new BlockPos(52, 80, 23);
        var maid = maids.getFirst();
        var plain = new PathNavigationRegion(level, center.offset(-12, -7, -12), center.offset(12, 7, 12));
        var reference = new PathfindingContext(plain, maid);
        var vanilla = new WalkNodeEvaluator() {
            double floor(BlockPos pos) {
                return getFloorLevel(pos);
            }
        };
        var probe = new MaidNodeEvaluator() {
            void compare() {
                for (BlockPos pos : BlockPos.betweenClosed(center.offset(-10, -1, -10), center.offset(10, 1, 10))) {
                    int x = pos.getX(), y = pos.getY(), z = pos.getZ();
                    PathType expected = getPathType(reference, x, y, z);
                    PathType actual = getPathType(currentContext, x, y, z);
                    if (actual != expected) throw new AssertionError("terrain " + pos + " " + expected + " vs " + actual);
                    if (getFloorLevel(pos) != vanilla.floor(pos)) throw new AssertionError("floor " + pos);
                }
                // The same provider and coordinates can change even without moving the maid.
                for (PathType value : List.of(PathType.FIRE, PathType.DAMAGING, PathType.FIRE)) {
                    hazard = value;
                    PathType expected = getPathType(reference, 51, 80, 23);
                    PathType actual = getPathType(currentContext, 51, 80, 23);
                    if (expected != (value == PathType.FIRE ? PathType.FIRE_IN_NEIGHBOR : PathType.DAMAGING_IN_NEIGHBOR)
                            || actual != expected) throw new AssertionError("dynamic " + value + " " + expected + " vs " + actual);
                }
            }
        };
        probe.setCanFloat(true);
        vanilla.setCanFloat(true);
        vanilla.prepare(plain, maids.get(1));
        try {
            var search = new MaidPathFindingBFS(probe, level, maid, center, 12, 7);
            try {
                probe.compare();
                probe.setCanFloat(false);
                vanilla.setCanFloat(false);
                probe.compare();
            } finally {
                search.finish();
            }
        } finally {
            vanilla.done();
        }
    }

    private void compareRegion(ServerLevel level, BlockPos center) {
        var reference = new PathNavigationRegion(level, center.offset(-12, -7, -12), center.offset(12, 7, 12));
        var probe = new MaidNodeEvaluator() {
            @Override
            public void prepare(PathNavigationRegion region, Mob mob) {
                super.prepare(region, mob);
                // Check real water, negative coordinates, absent chunks, both height limits and repeated reads.
                int[] edges = {-32, -16, -1, 0, 1, 16, 32};
                int[] heights = {level.getMinY() - 1, 79, 80, 81, level.getMaxY() + 1};
                for (int x : edges) {
                    for (int z : edges) {
                        for (int y : heights) {
                            var pos = center.offset(x, 0, z).atY(y);
                            if (region.getBlockState(pos) != reference.getBlockState(pos)
                                    || region.getFluidState(pos) != reference.getFluidState(pos)) {
                                throw new AssertionError("Mismatched block or fluid at " + pos);
                            }
                        }
                    }
                }
            }

            @Override
            public Node getStart() {
                return new Node(center.getX(), center.getY(), center.getZ());
            }
        };
        var search = new MaidPathFindingBFS(probe, level, maids.getFirst(), center, 12, 7);
        search.finish();
        System.out.println("TLM_NAV region checked=245 center=" + center);
    }

    private boolean visit(BlockPos pos) {
        visited++;
        checksum = 31 * checksum + pos.asLong();
        return false;
    }
}
