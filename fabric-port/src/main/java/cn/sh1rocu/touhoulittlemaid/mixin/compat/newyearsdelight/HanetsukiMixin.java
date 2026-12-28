package cn.sh1rocu.touhoulittlemaid.mixin.compat.newyearsdelight;

import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Set;
import java.util.UUID;

/** 复用新年乐事实际判定的输家。若落地回调变更，保留原模组的游戏。 */
@Pseudo
@Mixin(targets = "com.newyearsdelight.hanetsuki.Hanetsuki", remap = false)
public abstract class HanetsukiMixin {
    @WrapOperation(method = "onLanded(Lnet/minecraft/server/level/ServerLevel;Lcom/newyearsdelight/hanetsuki/HaneEntity;Lnet/minecraft/world/phys/Vec3;Ljava/util/UUID;Ljava/util/Set;I)V",
            at = @At(value = "INVOKE", target = "Lcom/newyearsdelight/hanetsuki/Hanetsuki;ink(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;)V"),
            require = 0)
    private static void tlm$afterPoint(ServerLevel level, LivingEntity loser, Operation<Void> original,
                                       @Local(argsOnly = true) Vec3 position, @Local(argsOnly = true) UUID last,
                                       @Local(argsOnly = true) Set<UUID> players, @Local(argsOnly = true) int rally) {
        original.call(level, loser);
        HanetsukiGame.landed(level, loser, position, last, players, rally);
    }
}
