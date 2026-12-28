package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.EntityMaidRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.function.BiFunction;
import java.util.function.Consumer;

/** Only a completed gear submission with an actual Showcase locator counts. */
@Mixin(EntityMaidRenderer.class)
public abstract class CookingEquipmentProbeMixin {
    @Unique private Item probe$previous;
    @Unique private int probe$swing = Integer.MIN_VALUE;
    @Unique private boolean probe$submitted;

    @ModifyVariable(method = "submitEquipment", at = @At("HEAD"), argsOnly = true)
    private BiFunction<String, Consumer<PoseStack>, Boolean> probe$gear(
            BiFunction<String, Consumer<PoseStack>, Boolean> original, EntityMaidRenderState state, PoseStack poses,
            SubmitNodeCollector collector, BiFunction<String, Consumer<PoseStack>, Boolean> locators) {
        if (!original.getClass().getName().startsWith("org.openysm.showcase.")) return original;
        Item held = state.getMainHandItemStack().getItem();
        if (state.getMainHandItemStack().isEmpty()) {
            probe$previous = null;
            return original;
        }
        var hand = state.getMainHandItemState() == state.rightHandItemState ? "RightHandLocator" : "LeftHandLocator";
        return (name, draw) -> {
            if (!name.equals(hand)) return original.apply(name, draw);
            var count = new int[1];
            var origin = new org.joml.Vector3f();
            boolean found = original.apply(name, matrix -> {
                draw.accept(matrix);
                if (!matrix.last().pose().isFinite()) throw new AssertionError("Invalid hand transform");
                matrix.last().pose().getTranslation(origin);
                count[0]++;
            });
            boolean submitted = count[0] > 0;
            if (held != probe$previous || state.swingTime != probe$swing || probe$submitted != submitted) {
                String id = BuiltInRegistries.ITEM.getKey(held).getPath();
                if (submitted && (!probe$submitted || held != probe$previous)) {
                    System.out.println("TLM_HAND gear " + id + " via " + locators.getClass().getSimpleName());
                }
                System.out.println("TLM_HAND anchor " + id + " swing=" + state.swingTime + " visits=" + count[0]
                        + " found=" + found + " side=" + name + " origin=" + origin);
                probe$previous = held;
                probe$swing = state.swingTime;
                probe$submitted = submitted;
            }
            return found;
        };
    }
}
