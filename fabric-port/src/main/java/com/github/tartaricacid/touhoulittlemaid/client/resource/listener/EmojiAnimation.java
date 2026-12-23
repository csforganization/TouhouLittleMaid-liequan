package com.github.tartaricacid.touhoulittlemaid.client.resource.listener;

import com.github.tartaricacid.touhoulittlemaid.api.client.decoder.GifDecoder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteOrder;
import java.util.Arrays;

/** 后台只解码到堆内存。每个资源按需注册一张纹理，气泡不可见时不上传。 */
final class EmojiAnimation {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PIXELS = 4 * 1024 * 1024;
    private final int width;
    private final int height;
    private final int[][] frames;
    private final int[] ends;
    private DynamicTexture texture;
    private int start;
    private int displayed = -1;

    static EmojiAnimation decode(InputStream input, int budget) throws IOException {
        byte[] bytes = input.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) {
            throw new IOException("GIF exceeds input limit");
        }
        GifDecoder decoder = new GifDecoder() {
            @Override
            protected void decodeImageData() {
                // 在分配子图像素和完整画布之前同时检查两者。
                if (width <= 0 || height <= 0 || width > 1024 || height > 1024
                        || ix < 0 || iy < 0 || iw <= 0 || ih <= 0 || ix + iw > width || iy + ih > height
                        || frameCount >= 256 || (long) width * height * (frameCount + 1) > Math.min(MAX_PIXELS, budget)) {
                    throw new IllegalArgumentException("Invalid GIF frame or pixel budget exceeded");
                }
                super.decodeImageData();
            }
        };
        if (decoder.read(new ByteArrayInputStream(bytes)) != GifDecoder.STATUS_OK || decoder.getFrameCount() == 0) {
            throw new IOException("Invalid GIF");
        }
        return new EmojiAnimation(decoder);
    }

    private EmojiAnimation(GifDecoder decoder) {
        width = decoder.getFrameSize().width;
        height = decoder.getFrameSize().height;
        frames = new int[decoder.getFrameCount()][];
        ends = new int[frames.length];
        int ticks = 0;
        for (int i = 0; i < frames.length; i++) {
            int[] pixels = decoder.getFrame(i).getRGB(0, 0, width, height, null, 0, width);
            Arrays.setAll(pixels, pixel -> ARGB.toABGR(pixels[pixel]));
            frames[i] = pixels;
            ticks += Math.max(1, decoder.getDelay(i) / 50);
            ends[i] = ticks;
        }
    }

    int pixelCount() {
        return width * height * frames.length;
    }

    void show(Identifier id, int tick) {
        if (texture == null) {
            texture = new DynamicTexture(id::toString, width, height, false);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            start = tick;
        }
        int time = Math.floorMod(tick - start, ends[ends.length - 1]);
        int frame = 0;
        while (time >= ends[frame]) {
            frame++;
        }
        if (frame != displayed) {
            texture.getPixels().getPixelBytes().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(frames[frame]);
            texture.upload();
            displayed = frame;
        }
    }

    void release(Identifier id) {
        if (texture != null) {
            Minecraft.getInstance().getTextureManager().release(id);
        }
    }
}
