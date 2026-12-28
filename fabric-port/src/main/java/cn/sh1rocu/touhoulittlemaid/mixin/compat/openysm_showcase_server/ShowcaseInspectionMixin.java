package cn.sh1rocu.touhoulittlemaid.mixin.compat.openysm_showcase_server;

import com.github.tartaricacid.touhoulittlemaid.admin.YsmMaidLooks;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

import java.util.UUID;

/** 只扩展管理员查看操作的读取和复核，不改变玩家查询、外观下载或撤下的目标表。 */
@Pseudo
@Mixin(targets = "org.openysm.showcase.publication.server.ShowcaseServer", remap = false)
public abstract class ShowcaseInspectionMixin {
    @Coerce
    @WrapOperation(method = {
            "inspect(Lorg/openysm/showcase/publication/server/ShowcaseServer$Peer;Lorg/openysm/showcase/publication/LookProtocol$Inspect;J)V",
            "inspectionBlockReason(Lorg/openysm/showcase/publication/server/ShowcaseServer$Peer;Lorg/openysm/showcase/publication/server/ShowcaseServer$ActiveInspection;)Ljava/lang/String;"
    }, at = @At(value = "INVOKE", target = "Lorg/openysm/showcase/publication/server/ShowcaseSavedLooks;snapshot(Ljava/util/UUID;)Lorg/openysm/showcase/publication/server/ShowcaseSavedLooks$Snapshot;"), require = 0)
    private Object tlm$inspectSelectedMaid(@Coerce Object store, UUID id, Operation<Object> original, @Coerce Object peer) {
        Object playerLook = original.call(store, id);
        return playerLook == null ? YsmMaidLooks.inspection(store, id, peer) : playerLook;
    }
}
