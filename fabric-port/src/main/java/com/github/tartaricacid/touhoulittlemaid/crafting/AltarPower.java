package com.github.tartaricacid.touhoulittlemaid.crafting;

import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import net.minecraft.world.entity.player.Player;

/** 数据包的数值始终是固定价格。只有显式的 "max" 才在使用祭坛时按操作者的上限计费。 */
public record AltarPower(float amount, boolean full) {
    public static final AltarPower FULL = new AltarPower(0, true);
    public static final Codec<AltarPower> CODEC = Codec.either(Codec.floatRange(0, Float.MAX_VALUE), Codec.STRING)
            .comapFlatMap(value -> value.map(
                            amount -> DataResult.success(fixed(amount)),
                            key -> "max".equals(key) ? DataResult.success(FULL)
                                    : DataResult.error(() -> "Expected a non-negative cost or max")),
                    cost -> cost.full ? Either.right("max") : Either.left(cost.amount));

    public AltarPower {
        if (!Float.isFinite(amount) || amount < 0 || full && amount != 0) throw new IllegalArgumentException("Invalid altar cost");
    }

    public static AltarPower fixed(float amount) {
        return new AltarPower(amount, false);
    }

    public float resolve(Player player) {
        return full ? PowerAttachment.maximum(player) : amount;
    }
}
