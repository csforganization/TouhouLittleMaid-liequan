package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidTeleportManager;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Read-only: record the real result before the pre-unload caller proceeds to saving. */
@Mixin(MaidTeleportManager.class)
public abstract class RecallReturnMixin {
    @Shadow @Final private EntityMaid maid;

    @Inject(method = "teleportToOwner", at = @At("RETURN"))
    private void probe$recall(LivingEntity owner, CallbackInfoReturnable<Boolean> result) {
        if (!maid.entityTags().contains("tlm_recall")) return;
        var movement = maid.getInterpolation();
        System.out.println("TLM_RECALL return id=" + maid.getUUID().getLeastSignificantBits()
                + " success=" + result.getReturnValueZ() + " moving=" + movement.hasActiveInterpolation()
                + " pos=" + maid.position() + " target=" + movement.position() + " ticks=" + maid.tickCount
                + " owner=" + owner.getUUID());
    }
}
