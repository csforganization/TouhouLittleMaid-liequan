package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.migration.LegacyStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class LegacyCreativeSlotMixin {
    @Shadow public ServerPlayer player;

    // 只在原版切换到服务端主线程并核对创造模式之后执行。普通菜单点击仍由服务端移动实物。
    @Inject(method = "handleSetCreativeModeSlot", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/network/protocol/game/ServerboundSetCreativeModeSlotPacket;slotNum()S"),
            cancellable = true)
    private void tlm$preserveOriginal(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        var menu = player.inventoryMenu;
        int slot = packet.slotNum();
        boolean valid = slot > 0 && slot < menu.slots.size();
        var current = valid ? menu.getSlot(slot).getItem() : ItemStack.EMPTY;
        if (!LegacyStack.displayOnly(packet.itemStack()) && !LegacyStack.displayOnly(current)) return;
        ci.cancel();
        if (valid) {
            player.connection.send(new ClientboundContainerSetSlotPacket(menu.containerId, menu.incrementStateId(), slot, current));
        }
        player.sendOverlayMessage(Component.translatable("message.touhou_little_maid.migration.server_only"));
    }
}
