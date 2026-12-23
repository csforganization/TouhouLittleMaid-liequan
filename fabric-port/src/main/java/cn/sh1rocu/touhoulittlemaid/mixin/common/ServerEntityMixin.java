package cn.sh1rocu.touhoulittlemaid.mixin.common;

import cn.sh1rocu.touhoulittlemaid.util.neoforge.network.IEntityExtension;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

@Mixin(ServerEntity.class)
public class ServerEntityMixin {
    @Shadow
    @Final
    private Entity entity;

    @Shadow
    private List<Entity> lastPassengers;

    // 玩家下车时已收到一次名单，但同一刻女仆可能随后跟着下车。
    // 让仍在追踪载具的原同乘玩家也收到这次最终名单，不改变其他乘客的同步。
    @ModifyArg(method = "sendChanges", index = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerEntity$Synchronizer;sendToTrackingPlayersFiltered(Lnet/minecraft/network/protocol/Packet;Ljava/util/function/Predicate;)V"))
    private Predicate<ServerPlayer> tlm$syncMaidDismount(Predicate<ServerPlayer> original) {
        List<Entity> before = this.lastPassengers;
        List<Entity> after = this.entity.getPassengers();
        for (Entity passenger : before) {
            if (passenger instanceof EntityMaid && !after.contains(passenger)) {
                return player -> original.test(player) || (before.contains(player) && !after.contains(player));
            }
        }
        return original;
    }

    @Inject(method = "sendPairingData", at = @At(
            value = "INVOKE",
            target = "Ljava/util/function/Consumer;accept(Ljava/lang/Object;)V",
            shift = At.Shift.AFTER,
            ordinal = 0
    ))
    private void tlm$sendComplexSpawnData(ServerPlayer serverPlayer, Consumer<Packet<?>> consumer, CallbackInfo ci) {
        if (this.entity instanceof IEntityExtension entityExtension) {
            entityExtension.tlm$sendPairingData(serverPlayer, customPacketPayload -> consumer.accept(new ClientboundCustomPayloadPacket(customPacketPayload)));
        }
    }
}
