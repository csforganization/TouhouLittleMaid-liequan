package dev.liequan.smoke.mixin;

import dev.liequan.smoke.BowProbe;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Read the exact generated arrow, without re-rolling RNG or replacing any result. */
@Mixin(ProjectileUtil.class)
public abstract class BowOriginMixin {
    @Inject(method = "getMobArrow", at = @At("RETURN"))
    private static void observe(CallbackInfoReturnable<AbstractArrow> result) {
        BowProbe.generated(result.getReturnValue());
    }
}
