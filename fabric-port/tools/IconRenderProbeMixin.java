package dev.liequan.smoke.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.liequan.smoke.SwitcherProbe;
import net.minecraft.client.gui.render.pip.GuiEntityRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Count actual vanilla texture submissions, not screen extraction calls. */
@Mixin(GuiEntityRenderer.class)
public abstract class IconRenderProbeMixin {
    @Inject(method = "renderToTexture(Lnet/minecraft/client/renderer/state/gui/pip/GuiEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V", at = @At("RETURN"))
    private void probe$rendered(GuiEntityRenderState state, PoseStack pose, SubmitNodeCollector collector, CallbackInfo ci) {
        if (getClass().getName().endsWith("ModelIconRenderer$Slot")) SwitcherProbe.bakedIcons++;
        else if (state.x1() - state.x0() <= 36) SwitcherProbe.liveIcons++;
        else SwitcherProbe.livePreview++;
    }
}
