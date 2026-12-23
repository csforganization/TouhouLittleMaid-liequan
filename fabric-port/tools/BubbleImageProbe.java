package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.EmojiChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;

/** A longer server deadline keeps one tracked, serialized bubble alive over multiple pack reloads. */
public final class BubbleImageProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_bubble_image").requires(src -> src.getEntity() == null)
                        .executes(ctx -> {
                            for (var entity : ctx.getSource().getLevel().getAllEntities()) {
                                if (!(entity instanceof EntityMaid maid)) continue;
                                var manager = maid.getChatBubbleManager();
                                var data = manager.getChatBubbleDataCollection();
                                if (data.isEmpty()) {
                                    long key = manager.addChatBubble(new EmojiChatBubbleData(EmojiChatBubbleData.TYPE_2) {
                                        @Override
                                        public int existTick() { return 6000; }
                                    });
                                    System.out.println("TLM_IMAGE added=" + key + " id=" + maid.getId());
                                } else {
                                    manager.removeChatBubble(data.keySet().firstLong());
                                    System.out.println("TLM_IMAGE remaining=" + data.size());
                                }
                                return 1;
                            }
                            return 0;
                        })));
    }
}
