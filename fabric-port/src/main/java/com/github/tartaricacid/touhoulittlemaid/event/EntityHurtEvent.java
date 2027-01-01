package com.github.tartaricacid.touhoulittlemaid.event;

import cn.sh1rocu.touhoulittlemaid.api.event.ProjectileImpactEvent;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.phys.EntityHitResult;

public final class EntityHurtEvent {
    public static void onArrowImpact(ProjectileImpactEvent event) {
        if (!(event.getRayTraceResult() instanceof EntityHitResult hit)
                || !(event.getProjectile().getOwner() instanceof TamableAnimal thrower)) return;
        if (thrower instanceof EntityMaid && event.getProjectile().getType() == EntityTypes.SNOWBALL) {
            // 打雪仗可以打中主人和同伴，但误中其他生物也不应让它记恨女仆。
            event.getProjectile().setOwner(null);
        } else if (ignoresImpact(thrower, hit.getEntity())) {
            event.setCanceled(true);
        }
    }

    public static boolean ignoresImpact(TamableAnimal thrower, Entity victim) {
        if (victim instanceof TamableAnimal pet) {
            // 同主免伤不能依赖主人在线或处于当前维度。
            var owner = thrower.getOwnerReference();
            var other = pet.getOwnerReference();
            if (owner != null && other != null && owner.getUUID().equals(other.getUUID())) {
                return true;
            }
        }
        if (victim instanceof LivingEntity living && thrower.isAlliedTo(living)) {
            return true;
        }
        var ignored = MaidConfig.MAID_RANGED_ATTACK_IGNORE.get();
        return !ignored.isEmpty() && ignored.contains(BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType()).toString());
    }
}
