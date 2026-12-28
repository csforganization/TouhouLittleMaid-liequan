package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/** The drawn puzzle travels with the item, independent of future data-pack changes. */
public record BoardState(String data, Display display) {
    public static final MapCodec<BoardState> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.string(1, BoardPosition.MAX_LENGTH).fieldOf("data").forGetter(BoardState::data),
            Display.CODEC.fieldOf("display").forGetter(BoardState::display)
    ).apply(instance, BoardState::new));

    // 1.0.24 的物品把 description、author 平铺在 data 旁；数据包仍严格使用现行结构。
    private static final Codec<BoardState> LEGACY = RecordCodecBuilder.create(instance -> instance.group(
            Codec.string(1, BoardPosition.MAX_LENGTH).fieldOf("data").forGetter(BoardState::data),
            Codec.string(0, 256).fieldOf("description").forGetter(state -> state.display.description),
            Codec.string(0, 256).fieldOf("author").forGetter(state -> state.display.author)
    ).apply(instance, (data, description, author) -> new BoardState(data, new Display(description, author))));
    public static final Codec<BoardState> ITEM_CODEC = Codec.withAlternative(CODEC.codec(), LEGACY);

    public static final StreamCodec<ByteBuf, BoardState> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(BoardPosition.MAX_LENGTH), BoardState::data,
            ByteBufCodecs.stringUtf8(256), state -> state.display.description,
            ByteBufCodecs.stringUtf8(256), state -> state.display.author,
            (data, description, author) -> new BoardState(data, new Display(description, author)));

    public record Display(String description, String author) {
        private static final Codec<Display> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.string(0, 256).optionalFieldOf("description", "").forGetter(Display::description),
                Codec.string(0, 256).optionalFieldOf("author", "").forGetter(Display::author)
        ).apply(instance, Display::new));
    }
}
