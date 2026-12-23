package dev.liequan.smoke.mixin;

import dev.liequan.smoke.AltarDustProbe;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.TerrainParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TerrainParticle.class)
public abstract class DustBirthMixin {
    // The shorter constructor delegates here; do not count it again.
    @Inject(method = "<init>(Lnet/minecraft/client/multiplayer/ClientLevel;DDDDDDLnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)V", at = @At("RETURN"))
    private void probe$created(ClientLevel level, double x, double y, double z, double dx, double dy, double dz,
                               BlockState state, BlockPos pos, CallbackInfo ci) {
        AltarDustProbe.created(this, state, x, y, z);
    }
}
