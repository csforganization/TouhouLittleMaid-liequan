package dev.liequan.smoke;

import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.dialog.MultiButtonDialogScreen;
import net.minecraft.client.input.MouseButtonInfo;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.ChatClientInfo;
import com.github.tartaricacid.touhoulittlemaid.api.event.client.MaidPackLoaderEvent;
import com.github.tartaricacid.touhoulittlemaid.client.resource.listener.CustomPackReloadListener;
import com.github.tartaricacid.touhoulittlemaid.client.resource.loader.CustomPackLoader;
import com.github.tartaricacid.touhoulittlemaid.client.resource.loader.LanguageLoader;
import com.github.tartaricacid.touhoulittlemaid.client.sound.CustomSoundLoader;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.github.tartaricacid.touhoulittlemaid.network.message.SendUserChatPackage;
import com.mojang.brigadier.tree.CommandNode;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** Observe the actual server command tree, messages, local reload and main-hand interactions. */
class AdminProbe implements SessionProbe.Scenario {
    private static int loads;
    private String pending;
    private String lastCounters;
    private long nextCommandTick;

    static {
        MaidPackLoaderEvent.LEGACY.register(event -> {
            if (event.getInfo().getModelId().toString().equals("test-zip:test") && event.getModel() != null) loads++;
        });
    }

    private static void collect(ContainerEventHandler widget, java.util.List<Button> buttons) {
        for (var child : widget.children()) {
            if (child instanceof Button button) buttons.add(button);
            if (child instanceof ContainerEventHandler panel) collect(panel, buttons);
        }
    }

    void request(String command) {
        if (pending != null) throw new AssertionError("Unfinished: " + pending);
        pending = command;
    }

    @Override
    public void message(Component message) {
        if (message.getContents() instanceof TranslatableContents text) {
            System.out.println("TLM_ADMIN key=" + text.getKey());
            if (text.getKey().contains(".touhou_little_maid.")) {
                var args = Arrays.stream(text.getArgs()).map(arg -> arg instanceof Component c ? c.getString() : String.valueOf(arg))
                        .collect(Collectors.joining("|"));
                System.out.println("TLM_CMD " + text.getKey() + " args=" + args + " text=" + message.getString());
            }
        }
        message.getSiblings().forEach(this::message);
    }

