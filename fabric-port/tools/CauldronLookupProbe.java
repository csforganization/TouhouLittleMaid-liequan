package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.task.CauldronSupply;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/** A dense warehouse and working taps in different chunk sections, including removal and refilling. */
public final class CauldronLookupProbe implements DedicatedServerModInitializer {
    private static final BlockPos CENTER = new BlockPos(8, 80, 8);
    private static final BlockPos FAR = CENTER.east(24);
    private static final BlockPos NEAR = CENTER.east(3);
    private static final BlockPos HIGH = CENTER.west(2).above(5);
    private static final BlockPos LOW = CENTER.west(1).below(2);
    private static final int COUNT = 128;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((d, r, s) -> d.register(Commands.literal("tlm_tap_search")
                .requires(src -> src.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS tap lookup");
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                })));
    }

    private static void tap(ServerLevel level, BlockPos pot) {
        var state = BuiltInRegistries.BLOCK.getOptional(Identifier.parse("kaleidoscope_tavern:tap")).orElseThrow()
                .defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST);
        level.setBlock(pot, Blocks.CAULDRON.defaultBlockState(), 2);
        level.setBlock(pot.above().east(), Blocks.WATER_CAULDRON.defaultBlockState(), 2);
        level.setBlock(pot.above(), state, 2);
    }

    private static void run(ServerLevel level) {
        int old = level.getChunkSource().getLoadedChunksCount();
        compare(level, "empty", null, null);
        for (var pos : BlockPos.betweenClosed(0, 81, 0, 63, 81, 31)) {
            level.setBlock(pos, Blocks.BARREL.defaultBlockState(), 2);
        }
        compare(level, "dense", null, null);
        tap(level, FAR);
        compare(level, "far", FAR, FAR);
        tap(level, HIGH);
        compare(level, "high", FAR, HIGH);
        tap(level, NEAR);
        compare(level, "near", NEAR, NEAR);
        level.setBlock(NEAR.above().east(), Blocks.CAULDRON.defaultBlockState(), 2);
        compare(level, "dry", FAR, HIGH);
        level.setBlock(NEAR.above().east(), Blocks.WATER_CAULDRON.defaultBlockState(), 2);
        compare(level, "refill", NEAR, NEAR);
        level.setBlock(NEAR.above(), Blocks.AIR.defaultBlockState(), 2);
        compare(level, "remove", FAR, HIGH);
        tap(level, LOW);
        compare(level, "below", LOW, LOW);
        if (level.getChunkSource().getLoadedChunksCount() != old) throw new AssertionError("new chunks");
    }

    private static void compare(ServerLevel level, String stage, BlockPos shortResult, BlockPos tallResult) {
        var metrics = new ServerMetrics();
        for (int height : List.of(2, 6)) {
            BlockPos expected = height == 2 ? shortResult : tallResult;
            for (int range : List.of(6, 32)) {
                Vec3 origin = Vec3.atBottomCenterOf(CENTER);
                Predicate<BlockPos> usable = pos -> pos.closerThan(CENTER, range + 1)
                        && level.getBlockState(pos).is(Blocks.CAULDRON)
                        && CauldronSupply.supply(level, pos.above()) == Items.WATER_BUCKET;
                for (var pass = 0; pass < 6; pass++) {
                    if (pass >= 2) metrics.start();
                    for (int i = 0; i < COUNT; i++) {
                        var found = CauldronSupply.receiver(level, CENTER, range, height, origin, usable);
                        if (!Objects.equals(found, range == 6 && FAR.equals(expected) ? null : expected)) {
                            throw new AssertionError(stage + " " + height + "/" + range + " incorrect receiver " + found);
                        }
                    }
                    if (pass >= 2) metrics.finish("tap_" + stage + "_" + height + "_" + range, COUNT);
                }
            }
        }
    }
}
