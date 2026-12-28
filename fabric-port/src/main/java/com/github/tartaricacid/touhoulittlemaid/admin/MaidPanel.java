package com.github.tartaricacid.touhoulittlemaid.admin;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.dialog.*;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.ItemBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;

import java.util.*;
import java.util.function.Consumer;

/** 原版对话框只带一次性页码与按钮编号。目标、预期值和确认步骤全部保留在服务端。 */
public final class MaidPanel {
    private record Pending(String token, long expires, boolean admin, List<Consumer<ServerPlayer>> actions) {}
    private static final Map<ServerPlayer, Pending> PAGES = new WeakHashMap<>();
    private final String token = UUID.randomUUID().toString();
    private final List<DialogBody> body = new ArrayList<>();
    private final List<ActionButton> buttons = new ArrayList<>();
    private final List<Consumer<ServerPlayer>> actions = new ArrayList<>();
    private final Component title;
    private final boolean admin;

    public MaidPanel(Component title, boolean admin) {
        this.title = title;
        this.admin = admin;
    }

    public static MutableComponent text(String key, Object... args) {
        return Component.translatable("panel.touhou_little_maid." + key, args);
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("tlm_ui")
                .then(Commands.argument("page", StringArgumentType.word())
                        .then(Commands.argument("button", IntegerArgumentType.integer(0)).executes(context -> {
                            var source = context.getSource();
                            var player = source.getPlayerOrException();
                            var page = PAGES.get(player);
                            var button = IntegerArgumentType.getInteger(context, "button");
                            if (page == null || !page.token.equals(StringArgumentType.getString(context, "page"))
                                    || button >= page.actions.size()) return 0;
                            PAGES.remove(player);
                            if (page.expires < player.level().getGameTime()
                                    || (page.admin && !Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(source))) {
                                player.sendSystemMessage(text("expired"));
                                return 0;
                            }
                            page.actions.get(button).accept(player);
                            return 1;
                        }))));
    }

    public MaidPanel message(Component message) {
        body.add(new PlainMessage(message, 310));
        return this;
    }

    public MaidPanel item(ItemStack stack, Component message) {
        // 只发图标、名称和数量。嵌套库存、模型与其他自定义组件不会进入对话框数据包。
        body.add(new ItemBody(new ItemStackTemplate(stack.getItem()), Optional.of(new PlainMessage(message, 260)),
                false, true, 24, 24));
        return this;
    }

    public MaidPanel button(Component label, Consumer<ServerPlayer> action) {
        String command = "/tlm_ui " + token + " " + actions.size();
        buttons.add(new ActionButton(new CommonButtonData(label, 150),
                Optional.of(new StaticAction(new ClickEvent.RunCommand(command)))));
        actions.add(action);
        return this;
    }

    public void show(ServerPlayer player) {
        var common = new CommonDialogData(title, Optional.empty(), true, false, DialogAction.CLOSE,
                List.copyOf(body), List.of());
        var close = new ActionButton(new CommonButtonData(Component.translatable("gui.done"), 150), Optional.empty());
        var dialog = new MultiActionDialog(common, List.copyOf(buttons), Optional.of(close), 2);
        PAGES.put(player, new Pending(token, player.level().getGameTime() + 2400, admin, List.copyOf(actions)));
        player.openDialog(Holder.direct(dialog));
    }
}
