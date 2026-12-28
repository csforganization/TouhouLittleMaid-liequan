package cn.sh1rocu.touhoulittlemaid.mixin.compat.kaleidoscope_cookery;

import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingWork;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.MillstoneBlockEntity", remap = false)
public abstract class MillstoneBlockEntityMixin {
    // 新版允许玩家空手撤料。即使同一刻放回完全相同的一叠，也属于新的一磨。
    @Inject(method = "onTakeOut(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Z",
            at = @At("RETURN"), require = 0)
    private void tlm$releaseMill(Level level, LivingEntity user, CallbackInfoReturnable<Boolean> result) {
        if (level instanceof ServerLevel server && result.getReturnValueZ()) {
            CookingWork.millEmptied(server, (BlockEntity) (Object) this);
        }
    }

    // 旧石磨用 setPosRaw 绕圈，动物的碰撞箱会留在上一处，可能陷进地面导致解绑。
    // 只替换这次动物移动。新版森罗已经使用 setPos，不会匹配此处。
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;setPosRaw(DDD)V"), require = 0)
    private void tlm$moveMillAnimal(LivingEntity driver, double x, double y, double z, Operation<Void> original) {
        if (driver instanceof Animal) driver.setPos(x, y, z);
        else original.call(driver, x, y, z);
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
            require = 0)
    private boolean tlm$trackGroundItems(ServerLevel level, Entity entity, Operation<Boolean> original) {
        boolean spawned = original.call(level, entity);
        if (spawned && entity instanceof ItemEntity drop) CookingWork.trackDrop((BlockEntity) (Object) this, drop);
        return spawned;
    }
}
