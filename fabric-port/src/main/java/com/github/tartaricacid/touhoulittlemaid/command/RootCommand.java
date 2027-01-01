package com.github.tartaricacid.touhoulittlemaid.command;

import com.github.tartaricacid.touhoulittlemaid.admin.AdminPanel;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel;
import com.github.tartaricacid.touhoulittlemaid.command.subcommand.*;
import com.github.tartaricacid.touhoulittlemaid.debug.command.MaidDebugCommand;
import com.github.tartaricacid.touhoulittlemaid.util.GameModeUtil;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public final class RootCommand {
    private static final String ROOT_NAME = "tlm";

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(ROOT_NAME)
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
        MaidPanel.register(dispatcher);
        root.then(Commands.literal("admin")
                .requires(source -> GameModeUtil.canEditServerSettings(source.getPlayer()))
                .executes(context -> AdminPanel.open(context.getSource().getPlayerOrException())));
        root.then(PackCommand.get());
        root.then(PowerCommand.get());
        root.then(MaidNumCommand.get());
        root.then(MaidDebugCommand.get());
        root.then(AIChatCommand.get());
        root.then(MaidCommand.get());
        root.then(BackupCommand.get());
        dispatcher.register(root);
    }
}
