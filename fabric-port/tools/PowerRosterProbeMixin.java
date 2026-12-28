package dev.liequan.smoke.mixin;

import com.github.tartaricacid.touhoulittlemaid.event.EnterServerEvent;
import dev.liequan.smoke.PowerRosterProbe;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Only the limit listener sees the synthetic roster. Never add fake connections to the server. */
@Mixin(EnterServerEvent.class)
public abstract class PowerRosterProbeMixin {
    @Redirect(method = "onPowerLimitChanged", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;getPlayers()Ljava/util/List;"), require = 1)
    private static List<ServerPlayer> probe$players(PlayerList list) {
        return PowerRosterProbe.players(list.getPlayers());
    }

    @Inject(method = "onPowerLimitChanged", at = @At("RETURN"))
    private static void probe$finish(MinecraftServer server, CallbackInfo ci) {
        PowerRosterProbe.finishScan();
    }
}
