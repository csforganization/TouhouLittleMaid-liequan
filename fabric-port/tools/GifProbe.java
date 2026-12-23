package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.resource.listener.EmojiReloadListener;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.EmojiChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

/** Select a real resource pack, then observe the last rendered frame without forcing an upload. */
final class GifProbe {
    private static final Identifier GIF = Identifier.fromNamespaceAndPath("bubbletest", "textures/chat_bubble/maid_emoji/face-32x24.gif");
    private CompletableFuture<Void> reload;
    private DynamicTexture observed;
    private GpuTexture gpu;
    private boolean capturing;
    private volatile boolean saved;

    boolean sample(Minecraft mc, String[] args) {
        if (args[0].equals("EMOJI_PACK")) {
            if (reload == null) {
                var repository = mc.getResourcePackRepository();
                repository.reload();
                var ids = new ArrayList<>(repository.getSelectedIds());
                ids.removeIf(id -> id.startsWith("file/bubble-"));
                if (!args[1].equals("off")) {
                    var id = "file/bubble-" + args[1];
                    if (!repository.getAvailableIds().contains(id)) throw new AssertionError(repository.getAvailableIds());
                    ids.add(id);
                }
                repository.setSelected(ids);
                reload = mc.reloadResourcePacks();
            }
            if (!reload.isDone()) return false;
            reload.join();
            reload = null;
            if (observed != null && (!observed.getPixels().isClosed() || !gpu.isClosed())) {
                throw new AssertionError("Old native image or GPU texture survived reload");
            }
            var entry = EmojiReloadListener.getRandomEmojis().orElseThrow();
            System.out.println("TLM_GIF pack " + args[1] + " old=" + (observed == null ? "none" : "closed")
                    + " resource=" + entry.location() + " size=" + entry.width() + "x" + entry.height());
            observed = null;
            gpu = null;
            return true;
        }
        if (capturing) {
            if (!saved) return false;
            capturing = saved = false;
            return true;
        }
        var maids = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(12));
        if (maids.size() != 1) return false;
        var data = maids.getFirst().getChatBubbleManager().getChatBubbleDataCollection();
        if (data.size() != 1 || !(data.getFirst() instanceof EmojiChatBubbleData)) return false;
        String pixel = "png";
        if (!args[2].equals("png")) {
            var texture = mc.getTextureManager().getTexture(GIF);
            if (texture instanceof DynamicTexture dynamic) {
                var image = dynamic.getPixels();
                if (image.isClosed() || dynamic.getTexture().isClosed() || image.getWidth() != 16 || image.getHeight() != 12) {
                    throw new AssertionError("GIF canvas");
                }
                if (observed != null && (observed != dynamic || gpu != dynamic.getTexture())) throw new AssertionError("Recreated texture per frame");
                observed = dynamic;
                gpu = dynamic.getTexture();
                pixel = Integer.toHexString(image.getPixel(1, 1));
            } else {
                pixel = texture.getClass().getSimpleName();
            }
        }
        if (!args[2].equals(pixel)) return false;
        System.out.println("TLM_GIF frame " + args[1] + " color=" + pixel + " key=" + data.keySet().firstLong()
                + " texture=" + System.identityHashCode(observed) + " tick=" + mc.gui.hud.getGuiTicks());
        capturing = true;
        Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1, ignored -> saved = true);
        return false;
    }
}
