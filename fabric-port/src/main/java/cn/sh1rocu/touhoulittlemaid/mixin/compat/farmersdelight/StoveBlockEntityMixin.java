package cn.sh1rocu.touhoulittlemaid.mixin.compat.farmersdelight;

import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingWork;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "vectorwing.farmersdelight.common.block.entity.AbstractStoveBlockEntity", remap = false)
public abstract class StoveBlockEntityMixin {
    @WrapOperation(method = "cookAndOutputItems", at = @At(value = "INVOKE",
            target = "Lvectorwing/farmersdelight/common/utility/ItemUtils;spawnItemEntity(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;DDDDDD)V"),
            require = 0)
    private void tlm$trackMeal(Level level, ItemStack meal, double x, double y, double z,
                               double dx, double dy, double dz, Operation<Void> original) {
        CookingWork.trackDrops((BlockEntity) (Object) this, meal, () -> original.call(level, meal, x, y, z, dx, dy, dz));
    }
}
