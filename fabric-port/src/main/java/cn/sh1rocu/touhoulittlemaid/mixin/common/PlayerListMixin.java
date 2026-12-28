package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.Registry;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.players.PlayerList;
import net.minecraft.tags.TagNetworkSerialization.NetworkPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Map;

@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
    // 26.2 的 Fabric 在标签包构造处触发 SYNC_DATA_PACK_CONTENTS。新配方可能引用同批新增的标签。
    // 沿用本次重载的序列化结果，在配方同步前广播。只跳过同一份数据随后的重复广播。
    @ModifyExpressionValue(method = "reloadResources", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/tags/TagNetworkSerialization;serializeTagsToNetwork(Lnet/minecraft/core/LayeredRegistryAccess;)Ljava/util/Map;"))
    private Map<ResourceKey<? extends Registry<?>>, NetworkPayload> tlm$tagsBeforeRecipes(
            Map<ResourceKey<? extends Registry<?>>, NetworkPayload> tags, @Share("sentTags") LocalRef<Map<?, ?>> sent) {
        ((PlayerList) (Object) this).broadcastAll(new ClientboundUpdateTagsPacket(tags));
        sent.set(tags);
        return tags;
    }

    @WrapWithCondition(method = "reloadResources", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;broadcastAll(Lnet/minecraft/network/protocol/Packet;)V"))
    private boolean tlm$alreadySentTags(PlayerList players, Packet<?> packet, @Share("sentTags") LocalRef<Map<?, ?>> sent) {
        return !(packet instanceof ClientboundUpdateTagsPacket tags) || tags.getTags() != sent.get();
    }
}
