package dev.liequan.smoke.mixin;

import dev.liequan.smoke.SwitcherProbe;
import net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.client.gui.entity.model.ModelIconRenderer$Slot")
public abstract class IconHitProbeMixin {
    @Inject(method = "textureIsReadyToBlit(Lnet/minecraft/client/renderer/state/gui/pip/GuiEntityRenderState;)Z", at = @At("RETURN"))
    private void probe$hit(GuiEntityRenderState state, CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValue()) SwitcherProbe.reusedIcons++;
    }
}
