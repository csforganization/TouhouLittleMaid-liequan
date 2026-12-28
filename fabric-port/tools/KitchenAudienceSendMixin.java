package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.network.message.WorkHandPackage;
import dev.liequan.smoke.KitchenAudienceProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(WorkHandPackage.class)
public abstract class KitchenAudienceSendMixin {
    @ModifyArgs(method = "showIfTracked", at = @At(value = "INVOKE",
            target = "Lnet/fabricmc/fabric/api/networking/v1/ServerPlayNetworking;send(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V"))
    private static void probe$sent(Args args) {
        KitchenAudienceProbe.sent(args.get(0), args.get(1));
    }
}
