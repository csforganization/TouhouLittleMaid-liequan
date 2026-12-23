package dev.liequan.smoke.mixin;

import dev.liequan.smoke.AltarDustProbe;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.particle.TerrainParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SingleQuadParticle.class)
public abstract class DustQuadMixin {
    @Shadow protected TextureAtlasSprite sprite;

    @Inject(method = "extractRotatedQuad(Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;Lorg/joml/Quaternionf;FFFF)V", at = @At("RETURN"))
    private void probe$extracted(CallbackInfo ci) {
        if ((Object) this instanceof TerrainParticle) AltarDustProbe.extracted(this, sprite);
    }
}
