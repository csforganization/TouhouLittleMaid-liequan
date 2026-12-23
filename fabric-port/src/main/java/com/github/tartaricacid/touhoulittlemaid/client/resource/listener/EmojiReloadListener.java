package com.github.tartaricacid.touhoulittlemaid.client.resource.listener;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.google.common.collect.ImmutableMap;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.util.profiling.ProfilerFiller;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.regex.Pattern;

public class EmojiReloadListener extends SimplePreparableReloadListener<EmojiReloadListener.Catalog> {
    private static Catalog current = new Catalog(ImmutableMap.of(), Map.of());
    private static final String EMOJI_PATH = "textures/chat_bubble/maid_emoji";
    private static final Random RANDOM = new Random();
    private static final int MIN_SIZE = 8;
    private static final int MAX_SIZE = 256;

    record Catalog(ImmutableMap<Identifier, EmojiResource> entries, Map<Identifier, EmojiAnimation> animations) {}

    @Override
    protected Catalog prepare(ResourceManager manager, ProfilerFiller profiler) {
        var entries = ImmutableMap.<Identifier, EmojiResource>builder();
        Map<Identifier, EmojiAnimation> animations = new HashMap<>();
        int remainingPixels = 16 * 1024 * 1024;
        for (var entry : manager.listResources(EMOJI_PATH, EmojiReloadListener::filterEmojiResource).entrySet()) {
            Identifier id = entry.getKey();
            EmojiResource emoji = EmojiResource.parse(id);
            if (emoji.isGif()) {
                try (var input = entry.getValue().open()) {
                    EmojiAnimation animation = EmojiAnimation.decode(input, remainingPixels);
                    remainingPixels -= animation.pixelCount();
                    animations.put(id, animation);
                } catch (IOException | RuntimeException e) {
                    TouhouLittleMaid.LOGGER.warn("Skipping GIF emoji {}: {}", id, e.toString());
                    continue;
                }
            }
            entries.put(id, emoji);
        }
        return new Catalog(entries.build(), animations);
    }

    @Override
    protected void apply(Catalog catalog, ResourceManager manager, ProfilerFiller profiler) {
        current.animations.forEach((id, animation) -> animation.release(id));
        current = catalog;
    }

    public static boolean filterEmojiResource(Identifier res) {
        String path = res.getPath();
        return path.endsWith(".png") || path.endsWith(".gif");
    }

    public static Optional<EmojiResource> getRandomEmojis() {
        if (current.entries.isEmpty()) {
            return Optional.empty();
        }
        int index = RANDOM.nextInt(current.entries.size());
        return Optional.of(current.entries.values().asList().get(index));
    }

    public record EmojiResource(Identifier location, Format format, int width, int height) {
        private static final Pattern SIZE_PATTERN = Pattern.compile("^.*?-(\\d+)x(\\d+)\\.(png|gif)$");

        public static EmojiResource parse(Identifier res) {
            String path = res.getPath();
            var matcher = SIZE_PATTERN.matcher(path);
            Format format = path.endsWith(".gif") ? Format.GIF : Format.PNG;

            if (matcher.matches()) {
                return new EmojiResource(res, format, size(matcher.group(1)), size(matcher.group(2)));
            } else {
                // 默认大小 24x24
                return new EmojiResource(res, format, 24, 24);
            }
        }

        public boolean isGif() {
            return this.format == Format.GIF;
        }

        private static int size(String digits) {
            try {
                return Mth.clamp(Integer.parseInt(digits), MIN_SIZE, MAX_SIZE);
            } catch (NumberFormatException tooLarge) {
                return MAX_SIZE;
            }
        }

        public boolean available() {
            return current.entries.containsKey(location);
        }

        public void prepareTexture() {
            EmojiAnimation animation = current.animations.get(location);
            if (animation != null) {
                animation.show(location, Minecraft.getInstance().gui.hud.getGuiTicks());
            }
        }
    }

    enum Format {
        PNG,
        GIF
    }
}
