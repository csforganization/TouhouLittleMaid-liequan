package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEditorAccess;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

/** Observe the server's own decision without submitting an edit. */
public final class EditorProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_editor_view").requires(src -> src.getEntity() == null)
                        .executes(ctx -> {
                            var list = ctx.getSource().getServer().getPlayerList();
                            System.out.println("TLM_EDITOR " + current(list.getPlayerByName("TlmTest")) + " "
                                    + current(list.getPlayerByName("TlmGuest")));
                            return 1;
                        })));
    }

    private static String current(ServerPlayer player) {
        if (player == null) return "missing";
        boolean lamp = BlockEditorAccess.current(player, new BlockPos(8, 81, 8)) != null;
        boolean switcher = BlockEditorAccess.current(player, new BlockPos(15, 80, 8)) != null;
        if (lamp && switcher) return "both";
        return lamp ? "lamp" : switcher ? "switcher" : "none";
    }
}
