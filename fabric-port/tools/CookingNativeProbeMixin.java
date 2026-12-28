package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.layer.LayerMaidHeldItem;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Count an item only after a real arm of the native model has submitted it. */
@Mixin(LayerMaidHeldItem.class)
public abstract class CookingNativeProbeMixin {
    @Unique private Item probe$previous;

    @Inject(method = "renderArmWithItem", at = @At("RETURN"))
    private void probe$native(EntityMaidRenderState state, ItemStackRenderState rendered, HumanoidArm arm,
                              PoseStack poses, SubmitNodeCollector collector, CallbackInfo ci) {
        if (rendered.isEmpty() || rendered != state.getMainHandItemState()) return;
        Item held = state.getMainHandItemStack().getItem();
        if (held == probe$previous) return;
        probe$previous = held;
        System.out.println("TLM_HAND native " + BuiltInRegistries.ITEM.getKey(held).getPath() + " via " + arm);
    }
}
