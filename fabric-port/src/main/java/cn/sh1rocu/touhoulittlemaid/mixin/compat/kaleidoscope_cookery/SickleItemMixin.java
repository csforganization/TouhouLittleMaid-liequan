package cn.sh1rocu.touhoulittlemaid.mixin.compat.kaleidoscope_cookery;

import com.github.tartaricacid.touhoulittlemaid.compat.kaleidoscope.crop.SickleHarvest;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.github.ysbbbbbb.kaleidoscopecookery.item.SickleItem", remap = false)
public abstract class SickleItemMixin {
    @Inject(method = "harvest(Lnet/minecraft/core/BlockPos;IIILnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/item/ItemStack;)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void tlm$cropOnly(BlockPos origin, int dx, int dy, int dz, ServerLevel level, Player player,
                              ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
        if (!SickleHarvest.allowed(level, player, origin.offset(dx, dy, dz))) cir.setReturnValue(false);
    }
}
