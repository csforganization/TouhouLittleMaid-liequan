package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import dev.liequan.smoke.KitchenAudienceProbe;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerChunkCache.class)
public abstract class KitchenEquipmentCountMixin {
    @Inject(method = "sendToTrackingPlayers", at = @At("HEAD"))
    private void count$equipment(Entity entity, Packet<?> packet, CallbackInfo info) {
        if (entity instanceof EntityMaid maid && packet instanceof ClientboundSetEquipmentPacket equipment) {
            KitchenAudienceProbe.equipment(maid, equipment);
        }
    }
}
