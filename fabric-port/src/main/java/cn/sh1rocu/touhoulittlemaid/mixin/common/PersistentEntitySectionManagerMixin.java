package cn.sh1rocu.touhoulittlemaid.mixin.common;

import cn.sh1rocu.touhoulittlemaid.api.extension.IEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PersistentEntitySectionManager.class)
public class PersistentEntitySectionManagerMixin {
    // 新实体和读档都走这里。可见区段的实体已收到 onTrackingStart，隐藏区段没有此回调。
    @Inject(method = "addEntity", at = @At("RETURN"))
    private void tlm$addedToWorld(EntityAccess access, boolean loaded, CallbackInfoReturnable<Boolean> cir) {
        if (access instanceof IEntity tracked && cir.getReturnValueZ() && !tracked.isAddedToLevel()
                && access instanceof Entity entity && !entity.isRemoved()) {
            tracked.onAddedToLevel();
        }
    }
}
