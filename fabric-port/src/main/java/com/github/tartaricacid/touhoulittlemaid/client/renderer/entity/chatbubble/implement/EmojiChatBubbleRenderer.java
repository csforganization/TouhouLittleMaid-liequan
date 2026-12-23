package com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.chatbubble.implement;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.EntityMaidRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.chatbubble.EntityGraphics;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.chatbubble.IChatBubbleRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.resource.listener.EmojiReloadListener;
import net.minecraft.resources.Identifier;

public class EmojiChatBubbleRenderer implements IChatBubbleRenderer {
    private final Identifier bg;
    private EmojiReloadListener.EmojiResource emoji;

    public EmojiChatBubbleRenderer(Identifier bg) {
        this.bg = bg;
    }

    private void refresh() {
        // 气泡可能跨越资源重载。保留同名选择，移除的表情才重选。
        if (emoji == null || !emoji.available()) {
            emoji = EmojiReloadListener.getRandomEmojis().orElse(null);
        }
    }

    @Override
    public int getHeight() {
        refresh();
        return emoji == null ? 24 : emoji.height();
    }

    @Override
    public int getWidth() {
        refresh();
        return emoji == null ? 24 : emoji.width();
    }

    @Override
    public void render(EntityMaidRenderer renderer, EntityGraphics graphics) {
        refresh();
        if (emoji != null) {
            emoji.prepareTexture();
            graphics.blit(emoji.location(), 0, 0, 0, 0, emoji.width(), emoji.height(), emoji.width(), emoji.height());
        }
    }

    @Override
    public Identifier getBackgroundTexture() {
        return this.bg;
    }
}
