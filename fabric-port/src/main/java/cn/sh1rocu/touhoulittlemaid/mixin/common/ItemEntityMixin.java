package cn.sh1rocu.touhoulittlemaid.mixin.common;

import cn.sh1rocu.touhoulittlemaid.api.extension.IItemEntity;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingWork;
import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemEntity.class)
public abstract class ItemEntityMixin implements CookingWork.KitchenDrop {
    @Unique
    private long tlm$kitchenUntil;

    @Override
    public void tlm$keepSeparateUntil(long tick) {
        tlm$kitchenUntil = tick;
    }

    @Inject(method = "isMergable", at = @At("HEAD"), cancellable = true)
    private void tlm$keepDropsSeparate(CallbackInfoReturnable<Boolean> cir) {
        ItemEntity drop = (ItemEntity) (Object) this;
        // 合堆会丢失判负时登记的实体，或者让输家取走其他人的球。
        if (HanetsukiGame.reserved(drop) || tlm$kitchenUntil > 0 && tlm$kitchenUntil >= drop.level().getGameTime()) {
            cir.setReturnValue(false);
        }
    }

    @Shadow
    public abstract ItemStack getItem();

    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void tlm$holdHaneForLoser(Player player, CallbackInfo ci) {
        if (HanetsukiGame.reservedForOther((ItemEntity) (Object) this, player)) ci.cancel();
    }

    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true)
    public void tlm$tick(CallbackInfo ci) {
        ItemStack stack = this.getItem();
        if (stack.getItem() instanceof IItemEntity item) {
            if (item.tlm$onEntityItemUpdate(stack, (ItemEntity) (Object) this))
                ci.cancel();
        }
    }
}