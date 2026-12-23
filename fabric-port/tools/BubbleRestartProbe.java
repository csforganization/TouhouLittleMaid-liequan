package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.chatbubble.IChatBubbleRenderer;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleDataCollection;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleRegister;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.IChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.EmojiChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.ImageChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.ProgressChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.TextChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

import java.util.StringJoiner;
import java.util.UUID;
import java.util.stream.Collectors;

/** Server-only test extension. The read command never re-seeds a loaded maid. */
public final class BubbleRestartProbe implements ILittleMaid {
    private static final Identifier MARKER = Identifier.fromNamespaceAndPath("tlm_test_probe", "marker");

    private record Marker(Identifier value) implements IChatBubbleData {
        public int existTick() { return 2400; }
        public Identifier id() { return MARKER; }
        public IChatBubbleRenderer getRenderer(IChatBubbleRenderer.Position position) {
            throw new UnsupportedOperationException("Server-only test marker");
        }
    }

    @Override
    public void registerChatBubble(ChatBubbleRegister register) {
        register.register(MARKER, new IChatBubbleData.ChatSerializer() {
            public IChatBubbleData readFromBuff(FriendlyByteBuf buf) { return new Marker(buf.readIdentifier()); }
            public void writeToBuff(FriendlyByteBuf buf, IChatBubbleData value) { buf.writeIdentifier(((Marker) value).value()); }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (boolean seed : new boolean[]{true, false}) {
                dispatcher.register(Commands.literal(seed ? "tlm_test_seed_bubbles" : "tlm_test_read_bubbles")
                        .requires(src -> src.getEntity() == null).executes(ctx -> inspect(ctx.getSource().getLevel(), seed)));
            }
        });
    }

    private static void seed(EntityMaid maid, int id) {
        var ai = maid.getAiChatManager();
        var manager = maid.getChatBubbleManager();
        if (!manager.getChatBubbleDataCollection().isEmpty() || !ai.getHistory().isEmpty()
                || !maid.getConfigManager().isChatBubbleShow()) throw new IllegalStateException("Not a fresh maid");
        ai.addUserHistory("ask" + id);
        ai.addAssistantHistory("reply" + id);
        ai.setCompressedSummary("summary" + id);
        ai.setLastChatTokenUsage(id - 6100);
        if (id == 6201) {
            maid.getConfigManager().setChatBubbleShow(false);
            manager.addChatBubble(new Marker(Identifier.fromNamespaceAndPath("tlm_test_probe", "tlm_volatile_extension")));
            manager.addThinkingText("tlm_volatile_wait");
            return;
        }
        var bg = IChatBubbleData.TYPE_2;
        manager.addChatBubble(TextChatBubbleData.create(2400, Component.literal("tlm_volatile_text"), bg, 2));
        manager.addChatBubble(ImageChatBubbleData.create(2400, bg, IChatBubbleData.TYPE_1, 11, 12, 3, 4, 64, 32, 1));
        manager.addThinkingText("tlm_volatile_wait", Component.literal("tlm_volatile_detail"));
        manager.addChatBubble(ProgressChatBubbleData.create(2400, bg, 3, Component.literal("tlm_volatile_bar"),
                0xff112233, 0xff334455, 0.375, true));
        manager.addChatBubble(EmojiChatBubbleData.create());
    }

    private static String entries(ChatBubbleDataCollection data) {
        var result = new StringJoiner(",", "[", "]");
        for (long key : data.keySet()) result.add(data.get(key).id() + "@" + key);
        return result.toString();
    }

    private static int checkSnapshot(EntityMaid maid, ChatBubbleDataCollection live) {
        var values = maid.getEntityData().getNonDefaultValues();
        if (values == null) return -1;
        for (var item : values) {
            if (item.id() != EntityMaid.getChatBubbleKey().id()) continue;
            var snapshot = (ChatBubbleDataCollection) item.value();
            var codec = ChatBubbleRegister.INSTANCE.codec();
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), maid.registryAccess());
            try {
                codec.encode(buf, snapshot);
                var bytes = ByteBufUtil.getBytes(buf);
                var decoded = codec.decode(buf);
                if (buf.isReadable() || !entries(decoded).equals(entries(live))) {
                    throw new IllegalStateException("Bad snapshot keys or trailing bytes");
                }
                for (long key : live.keySet()) {
                    if (live.get(key) instanceof Marker marker && !marker.equals(decoded.get(key))) {
                        throw new IllegalStateException("Changed extension payload");
                    }
                }
                buf.clear();
                codec.encode(buf, decoded);
                if (!java.util.Arrays.equals(bytes, ByteBufUtil.getBytes(buf))) {
                    throw new IllegalStateException("Changed wire payload");
                }
                return decoded.size();
            } finally {
                buf.release();
            }
        }
        return -1;
    }

    private static int inspect(ServerLevel level, boolean initialize) {
        for (int id : new int[]{6200, 6201}) {
            var maid = (EntityMaid) level.getEntity(new UUID(0, id));
            if (maid == null) throw new IllegalStateException("Missing maid " + id);
            if (initialize) seed(maid, id);
            var data = maid.getChatBubbleManager().getChatBubbleDataCollection();
            var ai = maid.getAiChatManager();
            var messages = ai.getHistory().getDeque().stream().map(m -> m.role().getId() + ":" + m.message())
                    .collect(Collectors.joining(","));
            int snapshot = checkSnapshot(maid, data);
            System.out.println("TLM_RESTART " + maid.getUUID() + " show=" + maid.getConfigManager().isChatBubbleShow()
                    + " memory=" + messages + "/" + ai.getCompressedSummary() + "/" + ai.getLastChatTokenUsage()
                    + " snapshot=" + snapshot + " now=" + System.currentTimeMillis() + " entries=" + entries(data));
        }
        return 1;
    }
}
