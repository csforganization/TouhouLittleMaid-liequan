package cn.sh1rocu.touhoulittlemaid.mixin.common;

import cn.sh1rocu.touhoulittlemaid.util.neoforge.EventHooks;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;

@Mixin(AbstractArrow.class)
public abstract class AbstractArrowMixin extends Entity {
    public AbstractArrowMixin(EntityType<?> variant, Level world) {
        super(variant, world);
    }

    @Inject(method = "stepMoveAndHit", at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/projectile/arrow/AbstractArrow;hitTargetOrDeflectSelf(Lnet/minecraft/world/phys/HitResult;)Lnet/minecraft/world/entity/projectile/ProjectileDeflection;"
    ), cancellable = true)
    private void tlm$onProjectileImpact(BlockHitResult blockHitResult, CallbackInfo ci) {
        if (EventHooks.onProjectileImpact((AbstractArrow) (Object) this, blockHitResult)) {
            ci.cancel();
        }
    }

    @Inject(method = "stepMoveAndHit", at = @At(
            value = "INVOKE",
            target = "Ljava/util/ArrayList;sort(Ljava/util/Comparator;)V",
            shift = At.Shift.AFTER
    ))
    private void tlm$filterEntityImpacts(CallbackInfo ci, @Local ArrayList<EntityHitResult> hits) {
        // 26.2 同一步可命中多个实体。在原版选取落点前逐个排除，不能用首个结果决定整组穿透伤害。
        if (!hits.isEmpty()) {
            hits.removeIf(hit -> EventHooks.onProjectileImpact((AbstractArrow) (Object) this, hit));
        }
    }
}
