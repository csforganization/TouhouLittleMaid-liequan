package com.github.tartaricacid.touhoulittlemaid.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.event.maid.SaddleMaidEvent;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public class EntityMixin {
    @ModifyExpressionValue(method = "startRiding(Lnet/minecraft/world/entity/Entity;ZZ)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/EntityType;canSerialize()Z"))
    private boolean tlm$allowSaddleCarry(boolean serializable, Entity vehicle, boolean force, boolean notify) {
        return serializable || !force && vehicle instanceof ServerPlayer player && (Object) this instanceof EntityMaid maid
                && SaddleMaidEvent.isPickingUp(player, maid);
    }

    // 同维 /tp、相对位移和网络传送都在这里得到绝对落点。同步更新位置，避免旧区块先卸载。
    @Inject(method = "teleportSetPosition(Lnet/minecraft/world/entity/PositionMoveRotation;Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V",
            at = @At("RETURN"))
    private void tlm$moveCarriedMaid(CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayer player) {
            EntityMaid maid = SaddleMaidEvent.carriedBy(player);
            if (maid != null) {
                player.positionRider(maid);
                maid.setOldPosAndRot();
            }
        }
    }

    // 玩家不是区块存档根。被抱的女仆必须在自己的区块独立保存，不重复嵌入玩家档。
    @ModifyExpressionValue(method = {"shouldBeSaved", "save"}, require = 2,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;isPassenger()Z"))
    private boolean tlm$saveCarriedMaid(boolean passenger) {
        return passenger && !((Object) this instanceof EntityMaid maid && maid.getVehicle() instanceof ServerPlayer);
    }

    @ModifyExpressionValue(method = "saveWithoutId", at = @At(value = "FIELD", ordinal = 0,
            target = "Lnet/minecraft/world/entity/Entity;vehicle:Lnet/minecraft/world/entity/Entity;"))
    private Entity tlm$saveAtMaidPosition(Entity vehicle) {
        // 原版乘客会借用载具的 X/Z，跨区块抱起时与实际所在区块不一致。
        return vehicle instanceof ServerPlayer && (Object) this instanceof EntityMaid ? null : vehicle;
    }

    @WrapOperation(method = "saveWithoutId", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;saveAsPassenger(Lnet/minecraft/world/level/storage/ValueOutput;)Z"))
    private boolean tlm$skipCarriedMaid(Entity passenger, ValueOutput output, Operation<Boolean> save) {
        return !((Object) this instanceof ServerPlayer && passenger instanceof EntityMaid) && save.call(passenger, output);
    }

    @Inject(method = {"addPassenger", "removePassenger"}, at = @At("RETURN"), require = 2)
    private void tlm$syncCarryToOwner(Entity passenger, CallbackInfo ci) {
        // 原版乘客变化只广播给追踪者，玩家不追踪自己。非鞍具途径下车也要同步。
        if ((Object) this instanceof ServerPlayer player && passenger instanceof EntityMaid) {
            player.connection.send(new ClientboundSetPassengersPacket(player));
        }
    }

    @Inject(
            method = "positionRider(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity$MoveFunction;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    protected void positionRider(Entity passenger, Entity.MoveFunction callback, CallbackInfo ci) {
        if (passenger instanceof EntityMaid maid && maid.getVehicle() instanceof Player player) {
            Vec3 position = player.position();
            float radians = (float) -Math.toRadians(player.yBodyRot);
            Vec3 offset = position.add(new Vec3(0, 0, 0.75).yRot(radians));
            double yOffset = 0.15;
            if (player.isDescending()) {
                yOffset = yOffset - 0.3;
            }
            callback.accept(passenger, offset.x(), offset.y() + yOffset, offset.z());
            ci.cancel();
        }
    }

    /**
     * 修改为在 Entity.move() 中 collide() 调用的前后设置 inPhysicalCheck 标志
     * 以避免其它 mod 对 collide() 的修改导致 inPhysicalCheck 永久卡在 true 的问题
     */
    @Inject(
            method = "move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;")
    )
    private void beforeCollide(MoverType type, Vec3 movement, CallbackInfo ci) {
        if ((Object) this instanceof EntityBroom broom) {
            broom.inPhysicalCheck = true;
        }
    }

    @Inject(
            method = "move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;", shift = At.Shift.AFTER)
    )
    private void afterCollide(MoverType type, Vec3 movement, CallbackInfo ci) {
        if ((Object) this instanceof EntityBroom broom) {
            broom.inPhysicalCheck = false;
        }
    }

    @Inject(
            method = "getBoundingBox",
            at = @At("RETURN"),
            cancellable = true
    )
    @SuppressWarnings("all")
    private void onGetBoundingBox(CallbackInfoReturnable<AABB> cir) {
        if ((Object) this instanceof EntityBroom broom && broom.inPhysicalCheck) {
            cir.setReturnValue(broom.getPhysicalBoundingBox());
        }
    }
}
