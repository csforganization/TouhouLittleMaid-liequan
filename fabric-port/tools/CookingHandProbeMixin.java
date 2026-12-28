package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MaidInteraction.class)
public abstract class CookingHandProbeMixin {
    @Inject(method = "use", at = @At("HEAD"))
    private static void probe$using(EntityMaid maid, BlockPos pos, ItemStack held, boolean sneak,
                                    CallbackInfoReturnable<ItemStack> cir) {
        boolean correct = held == maid.equippedMainHand() && held == maid.getMainHandItem() && held == maid.getItemBySlot(EquipmentSlot.MAINHAND);
        var yaw = (float) Math.toDegrees(Math.atan2(pos.getZ() + 0.5 - maid.getZ(), pos.getX() + 0.5 - maid.getX())) - 90;
        float error = Math.abs(Mth.wrapDegrees(yaw - maid.getYRot()));
        float body = Math.abs(Mth.wrapDegrees(yaw - maid.yBodyRot));
        float head = Math.abs(Mth.wrapDegrees(yaw - maid.getYHeadRot()));
        if (!correct || !(error <= 65 && body <= 65 && head <= 65)) {
            System.out.println("TLM_HAND INVALID equipped=" + correct + " angles=" + error + "/" + body + "/" + head);
        }
        System.out.println("TLM_HAND use " + BuiltInRegistries.ITEM.getKey(held.getItem()).getPath()
                + " tick=" + maid.tickCount + " saved=" + BuiltInRegistries.ITEM.getKey(maid.equippedMainHand().getItem()).getPath()
                + " yawError=" + error + " body=" + body + " head=" + head + " count=" + held.getCount()
                + " boxed=" + (maid.hasCustomName() && maid.getName().getString().equals("boxed")));
    }
}
