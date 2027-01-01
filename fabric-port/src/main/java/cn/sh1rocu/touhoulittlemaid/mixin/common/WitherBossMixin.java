package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.block.BlockPicnicMat;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(WitherBoss.class)
public abstract class WitherBossMixin {
    @WrapOperation(method = "customServerAiStep", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;)Z"))
    private boolean tlm$breakPicnicMat(ServerLevel level, BlockPos pos, boolean drop, Entity breaker,
                                       Operation<Boolean> original, @Local BlockState state) {
        if (state.getBlock() instanceof BlockPicnicMat mat && state.getValue(BlockPicnicMat.PART).isCenter()
                && breaker == (Object) this) {
            return mat.destroyByWither(level, pos, drop, () -> original.call(level, pos, drop, breaker));
        }
        return original.call(level, pos, drop, breaker);
    }
}
