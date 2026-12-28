package com.github.tartaricacid.touhoulittlemaid.loot;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.functions.LootItemConditionalFunction;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;

import java.util.List;

/** 旧数据包的 count 使用 Fabric 流体单位，不能再按桶数换算。 */
public final class SetTankCountFunction extends LootItemConditionalFunction {
    public static final MapCodec<SetTankCountFunction> CODEC = RecordCodecBuilder.mapCodec(builder -> commonFields(builder)
            .and(builder.group(
                    Identifier.CODEC.fieldOf("fluid_id").forGetter(fn -> fn.fluid),
                    Codec.LONG.fieldOf("count").forGetter(fn -> fn.amount)
            )).apply(builder, SetTankCountFunction::new));

    private final Identifier fluid;
    private final long amount;

    public SetTankCountFunction(List<LootItemCondition> predicates, Identifier fluid, long amount) {
        super(predicates);
        this.fluid = fluid;
        this.amount = amount;
    }

    @Override
    public MapCodec<? extends LootItemConditionalFunction> codec() {
        return CODEC;
    }

    @Override
    protected ItemStack run(ItemStack stack, LootContext context) {
        if (stack.isEmpty() || amount <= 0 || !BuiltInRegistries.FLUID.containsKey(fluid)) return stack;
        var type = BuiltInRegistries.FLUID.getValue(fluid);
        if (type == Fluids.EMPTY) return stack;
        var filled = TankBackpackData.fluidTag(context.getLevel().registryAccess(), FluidVariant.of(type),
                Math.min(amount, TankBackpackData.CAPACITY));
        var old = stack.get(InitDataComponent.TANK_BACKPACK_TAG);
        stack.set(InitDataComponent.TANK_BACKPACK_TAG, old == null ? filled : old.copy().merge(filled));
        return stack;
    }
}
