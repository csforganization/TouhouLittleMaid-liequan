package com.github.tartaricacid.touhoulittlemaid.loot;

import com.github.tartaricacid.touhoulittlemaid.datapack.resources.BoardStateDataReloadListener;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.item.ItemBoardState;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.functions.LootItemConditionalFunction;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;

import java.util.Collections;
import java.util.List;

public final class RandomBoardStateFunction extends LootItemConditionalFunction {
    public static final MapCodec<RandomBoardStateFunction> CODEC = RecordCodecBuilder.mapCodec(instance ->
            commonFields(instance).and(Codec.STRING.listOf().optionalFieldOf("tags", List.of())
                    .forGetter(function -> function.tags)).apply(instance, RandomBoardStateFunction::new));
    private final List<String> tags;

    private RandomBoardStateFunction(List<LootItemCondition> conditions, List<String> tags) {
        super(conditions);
        this.tags = tags;
    }

    @Override
    public MapCodec<RandomBoardStateFunction> codec() {
        return CODEC;
    }

    public static Builder<?> library() {
        return simpleBuilder(conditions -> new RandomBoardStateFunction(conditions, List.of("library")));
    }

    @Override
    protected ItemStack run(ItemStack stack, LootContext context) {
        if (!(stack.getItem() instanceof ItemBoardState item) || tags.isEmpty()) return stack;
        var choices = BoardStateDataReloadListener.get(item.game()).stream()
                .filter(entry -> !Collections.disjoint(tags, entry.tags())).toList();
        if (choices.isEmpty()) return stack;

        // Same zero-weight fallback as Forge; use the loot seed, not a new Random per item.
        long total = choices.stream().mapToLong(entry -> Math.max(0, entry.weight())).sum();
        var random = context.getRandom();
        if (total == 0) {
            stack.set(InitDataComponent.BOARD_STATE, choices.get(random.nextInt(choices.size())).state());
        } else {
            long ticket = total <= Integer.MAX_VALUE ? random.nextInt((int) total) : (long) (random.nextDouble() * total);
            for (var entry : choices) {
                ticket -= Math.max(0, entry.weight());
                if (ticket < 0) {
                    stack.set(InitDataComponent.BOARD_STATE, entry.state());
                    break;
                }
            }
        }
        return stack;
    }
}
