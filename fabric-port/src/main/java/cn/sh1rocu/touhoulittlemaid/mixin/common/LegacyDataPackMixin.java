package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.WorldDataConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.List;

@Mixin(MinecraftServer.class)
public abstract class LegacyDataPackMixin {
    // 保留内置数据包相对外部覆盖包的排序。只替换 Fabric 包名，不碰内容和存档命名空间。
    @ModifyExpressionValue(method = "configurePackRepository", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/world/level/DataPackConfig;getEnabled()Ljava/util/List;"),
            @At(value = "INVOKE", target = "Lnet/minecraft/world/level/DataPackConfig;getDisabled()Ljava/util/List;")
    })
    private static List<String> tlm$keepLegacyPackOrder(List<String> names, PackRepository repository,
                                                         WorldDataConfiguration config) {
        String oldId = TouhouLittleMaid.MOD_ID;
        String newId = TouhouLittleMaid.FABRIC_ID;
        if (!names.contains(oldId) || repository.isAvailable(oldId) || !repository.isAvailable(newId)
                || config.dataPacks().getEnabled().contains(newId) || config.dataPacks().getDisabled().contains(newId)) {
            return names;
        }
        var mapped = new ArrayList<>(names);
        mapped.replaceAll(id -> oldId.equals(id) ? newId : id);
        return mapped;
    }
}
