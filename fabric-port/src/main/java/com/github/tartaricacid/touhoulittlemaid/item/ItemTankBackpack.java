package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariantAttributes;
import net.fabricmc.fabric.api.transfer.v1.fluid.base.SingleFluidStorage;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.storage.TagValueInput;

import java.util.function.Consumer;

public final class ItemTankBackpack extends ItemMaidBackpack {
    public ItemTankBackpack(Identifier id) {
        super(id);
    }

    public static Component contents(FluidVariant fluid, int amount) {
        return fluid.isBlank() ? Component.translatable("tooltips.touhou_little_maid.tank_backpack.empty_fluid")
                : Component.translatable("tooltips.touhou_little_maid.tank_backpack.fluid", FluidVariantAttributes.getName(fluid), amount);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> text, TooltipFlag flag) {
        var tag = stack.get(InitDataComponent.TANK_BACKPACK_TAG);
        if (tag != null && context.registries() != null) {
            var storage = SingleFluidStorage.withFixedCapacity(TankBackpackData.CAPACITY, () -> {});
            storage.readValue(TagValueInput.create(ProblemReporter.DISCARDING, context.registries(), tag));
            text.accept(contents(storage.variant, TankBackpackData.milliBuckets(storage.amount)).copy().withStyle(ChatFormatting.GRAY));
        }
    }
}
