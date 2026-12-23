package com.github.tartaricacid.touhoulittlemaid.datapack.resources;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition.Type;
import com.github.tartaricacid.touhoulittlemaid.item.BoardState;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class BoardStateDataReloadListener implements ResourceManagerReloadListener {
    private static volatile Map<Type, List<Entry>> records = Map.of();

    public record Entry(BoardState state, List<String> tags, int weight) {
        private static final Codec<Entry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                BoardState.CODEC.forGetter(Entry::state),
                Codec.STRING.listOf().fieldOf("tags").forGetter(Entry::tags),
                Codec.INT.optionalFieldOf("weight", 0).forGetter(Entry::weight)
        ).apply(instance, Entry::new));
    }

    public static List<Entry> get(Type game) {
        return records.getOrDefault(game, List.of());
    }

    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        var loaded = new EnumMap<Type, List<Entry>>(Type.class);
        for (Type game : Type.values()) {
            Identifier path = IdentifierUtil.modLoc("board_states/" + game.name().toLowerCase(Locale.ROOT) + ".json");
            List<Entry> entries = new ArrayList<>();
            for (Resource layer : manager.getResourceStack(path)) {
                try (var reader = layer.openAsReader()) {
                    JsonElement root = JsonParser.parseReader(reader);
                    if (!root.isJsonArray()) throw new JsonParseException("Expected an array");
                    int index = 0;
                    for (JsonElement json : root.getAsJsonArray()) {
                        var result = Entry.CODEC.parse(JsonOps.INSTANCE, json).result();
                        if (result.isPresent() && game.decode(result.get().state.data()).isPresent()) {
                            entries.add(result.get());
                        } else {
                            TouhouLittleMaid.LOGGER.warn("Skipping invalid board state {}[{}] in {}", path, index, layer.sourcePackId());
                        }
                        index++;
                    }
                } catch (IOException | JsonParseException error) {
                    TouhouLittleMaid.LOGGER.warn("Cannot load {} from {}", path, layer.sourcePackId(), error);
                }
            }
            loaded.put(game, List.copyOf(entries));
        }
        records = Map.copyOf(loaded);
    }
}
