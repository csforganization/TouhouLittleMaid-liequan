package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityModelSwitcher;
import net.minecraft.world.level.storage.ValueInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe the incoming block data before the next screen tick can change it. */
@Mixin(BlockEntityModelSwitcher.class)
public abstract class SwitcherSyncMixin {
    @Inject(method = "loadAdditional", at = @At("RETURN"))
    private void probe$loaded(ValueInput input, CallbackInfo ci) {
        var block = (BlockEntityModelSwitcher) (Object) this;
        System.out.println("TLM_SWITCH sync " + block.getUuid() + " " + block.getInfoList().stream()
                .map(row -> row.getText() + ":" + row.getDirection()).toList());
    }
}
