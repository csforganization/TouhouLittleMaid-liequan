package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.migration.LegacySlots;
import net.minecraft.core.NonNullList;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ContainerHelper.class)
public abstract class LegacyContainerMixin {
    @ModifyVariable(method = "loadAllItems", at = @At("HEAD"), argsOnly = true)
    private static ValueInput tlm$protectSlots(ValueInput input, ValueInput original, NonNullList<ItemStack> contents) {
        return LegacySlots.forList(input, "Items", contents.size());
    }
}
