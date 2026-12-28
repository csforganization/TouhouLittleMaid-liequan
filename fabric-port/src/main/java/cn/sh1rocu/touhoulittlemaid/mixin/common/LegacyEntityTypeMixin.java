package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityProcessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityType.class)
public abstract class LegacyEntityTypeMixin {
    // 已挂起的主体和整棵乘客树作为一条记录原样保存。不能再生成其中部分乘客或将其单独掉落。
    @Inject(method = "loadPassengersRecursive", at = @At("HEAD"), cancellable = true)
    private static void tlm$holdPassengers(Entity parent, ValueInput input, Level level, EntitySpawnRequest request,
                                           EntityProcessor processor, CallbackInfoReturnable<Entity> cir) {
        if (parent instanceof EntityMaid maid && maid.legacyBlocked()
                || parent instanceof EntityTombstone tomb && tomb.legacyBlocked()) {
            cir.setReturnValue(parent);
        }
    }

    // 仅标记从世界恢复的实体。档案预览、配方、备份、物品放出不能变成待迁移的世界实体。
    @Inject(method = "create(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/EntitySpawnRequest;)Lnet/minecraft/world/entity/Entity;",
            at = @At("RETURN"))
    private void tlm$markWorldLoad(Level level, EntitySpawnRequest request, CallbackInfoReturnable<Entity> cir) {
        if (request.reason() != EntitySpawnReason.LOAD || !(level instanceof ServerLevel)) return;
        Entity entity = cir.getReturnValue();
        if (entity instanceof EntityMaid maid) {
            maid.expectWorldData();
        } else if (entity instanceof EntityTombstone grave) {
            grave.expectWorldData();
        }
    }
}
