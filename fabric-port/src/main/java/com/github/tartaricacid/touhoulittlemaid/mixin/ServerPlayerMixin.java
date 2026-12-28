package com.github.tartaricacid.touhoulittlemaid.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.event.maid.SaddleMaidEvent;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyMigration;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public class ServerPlayerMixin {
    @Inject(method = "initMenu", at = @At("HEAD"))
    private void tlm$observeVisibleSlots(AbstractContainerMenu menu, CallbackInfo ci) {
        var player = (ServerPlayer) (Object) this;
        if (LegacyMigration.onEncounter(player.level().getServer())) ((LegacyEncounter.Menu) menu).tlm$observeFor(player);
    }

    // ServerPlayer 和普通实体不同，跨维度时会卸下所有乘客，却不把乘客带到新世界。
    @WrapMethod(method = "teleport(Lnet/minecraft/world/level/portal/TeleportTransition;)Lnet/minecraft/server/level/ServerPlayer;")
    private ServerPlayer tlm$carryThroughPortal(TeleportTransition transition, Operation<ServerPlayer> original) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        EntityMaid maid = player.level() != transition.newLevel() ? SaddleMaidEvent.carriedBy(player) : null;
        ServerPlayer arrived = original.call(transition);
        if (maid != null && arrived != null && arrived.level() == transition.newLevel()) {
            SaddleMaidEvent.resumeCarry(arrived, maid);
        }
        return arrived;
    }

    @Inject(method = "showEndCredits", at = @At("HEAD"))
    private void tlm$rememberCarryBeforeCredits(CallbackInfo ci) {
        SaddleMaidEvent.beforeCredits((ServerPlayer) (Object) this);
    }
}
