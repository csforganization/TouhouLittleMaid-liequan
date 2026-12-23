package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.block.IBoardGameBlock;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityBoard;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/** Real board seats in a disposable dedicated world. No hooks in board or seat logic. */
public final class BoardSeatProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String phase : new String[]{"original", "copied", "reload", "occupy", "remove", "final"}) {
                dispatcher.register(Commands.literal("tlm_seat_" + phase).requires(s -> s.getEntity() == null).executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    for (int x : new int[]{3, 8, 13}) {
                        inspect(level, phase, x, 3, phase.equals("original"));
                        if (!phase.equals("original")) inspect(level, phase, x, 8, phase.equals("occupy"));
                        if (phase.equals("copied") || phase.equals("reload")) inspect(level, phase, x, 13, false);
                    }
                    System.out.println("TLM_SEAT done " + phase);
                    return 1;
                }));
            }
        });
    }

    private static void inspect(ServerLevel level, String phase, int x, int z, boolean enter) {
        BlockPos pos = new BlockPos(x, 80, z);
        BlockEntityBoard board = (BlockEntityBoard) level.getBlockEntity(pos);
        if (enter) {
            EntityMaid maid = (EntityMaid) level.getEntity(new UUID(0, 11000 + 100 * z + x));
            var state = level.getBlockState(pos);
            ((IBoardGameBlock) state.getBlock()).startMaidSit(maid, state, level, pos);
        }
        EntityMaid seated = board.seatedMaid();
        System.out.println("TLM_SEAT " + phase + " " + x + " " + z + " " + board.getSitId() + " "
                + (seated == null ? 0 : seated.getUUID().getLeastSignificantBits()));
    }
}
