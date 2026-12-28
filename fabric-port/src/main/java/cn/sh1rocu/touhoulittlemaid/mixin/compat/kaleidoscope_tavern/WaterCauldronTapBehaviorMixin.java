package cn.sh1rocu.touhoulittlemaid.mixin.compat.kaleidoscope_tavern;

import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.StockpotTap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 让酒馆自己的开关、粒子和延迟出水也能用于汤锅。其他接收容器仍用原行为。 */
@Pseudo
@Mixin(targets = "com.github.ysbbbbbb.kaleidoscopetavern.game.tap.impl.WaterCauldronTapBehavior", remap = false)
public abstract class WaterCauldronTapBehaviorMixin {
    @Inject(method = "isMatch(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)Z",
            at = @At("RETURN"), cancellable = true, require = 0)
    private void tlm$matchStockpot(Level level, Player player, BlockPos pos, BlockState tap, BlockState source,
                                   BlockState target, CallbackInfoReturnable<Boolean> callback) {
        if (!callback.getReturnValueZ() && StockpotTap.accepts(level, pos, source, target)) {
            callback.setReturnValue(true);
        }
    }

    @Inject(method = "onEndExtract(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/world/level/block/state/BlockState;)V", at = @At("TAIL"), require = 0)
    private void tlm$fillStockpot(Level level, BlockPos pos, BlockState tap, BlockState source, BlockState target,
                                  CallbackInfo callback) {
        if (level instanceof ServerLevel server) StockpotTap.fill(server, pos, source, target);
    }
}
