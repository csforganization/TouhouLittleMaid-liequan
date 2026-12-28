package cn.sh1rocu.touhoulittlemaid.mixin.compat.reliable_recipes;

import com.github.tartaricacid.touhoulittlemaid.client.gui.item.ChefHatScreen;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Reliable Recipes 的单条移除和撤销不会触发 Fabric 的整表重载事件。 */
@Pseudo
@Mixin(targets = "com.evandev.reliable_recipes.client.ClientRecipeSync", remap = false)
public abstract class ClientRecipeSyncMixin {
    @Inject(method = {"onRecipeRemoved(Lnet/minecraft/resources/ResourceKey;)V",
            "onRecipeAdded(Lnet/minecraft/world/item/crafting/RecipeHolder;)V"}, at = @At("RETURN"), require = 0)
    private static void tlm$refreshOpenBook(CallbackInfo ci) {
        var client = Minecraft.getInstance();
        if (client.gui.screen() instanceof ChefHatScreen book) book.recipesChanged();
    }
}
