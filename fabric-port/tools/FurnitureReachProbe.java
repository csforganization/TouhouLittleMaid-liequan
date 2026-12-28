package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.block.BlockMaidBed;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidBedTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidBoardGameTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFindHomeMealTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidJoyTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.UUID;

/** A maid can be within range of a table but on the opposite side of a wall. */
public final class FurnitureReachProbe implements DedicatedServerModInitializer {
    private static void setup(ServerLevel level, BlockPos at, int kind) {
        if (kind == 0) {
            var bed = InitBlocks.PINK_MAID_BED.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
            level.setBlock(at.south(), bed.setValue(BlockMaidBed.PART, BedPart.FOOT), 2);
            level.setBlock(at, bed.setValue(BlockMaidBed.PART, BedPart.HEAD), 2);
        } else if (kind == 1) {
            level.setBlock(at, InitBlocks.KEYBOARD.defaultBlockState(), 2);
        } else if (kind == 2) {
            level.setBlock(at, InitBlocks.WCHESS.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH), 2);
        } else {
            level.setBlock(at, InitBlocks.PICNIC_MAT.defaultBlockState(), 2);
        }
    }

    private static boolean sample(ServerLevel level, int kind, int obstruction) {
        var at = new BlockPos(8 + 14 * kind, 80, 8 + 14 * obstruction);
        setup(level, at, kind);
        if (level.getBlockEntity(at) == null) throw new AssertionError("fixture " + kind);
        var maid = new EntityMaid(level);
        maid.snapTo(at.getX() - 1.32, at.getY(), at.getZ() + .5, -90, 0);
        maid.setOwnerReference(EntityReference.of(new UUID(175, 400)));
        maid.setTame(true, false);
        maid.setHomeModeEnable(true);
        maid.setHomeTo(at, 6);
        maid.setOnGround(true);
        if (!level.addFreshEntity(maid)) throw new AssertionError("missing worker");
        if (obstruction == 1) {
            for (var pos : BlockPos.betweenClosed(at.offset(-1, 0, -1), at.offset(-1, 2, 1)))
                level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        }
        var seat = kind == 3 ? at.offset(2, 0, 2) : at.south(2);
        if (obstruction == 2) {
            level.setBlock(seat, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(seat.above(), Blocks.STONE.defaultBlockState(), 2);
        }
        boolean visible = MaidInteraction.visible(maid, maid.getEyePosition(), at);
        if (visible == (obstruction == 1)) throw new AssertionError("fixture sight " + kind + "/" + obstruction);
        Behavior<EntityMaid> task = switch (kind) {
            case 0 -> new MaidBedTask(.6f, 2);
            case 1 -> new MaidJoyTask(.6f, 2);
            case 2 -> new MaidBoardGameTask(.6f, 2);
            case 3 -> new MaidFindHomeMealTask(.6f, 2);
            default -> throw new AssertionError(kind);
        };
        task.tryStart(level, maid, level.getGameTime());
        var walk = maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        var ride = maid.getVehicle();
        boolean acted = kind == 0 ? maid.isSleeping() : ride != null;
        boolean detour = false;
        if (walk != null) {
            var stand = walk.getTarget().currentBlockPosition();
            var eye = Vec3.atBottomCenterOf(stand).add(0, maid.getEyeHeight(), 0);
            var path = maid.getNavigation().createPath(stand, 0);
            detour = !at.equals(stand) && path != null && path.canReach() && MaidInteraction.visible(maid, eye, at);
        }
        boolean ok = switch (obstruction) {
            case 0 -> acted && walk == null;
            case 1 -> !acted && detour;
            case 2 -> kind == 2 ? !acted : ride != null && !ride.blockPosition().equals(seat);
            default -> false;
        };
        System.out.println("TLM_PROBE furniture kind=" + kind + " wall=" + obstruction + " used=" + acted
                + " detour=" + detour + " seat=" + (ride == null ? "-" : ride.position()) + " ok=" + ok);
        return ok;
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((d, r, s) -> d.register(Commands.literal("tlm_furniture_reach")
                .requires(src -> src.getEntity() == null).executes(context -> {
                    try {
                        var level = context.getSource().getLevel();
                        int chunks = level.getChunkSource().getLoadedChunksCount();
                        var failed = new ArrayList<String>();
                        for (int wall = 0; wall <= 2; wall++) {
                            for (int kind = wall == 2 ? 2 : 0; kind < 4; kind++) {
                                if (!sample(level, kind, wall)) failed.add(kind + "/" + wall);
                            }
                        }
                        if (!failed.isEmpty() || chunks != level.getChunkSource().getLoadedChunksCount())
                            throw new AssertionError("bad seats " + failed);
                        System.out.println("TLM_PROBE PASS furniture reach");
                    } catch (Throwable problem) {
                        problem.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + problem);
                    }
                    return 1;
                })));
    }
}
