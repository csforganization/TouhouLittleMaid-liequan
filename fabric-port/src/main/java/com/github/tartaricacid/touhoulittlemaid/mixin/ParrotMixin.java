package com.github.tartaricacid.touhoulittlemaid.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.network.message.PlayMaidSoundAtPosPackage;
import com.github.tartaricacid.touhoulittlemaid.util.SoundUtil;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import static net.minecraft.world.entity.animal.parrot.Parrot.getPitch;

@Mixin(Parrot.class)
public abstract class ParrotMixin {
    // 原版先检查鹦鹉和目标是否静音，再为允许模仿的目标选择音效。
    @Inject(
            method = "imitateNearbyMobs",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/animal/parrot/Parrot;getImitatedSound(Lnet/minecraft/world/entity/EntityType;)Lnet/minecraft/sounds/SoundEvent;"
            ),
            cancellable = true
    )
    private static void imitateMaid(Level level, Entity parrot, CallbackInfoReturnable<Boolean> cir, @Local Mob mob) {
        // 因为女仆模组对应的客户端 Sound Instance 非常特殊，需要自行处理发包
        if (mob instanceof EntityMaid maid) {
            SoundEvent soundevent = SoundUtil.environmentSound(maid, InitSounds.MAID_IDLE, 0.5f);
            // 服务端发送在鹦鹉坐标播放女仆语音的包
            if (!level.isClientSide()) {
                NetworkHandler.sendToNearby(parrot, new PlayMaidSoundAtPosPackage(
                        soundevent.location(), maid.getSoundPackId(),
                        parrot.getX(), parrot.getY(), parrot.getZ(),
                        0.7F, getPitch(level.getRandom())
                ), 16);
            }
            cir.setReturnValue(true);
        }
    }
}
