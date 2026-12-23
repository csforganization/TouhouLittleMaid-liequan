package cn.sh1rocu.touhoulittlemaid.mixin.common;

import cn.sh1rocu.touhoulittlemaid.api.extension.IEntity;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.server.level.ServerLevel$EntityCallbacks")
public abstract class ServerEntityCallbacksMixin {
    @Inject(method = "onTrackingStart(Lnet/minecraft/world/entity/Entity;)V", at = @At("TAIL"))
    private void tlm$trackingStarted(Entity entity, CallbackInfo ci) {
        if (entity instanceof IEntity tracked) {
            tracked.onAddedToLevel();
        }
    }

    @Inject(method = "onTrackingEnd(Lnet/minecraft/world/entity/Entity;)V", at = @At("TAIL"))
    private void tlm$trackingEnded(Entity entity, CallbackInfo ci) {
        // 真正销毁由 onDestroyed 处理；未跟踪的实体销毁时不会收到 onTrackingEnd。
        if (entity instanceof IEntity tracked) {
            var reason = entity.getRemovalReason();
            if (reason == null || !reason.shouldDestroy()) {
                tracked.onRemovedFromLevel();
            }
        }
    }

    @Inject(method = "onDestroyed(Lnet/minecraft/world/entity/Entity;)V", at = @At("TAIL"))
    private void tlm$destroyed(Entity entity, CallbackInfo ci) {
        if (entity instanceof IEntity tracked) {
            tracked.onRemovedFromLevel();
        }
    }
}
