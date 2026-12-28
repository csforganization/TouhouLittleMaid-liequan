package com.github.tartaricacid.touhoulittlemaid.mixin.client;

import com.github.tartaricacid.touhoulittlemaid.client.event.PendingRecipeTags;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Optional;

/** 26.2 的 ByteBufCodecs.holderSet 解码器。仍由原版拒绝更新中没有的标签。 */
@Mixin(targets = "net.minecraft.network.codec.ByteBufCodecs$31")
public abstract class ItemTagDecoderMixin {
    @WrapOperation(method = "decode(Lnet/minecraft/network/RegistryFriendlyByteBuf;)Lnet/minecraft/core/HolderSet;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Registry;get(Lnet/minecraft/tags/TagKey;)Ljava/util/Optional;"))
    private Optional<HolderSet.Named<Item>> tlm$pendingItemTag(Registry<?> registry, TagKey<Item> tag,
            Operation<Optional<HolderSet.Named<Item>>> original, @Local(argsOnly = true) RegistryFriendlyByteBuf buffer) {
        if (tag.registry() == Registries.ITEM) {
            var lookup = PendingRecipeTags.lookup(buffer.registryAccess());
            if (lookup != null) return lookup.get(tag);
        }
        return original.call(registry, tag);
    }
}
