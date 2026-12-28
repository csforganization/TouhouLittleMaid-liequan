package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.migration.LegacyMigration;
import com.github.tartaricacid.touhoulittlemaid.migration.MaidSavedData;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public abstract class MigrationStartupMixin {
    @Shadow private boolean stopped;
    @Shadow protected abstract void onServerExit();
    @Unique private boolean tlm$blockedBeforeWorldLoad;
    @Unique private MaidSavedData tlm$checkedMaidData;

    // Fabric 在这个调用之前发布 SERVER_STARTING。优先让任务、背包、服务端配置等先注册完。
    @Inject(method = "runServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;initServer()Z"), order = 1500, cancellable = true)
    private void tlm$checkPreparedCopy(CallbackInfo ci) {
        var server = (MinecraftServer) (Object) this;
        if (LegacyMigration.start(server)) {
            tlm$checkedMaidData = MaidSavedData.read(server);
            if (tlm$checkedMaidData != null) return;
        }
        // 还没有绑定端口、创建区块或加载玩家。照常关闭资源，不能走原版 initServer=false 的崩溃路径。
        tlm$blockedBeforeWorldLoad = true;
        server.halt(false);
        stopped = true;
        try {
            server.close();
        } finally {
            onServerExit();
        }
        ci.cancel();
    }

    // 在主世界发布、区块开始载入前交给原版缓存，避免重复解压以及覆盖联动模组后续写入。
    @ModifyExpressionValue(method = "createLevels", at = @At(value = "NEW", target = "net/minecraft/server/level/ServerLevel"))
    private ServerLevel tlm$installMaidData(ServerLevel level) {
        if (level.dimension() == Level.OVERWORLD && tlm$checkedMaidData != null) {
            tlm$checkedMaidData.install(level.getDataStorage());
            tlm$checkedMaidData = null;
        }
        return level;
    }

    @WrapOperation(method = "stopServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;saveAllChunks(ZZZ)Z"))
    private boolean tlm$keepRejectedCopyUnopened(MinecraftServer server, boolean silent, boolean flush,
                                                 boolean force, Operation<Boolean> original) {
        return !tlm$blockedBeforeWorldLoad && original.call(server, silent, flush, force);
    }
}
