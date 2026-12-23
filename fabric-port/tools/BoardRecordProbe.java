package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidGomokuAI;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.Type;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntitySit;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/** Isolate manager state from board adjudication. Actual winning moves are covered by board_smoke. */
public final class BoardRecordProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String stage : new String[]{"initial", "award", "reload", "leave"}) {
                dispatcher.register(Commands.literal("tlm_record_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        for (int i = 1; i <= 3; i++) inspect(ctx.getSource().getLevel(), i, stage);
                        System.out.println("TLM_RECORD done " + stage);
                        return 1;
                    } catch (RuntimeException ex) {
                        ex.printStackTrace();
                        System.out.println("TLM_RECORD failed " + stage);
                        return 0;
                    }
                }));
            }
        });
    }

    private static void inspect(ServerLevel level, int i, String stage) {
        if (!(level.getEntity(new UUID(0, 4600 + i)) instanceof EntityMaid maid)) throw new IllegalStateException("missing " + i);
        var manager = maid.getGameManager();
        var favor = maid.getFavorabilityManager();
        var old = ((AttachmentTarget) maid).getAttachedOrCreate(InitDataAttachment.GAME);
        int count = manager.getGomokuWinCount();
        if (stage.equals("award")) {
            manager.increaseGomokuWinCount();
            manager.markStatue(i == 2);
            if (i == 1) {
                favor.apply(Type.GOMOKU_WIN);
                favor.apply(Type.GOMOKU_WIN);
            } else if (i == 3) {
                favor.apply(Type.CCHESS_WIN);
                favor.apply(Type.WCHESS_WIN);
            }
        } else if (stage.equals("reload")) {
            // Check the saved cooldown independently of the visible expression.
            if (i == 1) favor.apply(Type.GOMOKU_WIN);
            if (i == 3) favor.apply(Type.WCHESS_WIN);
        }
        System.out.println("TLM_RECORD " + stage + " " + i + " seated=" + (maid.getVehicle() instanceof EntitySit)
                + " before=" + count + " snapshot=" + old.getWinCount("Gomoku") + " live=" + manager.getGomokuWinCount()
                + " other=" + manager.getWinCounts().getInt("Other") + " rank=" + MaidGomokuAI.getRank(maid)
                + " flag=" + (manager.isWin() ? 1 : manager.isLost() ? 2 : 0) + " points=" + maid.getFavorability());
        if (stage.equals("reload")) {
            manager.markStatue(i != 2);
            maid.stopRiding();
        }
    }
}
