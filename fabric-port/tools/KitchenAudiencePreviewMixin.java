package dev.liequan.smoke.mixin;

import dev.liequan.smoke.KitchenAudienceProbe;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.KaleidoscopeKitchen")
public abstract class KitchenAudiencePreviewMixin {
    @Inject(method = "nextInHand", at = @At("HEAD"))
    private void probe$preview(CallbackInfoReturnable<ItemStack> cir) {
        KitchenAudienceProbe.preview();
    }
}
