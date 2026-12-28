package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;

import java.io.DataOutputStream;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Run exactly the same physical moves against the packaged mod and the last release. */
public final class GroundContactProbe implements DedicatedServerModInitializer {
    private static final BlockPos FLOOR = new BlockPos(8, 79, 8);

    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_motion_check").requires(s -> s.getEntity() == null).executes(ctx -> {
                    System.out.println("TLM_PROBE PASS motion " + java.util.Arrays.toString(Sample.counts));
                    return 1;
                })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_ground").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                })));
    }

    static class Sample extends EntityMaid {
        private static final int[] counts = new int[10];

        Sample(ServerLevel level) {
            super(level);
        }

        @Override
        public void move(MoverType type, Vec3 movement) {
            counts[0]++;
            if (movement.x == 0 && movement.z == 0) {
                counts[1]++;
                if (movement.y < 0 && movement.y >= -0.12) {
                    counts[2]++;
                    if (movement == getDeltaMovement()) counts[3]++;
                    if (onGround()) counts[4]++;
                    var support = mainSupportingBlockPos.orElse(null);
                    if (support != null) {
                        counts[5]++;
                        var box = getBoundingBox();
                        if (box.minX > support.getX() && box.maxX < support.getX() + 1
                                && box.minZ > support.getZ() && box.maxZ < support.getZ() + 1) counts[6]++;
                        if (box.minY == support.getY() + 1 || box.minY == support.getY() + 0.9375) counts[7]++;
                        if (Math.abs(getX() - support.getX() - 0.5) < .5 && Math.abs(getZ() - support.getZ() - 0.5) < .5) counts[8]++;
                    }
                }
            }
            super.move(type, movement);
        }

        @Override
        protected void checkSupportingBlock(boolean grounded, Vec3 movement) {
            if (grounded && movement == Vec3.ZERO) counts[9]++;
            super.checkSupportingBlock(grounded, movement);
        }
    }

    private static void run(ServerLevel level) throws Exception {
        checkEyes(level);
        var terrain = List.of(Blocks.STONE, Blocks.GRASS_BLOCK, Blocks.FARMLAND, Blocks.DIRT_PATH, Blocks.OAK_SLAB,
                Blocks.OAK_STAIRS, Blocks.COBBLESTONE_WALL, Blocks.HONEY_BLOCK, Blocks.SLIME_BLOCK, Blocks.SOUL_SAND,
                Blocks.POWDER_SNOW, Blocks.SNOW, Blocks.OAK_TRAPDOOR, Blocks.SCAFFOLDING, Blocks.WATER, Blocks.ICE);
        int chunks = level.getChunkSource().getLoadedChunksCount();
        var sha = MessageDigest.getInstance("SHA-256");
        int count = 0;
        try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), sha))) {
            for (var block : terrain) {
                for (double offset : new double[]{0.50, 0.96, 0.24, 0.0}) {
                    for (int action = 0; action < 6; action++) {
                        level.setBlock(FLOOR.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                        level.setBlock(FLOOR, block.defaultBlockState(), Block.UPDATE_CLIENTS);
                        var maid = new EntityMaid(level);
                        maid.snapTo(8 + offset, 80.6, 8.5, 0, 0);
                        maid.setInvulnerable(true);
                        for (int tick = 0; tick < 40; tick++) {
                            Vec3 motion = new Vec3(0, -0.0784, 0);
                            MoverType cause = MoverType.SELF;
                            if (tick == 21) {
                                switch (action) {
                                    case 1 -> level.setBlock(FLOOR, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                                    case 2 -> motion = new Vec3(0, 0.42, 0);
                                    case 3 -> motion = new Vec3(-0.15, -0.08, -0.34);
                                    case 4 -> {
                                        cause = MoverType.PISTON;
                                        motion = new Vec3(0, 0.35, 0);
                                    }
                                    case 5 -> level.setBlock(FLOOR, Blocks.OAK_SLAB.defaultBlockState(), Block.UPDATE_CLIENTS);
                                }
                            }
                            maid.setDeltaMovement(motion);
                            maid.move(cause, maid.getDeltaMovement());
                            if (block == Blocks.STONE && offset == 0.5 && tick >= 16 && tick <= 20
                                    && (!maid.onGround() || maid.getY() != 80.0 || !maid.isSupportedBy(FLOOR))) {
                                throw new AssertionError("Lost support " + maid.position());
                            }
                            if (block == Blocks.STONE && offset == 0.5 && tick == 21 && action == 1
                                    && (maid.onGround() || maid.getY() >= 80.0)) throw new AssertionError("Kept removed support");
                            write(out, maid.position());
                            write(out, maid.getDeltaMovement());
                            out.writeDouble(maid.fallDistance);
                            out.writeBoolean(maid.onGround());
                            out.writeBoolean(maid.horizontalCollision);
                            out.writeBoolean(maid.verticalCollision);
                            out.writeBoolean(maid.verticalCollisionBelow);
                            out.writeLong(maid.mainSupportingBlockPos.map(BlockPos::asLong).orElse(-1L));
                            count++;
                        }
                    }
                }
                System.out.println("TLM_PROBE ground checked " + BuiltInRegistries.BLOCK.getKey(block));
            }
        }
        if (chunks != level.getChunkSource().getLoadedChunksCount()) throw new AssertionError("Extra chunks");
        for (int i = 0; i < 8; i++) {
            var sample = new Sample(level);
            sample.snapTo(2.5 + 3 * (i % 4), 80, 3.5 + 7 * (i / 4), 0, 0);
            sample.setTame(true, false);
            sample.setOwnerReference(EntityReference.of(new UUID(172, 1)));
            sample.setInvulnerable(true);
            sample.setSchedule(MaidSchedule.ALL);
            sample.getSchedulePos().changeHomeMode(sample, true);
            sample.setPickup(false);
            if (i < 4) sample.setTask(new TaskNormalFarm());
            if (i == 7) sample.setInSittingPose(true);
            sample.getRandom().setSeed(17200 + i);
            if (!level.addFreshEntity(sample)) throw new AssertionError("sample spawn");
        }
        System.out.println("TLM_PROBE PASS ground moves=" + count + " chunkDelta=0 sha256=" + HexFormat.of().formatHex(sha.digest()));
    }

    private static boolean vanillaEyes(ServerLevel level, EntityMaid maid) {
        if (maid.noPhysics) return false;
        float width = maid.getBbWidth() * 0.8F;
        var box = AABB.ofSize(maid.getEyePosition(), width, 1.0E-6, width);
        return BlockPos.betweenClosedStream(box).anyMatch(pos -> {
            var state = level.getBlockState(pos);
            return !state.isAir() && state.isSuffocating(level, pos)
                    && Shapes.joinIsNotEmpty(state.getCollisionShape(level, pos).move(pos), Shapes.create(box), BooleanOp.AND);
        });
    }

    private static void checkEyes(ServerLevel level) {
        for (int x = -1; x <= 0; x++) {
            for (int z = -1; z <= 0; z++) level.getChunk(x, z);
        }
        int chunks = level.getChunkSource().getLoadedChunksCount();
        var maid = new EntityMaid(level);
        int cases = 0, hits = 0;
        var terrain = List.of(Blocks.AIR, Blocks.STONE, Blocks.GLASS, Blocks.WATER, Blocks.SLIME_BLOCK,
                Blocks.PISTON, Blocks.SNOW, Blocks.FARMLAND, Blocks.OAK_SLAB, Blocks.SCAFFOLDING,
                Blocks.OAK_TRAPDOOR, Blocks.COBBLESTONE_WALL, Blocks.CACTUS, Blocks.AIR);
        for (int center : new int[]{-7, -1, 0, 7}) {
            var pos = new BlockPos(center, 96, center);
            for (var block : terrain) {
                level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (double scale : new double[]{1, 0.5, 2, 3}) {
                    maid.getAttribute(Attributes.SCALE).setBaseValue(scale);
                    for (Pose pose : List.of(Pose.STANDING, Pose.SWIMMING)) {
                        maid.setPose(pose);
                        maid.refreshDimensions();
                        double edge = (maid.getBbWidth() * 0.8F) * 0.5;
                        for (double dx : new double[]{-edge, -edge + 1.0E-6, 0, 0.5, 1, 1 + edge - 1.0E-6, 1 + edge}) {
                            for (double dy : new double[]{-1.0E-6, -1.0E-7, 0, 0.25, 0.875, 1, 1.000001}) {
                                maid.snapTo(center + dx, 96 + dy - maid.getEyeHeight(), center + 1 - dx, 0, 0);
                                maid.noPhysics = cases % 17 == 0;
                                boolean expected = vanillaEyes(level, maid);
                                if (expected != maid.isInWall()) {
                                    throw new AssertionError(block + " " + scale + " " + maid.getEyePosition() + " " + pose);
                                }
                                if (expected) hits++;
                                cases++;
                            }
                        }
                    }
                }
            }
        }
        if (chunks != level.getChunkSource().getLoadedChunksCount() || hits < 100) throw new AssertionError("Eye coverage " + hits);
        System.out.println("TLM_PROBE eyes=" + cases + " suffocating=" + hits + " chunkDelta=0");
    }

    private static void write(DataOutputStream out, Vec3 value) throws Exception {
        out.writeDouble(value.x);
        out.writeDouble(value.y);
        out.writeDouble(value.z);
    }
}
