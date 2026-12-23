package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.EntityMaidRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.chatbubble.EntityGraphics;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.chatbubble.IChatBubbleRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.chatbubble.implement.TextChatBubbleRenderer;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleRegister;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.IChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.commands.Commands;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

import java.nio.file.Files;
import java.util.List;
import java.util.UUID;

/** A single disposable extension on both sides. Only the client entrypoint observes rendering. */
public final class BubbleViewProbe implements ILittleMaid {
    private static final Identifier TYPE = id("view");
    private static final List<Identifier> VALUES = List.of(id("amber-1"), id("jade-2"));

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("tlm_test_probe", path);
    }

    private record Marker(Identifier value, boolean decoded) implements IChatBubbleData {
        public int existTick() { return 400; }
        public Identifier id() { return TYPE; }
        public IChatBubbleRenderer getRenderer(IChatBubbleRenderer.Position position) {
            return Client.renderer(this, position);
        }
    }

    @Override
    public void registerChatBubble(ChatBubbleRegister register) {
        register.register(TYPE, new IChatBubbleData.ChatSerializer() {
            public IChatBubbleData readFromBuff(FriendlyByteBuf buf) { return new Marker(buf.readIdentifier(), true); }
            public void writeToBuff(FriendlyByteBuf buf, IChatBubbleData data) { buf.writeIdentifier(((Marker) data).value()); }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String action : List.of("read", "seed", "swap", "both")) {
                dispatcher.register(Commands.literal("tlm_test_view_" + action).requires(src -> src.getEntity() == null)
                        .executes(ctx -> inspect(ctx.getSource().getLevel(), action)));
            }
        });
    }

    private static String sample(EntityMaid maid, int index, boolean client) {
        var data = maid.getChatBubbleManager().getChatBubbleDataCollection();
        String show = maid.getConfigManager().isChatBubbleShow() ? "1" : "0";
        if (data.isEmpty()) return show + ":-";
        if (data.size() != 1 || !(data.getFirst() instanceof Marker marker) || marker.decoded() != client
                || !VALUES.get(index).equals(marker.value()) || !marker.id().equals(TYPE)) {
            throw new AssertionError("Wrong extension payload for " + maid.getUUID() + ": " + data);
        }
        return show + ":" + marker.value().getPath() + "@" + data.keySet().firstLong();
    }

    private static int inspect(ServerLevel level, String action) {
        var result = new StringBuilder("TLM_VIEW " + action);
        for (int i = 0; i < 2; i++) {
            var maid = (EntityMaid) level.getEntity(new UUID(0, 6401 + i));
            if (maid == null || !maid.isNoAi()) throw new IllegalStateException("Missing fixture " + i);
            if (!action.equals("read")) {
                boolean show = action.equals("both") || (action.equals("seed") == (i == 0));
                maid.getConfigManager().setChatBubbleShow(show);
                if (action.equals("seed")) maid.getChatBubbleManager().addChatBubble(new Marker(VALUES.get(i), false));
            }
            result.append(' ').append(sample(maid, i, false));
        }
        System.out.println(result + " now=" + System.currentTimeMillis());
        return 1;
    }

    public static final class Client implements ClientModInitializer {
        private static final int[] DRAWS = new int[2];
        private static final List<String> STAGES = List.of("before", "seed", "swap", "both", "local-off", "restored",
                "away", "returned", "expired");
        private int stage, stable;
        private volatile boolean saving;

        private static IChatBubbleRenderer renderer(Marker marker, IChatBubbleRenderer.Position position) {
            if (!marker.decoded() || position != IChatBubbleRenderer.Position.CENTER) throw new AssertionError(marker);
            return new TextChatBubbleRenderer(Component.literal(marker.value().getPath()), IChatBubbleData.TYPE_2, position) {
                @Override
                public void render(EntityMaidRenderer renderer, EntityGraphics graphics) {
                    if (graphics.getRenderState().chatBubble.getFirst() != marker) throw new AssertionError("Wrong state");
                    super.render(renderer, graphics);
                    DRAWS[VALUES.indexOf(marker.value())]++;
                }
            };
        }

        @Override
        public void onInitializeClient() {
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
            System.out.println("TLM_TEST ready");
        }

        private void tick(Minecraft mc) {
            if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) {
                mc.stop();
                return;
            }
            if (saving || stage >= STAGES.size() || mc.level == null || mc.player == null
                    || mc.gui.screen() != null || mc.gui.overlay() != null) return;
            String name = STAGES.get(stage);
            var first = mc.level.getEntity(new UUID(0, 6401));
            var second = mc.level.getEntity(new UUID(0, 6402));
            if (name.equals("away")) {
                if (first == null && second == null && mc.player.getX() > 200) {
                    System.out.println("TLM_VIEW away absent=2");
                    stage++;
                }
                return;
            }
            if (mc.player.distanceToSqr(8.5, 80, 14.5) > 0.25
                    || !(first instanceof EntityMaid a) || !(second instanceof EntityMaid b)) return;
            boolean empty = name.equals("before") || name.equals("expired");
            if (a.getChatBubbleManager().getChatBubbleDataCollection().isEmpty() != empty
                    || b.getChatBubbleManager().getChatBubbleDataCollection().isEmpty() != empty
                    || a.getConfigManager().isChatBubbleShow() == name.equals("swap")
                    || b.getConfigManager().isChatBubbleShow() == name.equals("seed")) {
                stable = 0;
                return;
            }
            var global = MaidConfig.GLOBAL_MAID_SHOW_CHAT_BUBBLE;
            if (stable == 0 && (name.equals("local-off") || name.equals("restored"))) global.set(name.equals("restored"));
            if (++stable == 5) {
                mc.gui.toastManager().clear();
                mc.gui.hud.getChat().clearMessages(false);
                DRAWS[0] = DRAWS[1] = 0;
            }
            if (stable < 15) return;
            String result = "TLM_VIEW " + name + " " + sample(a, 0, true) + " " + sample(b, 1, true)
                    + " now=" + System.currentTimeMillis() + " global=" + global.get() + " draws=" + DRAWS[0] + "," + DRAWS[1];
            stage++;
            stable = 0;
            saving = true;
            Screenshot.grab(mc.gameDirectory, name + ".png", mc.gameRenderer.mainRenderTarget(), 1, ignored -> {
                System.out.println(result);
                saving = false;
            });
        }
    }
}
