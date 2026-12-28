package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.network.message.WorkHandPackage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.VarInt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Client-only diagnostic, counts decoded work messages without touching the actual handler. */
@Mixin(WorkHandPackage.class)
public abstract class WorkHandProbeMixin {
    @Inject(method = "handle", at = @At("HEAD"))
    private static void probe$workItem(WorkHandPackage data, ClientPlayNetworking.Context context, CallbackInfo ci) {
        int length = VarInt.getByteSize(data.maidId()) + VarInt.getByteSize(BuiltInRegistries.ITEM.getId(data.item()));
        System.out.println("TLM_PROBE work message " + BuiltInRegistries.ITEM.getKey(data.item()).getPath()
                + " fields=" + length + " maid=" + data.maidId());
    }
}
