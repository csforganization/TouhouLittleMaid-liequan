package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.fabricmc.fabric.api.datagen.v1.FabricPackOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Fabric's recipe, registry and loot providers use the output ID as a content namespace. */
@Mixin(value = FabricPackOutput.class, remap = false)
public abstract class FabricPackOutputMixin {
    @ModifyReturnValue(method = "getModId", at = @At("RETURN"))
    private String tlm$contentNamespace(String id) {
        return TouhouLittleMaid.FABRIC_ID.equals(id) ? TouhouLittleMaid.MOD_ID : id;
    }
}
