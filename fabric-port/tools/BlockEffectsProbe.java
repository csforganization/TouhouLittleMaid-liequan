package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.io.DataOutputStream;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

/** Same trace and combined block effects on the previously released and current packaged classes. */
public final class BlockEffectsProbe implements DedicatedServerModInitializer {
    private static int visits;
    private static long order;
    private static Vec3 stuck;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_block_effects").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                })));
    }

    private static void count(BlockState state) {
        visits++;
        order = order * 31 + BuiltInRegistries.BLOCK.getKey(state.getBlock()).hashCode();
    }

    private static void run(ServerLevel level) throws Exception {
        var maid = new EntityMaid(level) {
            @Override
            protected void onInsideBlock(BlockState state) {
                count(state);
                super.onInsideBlock(state);
            }

            @Override
            public void makeStuckInBlock(BlockState state, Vec3 multiplier) {
                stuck = multiplier;
                super.makeStuckInBlock(state, multiplier);
            }
        };
        var shot = new EntityDanmaku(level, maid) {
            @Override
            protected void onInsideBlock(BlockState state) {
                count(state);
                super.onInsideBlock(state);
            }

            @Override
            public void makeStuckInBlock(BlockState state, Vec3 multiplier) {
                stuck = multiplier;
                super.makeStuckInBlock(state, multiplier);
            }
        };
        for (int x = -1; x <= 0; x++) for (int z = -1; z <= 0; z++) level.getChunk(x, z);
        int chunks = level.getChunkSource().getLoadedChunksCount();
        var blocks = List.of(Blocks.AIR, Blocks.CAVE_AIR, Blocks.STONE, Blocks.WATER, Blocks.COBWEB,
                Blocks.HONEY_BLOCK, Blocks.OAK_FENCE, Blocks.POWDER_SNOW, Blocks.SWEET_BERRY_BUSH,
                Blocks.BUBBLE_COLUMN, Blocks.FIRE, Blocks.LAVA, Blocks.SCAFFOLDING, Blocks.SNOW, Blocks.AIR);
        var rng = new Random(172);
        int checks = 0, fire = 0, snow = 0, webs = 0;
        var sha = MessageDigest.getInstance("SHA-256");
        try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), sha))) {
            for (Entity entity : List.of(maid, shot)) {
                entity.setInvulnerable(true);
                entity.getRandom().setSeed(10L);
                for (int offset : new int[]{7, -7, 0, -1}) {
                    for (int y : new int[]{96, 101}) {
                        var cell = new BlockPos(offset, y, offset);
                        for (var block : blocks) {
                            level.setBlock(cell, block.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                            for (int trial = 0; trial < 128; trial++) {
                                double radius = entity.getBbWidth() / 2;
                                double shift = trial < 8 ? -radius + (trial - 4) * 0.000005 : rng.nextDouble(-1, 2);
                                var mid = new Vec3(offset + shift, y + rng.nextDouble(-0.5, 1.25), offset + rng.nextDouble(-0.5, 1.5));
                                var step = switch (trial % 8) {
                                    case 0 -> Vec3.ZERO;
                                    case 1 -> new Vec3(1.6, 0, 0);
                                    case 2 -> new Vec3(0, -1.9, 0);
                                    case 3 -> new Vec3(0, 0, -1.3);
                                    case 4 -> new Vec3(0.01, 0.01, 0.01);
                                    default -> new Vec3(rng.nextDouble(-2, 2), rng.nextDouble(-2, 2), rng.nextDouble(-2, 2));
                                };
                                var from = mid.subtract(step);
                                var to = mid.add(step);
                                entity.setPos(to);
                                entity.setDeltaMovement(step);
                                entity.setIsInPowderSnow(false);
                                entity.setRemainingFireTicks(0);
                                entity.setTicksFrozen(0);
                                order = 0;
                                stuck = Vec3.ZERO;
                                entity.applyEffectsFromBlocks(from, to);
                                out.writeLong(order);
                                out.writeDouble(stuck.x);
                                out.writeDouble(stuck.y);
                                out.writeDouble(stuck.z);
                                out.writeDouble(entity.getDeltaMovement().y);
                                out.writeBoolean(entity.isInPowderSnow);
                                out.writeInt(entity.getRemainingFireTicks());
                                out.writeInt(entity.getTicksFrozen());
                                if (entity.getRemainingFireTicks() > 0) fire++;
                                if (entity.isInPowderSnow) snow++;
                                if (stuck != Vec3.ZERO) webs++;
                                checks++;
                            }
                        }
                    }
                }
            }
        }
        if (chunks != level.getChunkSource().getLoadedChunksCount() || visits < 500 || fire < 50 || snow < 50 || webs < 50) {
            throw new AssertionError("Incomplete trace " + visits + " fire=" + fire + " powder=" + snow + " sticks=" + webs);
        }
        System.out.println("TLM_PROBE PASS effects checks=" + checks + " visits=" + visits + " fire=" + fire + " snow=" + snow
                + " sticks=" + webs + " chunks=0 sha256=" + HexFormat.of().formatHex(sha.digest()));
    }
}
