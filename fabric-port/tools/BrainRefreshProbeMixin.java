package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import dev.liequan.smoke.AppearanceProbe;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Count completed refreshes, not ordinary brain construction, in the isolated target editor test. */
@Mixin(EntityMaid.class)
public abstract class BrainRefreshProbeMixin {
    @Inject(method = "refreshBrain", at = @At("RETURN"))
    private void probe$refreshed(ServerLevel level, CallbackInfo ci) {
        AppearanceProbe.refreshed((EntityMaid) (Object) this);
    }
}
