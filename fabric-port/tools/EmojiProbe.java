package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidDamageEvent;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.datapack.KaomojiData;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleDataCollection;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.IChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.TextChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.gson.GsonBuilder;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Console-only fixtures. Only the in-world observations and stack use a tracked maid. */
public final class EmojiProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            dispatcher.register(Commands.literal("tlm_test_weights").requires(src -> src.getEntity() == null)
                    .executes(ctx -> weights(ctx.getSource().getLevel())));
            dispatcher.register(Commands.literal("tlm_test_faces").requires(src -> src.getEntity() == null)
                    .executes(ctx -> faces(ctx.getSource().getLevel())));
            dispatcher.register(Commands.literal("tlm_test_capacity").requires(src -> src.getEntity() == null)
                    .executes(ctx -> capacity(ctx.getSource().getLevel())));
            dispatcher.register(Commands.literal("tlm_test_pair").requires(src -> src.getEntity() == null)
                    .executes(ctx -> {
                        pairing(ctx.getSource().getLevel(), false);
                        pairing(ctx.getSource().getLevel(), true);
                        return 1;
                    }));
            dispatcher.register(Commands.literal("tlm_test_bubble").requires(src -> src.getEntity() == null)
                    .executes(ctx -> {
                        var maid = tracked(ctx.getSource().getLevel());
                        var data = maid.getChatBubbleManager().getChatBubbleDataCollection();
                        System.out.println("TLM_BUBBLE ticks=" + maid.tickCount + " id=" + maid.getId()
                                + " key=" + (data.isEmpty() ? 0 : data.keySet().firstLong())
                                + " snapshot=" + size(maid.getEntityData().getNonDefaultValues())
                                + " value=" + bubble(maid));
                        return 1;
                    }));
            dispatcher.register(Commands.literal("tlm_test_stack").requires(src -> src.getEntity() == null)
                    .executes(ctx -> {
                        var maid = tracked(ctx.getSource().getLevel());
                        var manager = maid.getChatBubbleManager();
                        var data = manager.getChatBubbleDataCollection();
                        if (!data.isEmpty()) throw new IllegalStateException("Previous bubble still active");
                        var keys = new long[6];
                        for (int i = 0; i < keys.length; i++) {
                            keys[i] = manager.addChatBubble(TextChatBubbleData.type2(Component.literal("Test " + (i + 1))));
                        }
                        System.out.println("TLM_STACK id=" + maid.getId() + " added=" + Arrays.toString(keys)
                                + " retained=" + Arrays.toString(data.keySet().toLongArray())
                                + " snapshot=" + size(maid.getEntityData().getNonDefaultValues()));
                        return 1;
                    }));
        });
    }

    private static EntityMaid tracked(ServerLevel level) {
        for (var entity : level.getAllEntities()) {
            if (entity instanceof EntityMaid maid && maid.entityTags().contains("tlm_test")) return maid;
        }
        throw new IllegalStateException("Missing in-world maid");
    }

    private static int size(List<SynchedEntityData.DataValue<?>> values) {
        if (values != null) {
            for (var entry : values) {
                if (entry.id() == EntityMaid.getChatBubbleKey().id()) {
                    return ((ChatBubbleDataCollection) entry.value()).size();
                }
            }
        }
        return -1; // No field, distinct from a transmitted empty collection.
    }

    private static int capacity(ServerLevel level) {
        var maid = new EntityMaid(level);
        // First five priorities: 0, 9, 8, 8, 8. Only the first may be evicted by priority 0.
        burst(maid, "distinct", 0, 300, 400);
        burst(maid, "same", 0, 300, 300);
        burst(maid, "dense", 8, 300, 300, 300, 300, 300);
        burst(maid, "reject", -1, 100, 300, 400, 500, 600, 300);
        burst(maid, "replace", 0, 100, 300, 400, 500, 600, 700);
        burst(maid, "protected", 0, 100, 300, 400, 500, 600, 300);
        burst(maid, "evicted", 0, 300, 300, 300, 300, 300, 300);
        return 1;
    }

    private static void burst(EntityMaid maid, String name, int lastPriority, int... ticks) {
        var manager = maid.getChatBubbleManager();
        var data = maid.getEntityData();
        var bubbles = new TextChatBubbleData[ticks.length];
        var keys = new long[ticks.length];
        int last = ticks.length - 1;
        int[] priority = {0, 9, 8, 8, 8};
        for (int i = 0; i <= last; i++) {
            bubbles[i] = TextChatBubbleData.create(ticks[i], Component.literal(name + i), IChatBubbleData.TYPE_2,
                    i == last ? lastPriority : priority[i]);
        }
        // Observe only bursts contained in one real millisecond. Never change the clock or inject map keys.
        for (int sample = 0; sample < 64; sample++) {
            manager.getChatBubbleDataCollection().chatBubbles().clear();
            data.packDirty();
            long start = System.currentTimeMillis();
            for (int i = 0; i <= last; i++) keys[i] = manager.addChatBubble(bubbles[i]);
            if (System.currentTimeMillis() != start) continue;
            var snapshot = data.getNonDefaultValues();
            int dirty = size(data.packDirty());
            int count = manager.getChatBubbleDataCollection().size();
            String kept = retained(maid, keys, bubbles);
            manager.removeChatBubble(keys[0]);
            System.out.println("TLM_CAPACITY " + name + " start=" + start + " keys=" + Arrays.toString(keys)
                    + " count=" + count + " dirty=" + dirty + " snapshot=" + size(snapshot)
                    + " kept=" + kept + " after=" + retained(maid, keys, bubbles));
            return;
        }
        System.out.println("TLM_CAPACITY " + name + " no-sample");
    }

    private static String retained(EntityMaid maid, long[] keys, TextChatBubbleData[] bubbles) {
        var bits = new StringBuilder();
        for (int i = 0; i < keys.length; i++) {
            bits.append(maid.getChatBubbleManager().getChatBubble(keys[i]) == bubbles[i] ? '1' : '0');
        }
        return bits.toString();
    }

    // Only drain dirty values on detached maids. The in-world one uses vanilla tracking throughout.
    private static void pairing(ServerLevel level, boolean separate) {
        var maid = new EntityMaid(level);
        var data = maid.getEntityData();
        var manager = maid.getChatBubbleManager();
        if (separate) data.set(EntityMaid.getChatBubbleKey(), ChatBubbleDataCollection.getEmptyCollection(), true);
        data.packDirty();
        int before = size(data.getNonDefaultValues());
        long key = manager.addTextChatBubble("test");
        var saved = data.getNonDefaultValues();
        int active = size(saved);
        int dirty = size(data.packDirty());
        manager.removeChatBubble(key);
        System.out.println("TLM_PAIR separate=" + separate + " before=" + before + " dirty=" + dirty
                + " active=" + active + " removed=" + size(data.packDirty())
                + " empty=" + size(data.getNonDefaultValues()) + " previous=" + size(saved));
    }

    private static String bubble(EntityMaid maid) {
        var data = maid.getChatBubbleManager().getChatBubbleDataCollection();
        if (data.isEmpty()) return "none";
        if (data.size() != 1) throw new IllegalStateException("Unexpected bubble count " + data.size());
        if (!(data.getFirst() instanceof TextChatBubbleData text)) return data.getFirst().id().toString();
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            new TextChatBubbleData.TextChatSerializer().writeToBuff(buf, text);
            return "text:" + buf.readLenientJsonWithCodec(ComponentSerialization.CODEC).getString();
        } finally {
            buf.release();
        }
    }

    private static int weights(ServerLevel level) {
        boolean enabled = MaidConfig.ENABLE_EMOJI.get();
        int image = MaidConfig.IMAGE_EMOJI_WEIGHT.get();
        int text = MaidConfig.KAOMOJI_EMOJI_WEIGHT.get();
        int rate = MaidConfig.EMOJI_CHECK_RATE.get();
        System.out.println("TLM_WEIGHT config=" + enabled + "/" + rate + "/" + image + "/" + text);
        try {
            // Use the real loaded values first; never let a failing legacy draw escape to the server tick.
            draw(level, "loaded", rate);
            MaidConfig.IMAGE_EMOJI_WEIGHT.set(1);
            draw(level, "image", rate);
            MaidConfig.IMAGE_EMOJI_WEIGHT.set(0);
            MaidConfig.KAOMOJI_EMOJI_WEIGHT.set(1);
            draw(level, "text", rate);
            MaidConfig.IMAGE_EMOJI_WEIGHT.set(100);
            MaidConfig.KAOMOJI_EMOJI_WEIGHT.set(100);
            draw(level, "both", rate);
            MaidConfig.ENABLE_EMOJI.set(false);
            draw(level, "off", rate);
        } finally {
            MaidConfig.IMAGE_EMOJI_WEIGHT.set(image);
            MaidConfig.KAOMOJI_EMOJI_WEIGHT.set(text);
            MaidConfig.ENABLE_EMOJI.set(enabled);
        }
        System.out.println("TLM_WEIGHT restored");
        return 1;
    }

    private static void draw(ServerLevel level, String label, int rate) {
        var maid = new EntityMaid(level);
        maid.setUUID(new UUID(1, 0));
        var manager = maid.getChatBubbleManager();
        maid.tickCount = rate - 1;
        manager.tick();
        String before = bubble(maid);
        maid.tickCount++;
        try {
            manager.tick();
        } catch (IllegalArgumentException error) {
            error.printStackTrace(System.out);
            System.out.println("TLM_WEIGHT " + label + " before=" + before + " due=exception");
            return;
        }
        String due = bubble(maid);
        MaidDamageEvent.CALLBACK.invoker().post(new MaidDamageEvent(maid, level.damageSources().generic(), 1));
        System.out.println("TLM_WEIGHT " + label + " before=" + before + " due=" + due + " hurt=" + bubble(maid));
    }

    private static int faces(ServerLevel level) {
        try {
            var field = KaomojiData.class.getDeclaredField("KAOMOJI_MAP");
            field.setAccessible(true);
            System.out.println("TLM_FACES " + new GsonBuilder().serializeNulls().create().toJson(field.get(null)));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        var maid = new EntityMaid(level);
        var manager = maid.getChatBubbleManager();
        try {
            for (int i = 0; i < 32; i++) {
                manager.getChatBubbleDataCollection().chatBubbles().clear();
                KaomojiData.showHurtKaomoji(maid, manager);
                if (!bubble(maid).matches("text:.+")) throw new IllegalStateException("Expected nonempty text");
            }
        } catch (NullPointerException error) {
            error.printStackTrace(System.out);
            System.out.println("TLM_HURT exception");
            return 0;
        }
        System.out.println("TLM_HURT 32");
        return 1;
    }
}
