package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Supplier;

@Mixin(AbstractContainerMenu.class)
public abstract class LegacyMenuMixin implements LegacyEncounter.Menu {
    @Unique private LegacyEncounter.VisibleSlots tlm$visible;

    @Override
    public void tlm$observeFor(ServerPlayer player) {
        tlm$visible = new LegacyEncounter.VisibleSlots(player);
    }

    @Inject(method = "broadcastChanges", at = @At("HEAD"))
    private void tlm$resumeMigration(CallbackInfo ci) {
        if (tlm$visible != null) tlm$visible.resume((AbstractContainerMenu) (Object) this);
    }

    // 仅在原版已判定该槽有变动、尚未复制到同步缓存时运行。静止打开的界面没有额外扫描。
    @Inject(method = "triggerSlotListeners", at = @At(value = "INVOKE", target = "Ljava/util/function/Supplier;get()Ljava/lang/Object;"))
    private void tlm$visibleStack(int index, ItemStack item, Supplier<ItemStack> copy, CallbackInfo ci) {
        if (tlm$visible != null) {
            var menu = (AbstractContainerMenu) (Object) this;
            tlm$visible.changed(menu, menu.getSlot(index), item);
        }
    }
}