    private static void checkTree(CommandNode<?> tlm) {
        if (!tlm.getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet())
                .equals(Set.of("pack", "power", "maid_num", "debug", "ai_chat", "maid", "backup", "admin")) ||
                tlm.getChild("pack").getChild("reload").getCommand() == null ||
                !tlm.getChild("debug").getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet())
                        .equals(Set.of("enable", "spawn_maid", "set_farm", "steal_edible"))) {
            throw new AssertionError("Wrong command tree");
        }
        for (String name : Set.of("power", "maid_num", "ai_chat")) {
            var branch = name.equals("ai_chat") ? tlm.getChild(name).getChild("tokens") : tlm.getChild(name);
            var write = branch.getChild("handle").getChild("targets");
            if (branch.getChild("get").getChild("targets").getCommand() == null || write.getCommand() != null ||
                    write.getChild("count").getCommand() == null) {
                throw new AssertionError("Unexpected read/write command endpoints: " + name);
            }
        }
    }

    @Override
    public void tick(Minecraft mc) {
        if (pending == null || mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (pending.startsWith("PANEL ") || pending.startsWith("AWAIT ")) {
            var screen = mc.gui.screen();
            if (!(screen instanceof MultiButtonDialogScreen) && !(screen instanceof com.github.tartaricacid.touhoulittlemaid.client.gui.admin.MaidBrowserScreen)) return;
            var buttons = new java.util.ArrayList<Button>();
            collect(screen, buttons);
            var labels = buttons.stream().map(b -> b.getMessage().getString()).toList();
            String target = pending.substring(6);
            var selected = buttons.stream().filter(b -> b.visible && b.active && b.getMessage().getString().startsWith(target)).findFirst();
            if (selected.isEmpty()) return;
            if (pending.startsWith("PANEL ") && screen instanceof MultiButtonDialogScreen) {
                // Each vanilla dialog button sends a command. Match the connection's normal command pacing
                // so deop exercises the permission check, including after a long sequence of edits.
                long now = mc.level.getGameTime();
                if (now < nextCommandTick) return;
                nextCommandTick = now + 21;
            }
            System.out.println("TLM_PANEL buttons " + labels);
            if (pending.startsWith("PANEL ")) selected.get().onPress(new MouseButtonInfo(0, 0));
            System.out.println("TLM_ADMIN done " + pending);
            pending = null;
            return;
        }
        if (mc.gui.screen() != null) return;
        var player = mc.player;
        if (pending.startsWith("tlm ")) {
            // Vanilla counts commands on this connection even before deop. Pace the whole session.
            long now = mc.level.getGameTime();
            if (now < nextCommandTick) return;
            nextCommandTick = now + 21;
            player.connection.sendCommand(pending);
        } else if (pending.startsWith("TREE ")) {
            var root = player.connection.getCommands().getRoot();
            if (root.getChild("help") == null) return;
            var tlm = root.getChild("tlm");
            if ((tlm != null) != pending.equals("TREE op")) return;
            if (tlm != null) checkTree(tlm);
        } else if (pending.startsWith("COUNTERS ")) {
            var target = (AttachmentTarget) player;
            var power = target.getAttached(InitDataAttachment.POWER_NUM);
            var count = target.getAttached(InitDataAttachment.MAID_NUM);
            var tokens = target.getAttached(InitDataAttachment.CHAT_TOKENS);
            if (power == null || count == null || tokens == null) return;
            String values = power.get() + " " + count.get() + " " + tokens.get();
            if (!values.equals(lastCounters)) {
                System.out.println("TLM_CMD counters " + player.getScoreboardName() + " " + values);
                lastCounters = values;
            }
            if (!pending.equals("COUNTERS " + values)) return;
            lastCounters = null;
        } else if (pending.startsWith("LLM ")) {
            String[] fields = pending.split(" ");
            int id = Integer.parseInt(fields[1]);
            if (!(mc.level.getEntity(id) instanceof EntityMaid maid)) return;
            ClientPlayNetworking.send(new SendUserChatPackage(id, fields[2], ChatClientInfo.fromMaid(maid)));
            if (fields[2].equals("denied")) player.connection.sendCommand("list");
        } else if (pending.startsWith("TOKENS ")) {
            var tokens = ((AttachmentTarget) player).getAttached(InitDataAttachment.CHAT_TOKENS);
            if (tokens == null || !pending.equals("TOKENS " + tokens.get())) return;
        } else if (pending.equals("RELOAD") || pending.equals("LOCAL")) {
            if (pending.equals("RELOAD")) {
                loads = 0;
                CustomPackReloadListener.asyncReload();
            }
            var models = CustomPackLoader.MAID_MODELS;
            var lang = LanguageLoader.getLanguages("en_us");
            var sounds = CustomSoundLoader.getSoundCache("test-zip");
            var empty = CustomSoundLoader.getSoundCache("test.zip");
            boolean decoded = false;
            if (sounds != null && empty != null) {
                var idle = sounds.buffers().get(InitSounds.MAID_IDLE.location());
                decoded = idle != null && idle.size() == 1 && idle.getFirst().byteBuffer().remaining() > 0
                        && idle.equals(sounds.buffers().get(InitSounds.MAID_FARM.location()))
                        && empty.buffers().values().stream().allMatch(list -> list.isEmpty());
            }
            System.out.println("TLM_ADMIN local=" + models.getInfo("test-zip:test").map(i -> i.getName()).orElse("-")
                    + " model=" + models.getModel("test-zip:test").isPresent() + " loads=" + loads
                    + " lang=" + (lang == null ? "-" : lang.getOrDefault("tlm.admin.zip", "-")) + " audio=" + decoded);
        } else if (pending.equals("STICK") || pending.equals("SHIFT")) {
            if (!player.getMainHandItem().is(Items.DEBUG_STICK)) return;
            var maids = mc.level.getEntitiesOfClass(EntityMaid.class, player.getBoundingBox().inflate(3), m -> m.isOwnedBy(player));
            if (maids.size() != 1) return;
            boolean shift = pending.equals("SHIFT");
            mc.options.keyShift.setDown(shift);
            if (player.isSecondaryUseActive() != shift) return;
            var maid = maids.getFirst();
            mc.gameMode.interact(player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            mc.options.keyShift.setDown(false);
        } else {
            throw new AssertionError("Unexpected admin action: " + pending);
        }
        System.out.println("TLM_ADMIN done " + pending);
        pending = null;
    }
}
