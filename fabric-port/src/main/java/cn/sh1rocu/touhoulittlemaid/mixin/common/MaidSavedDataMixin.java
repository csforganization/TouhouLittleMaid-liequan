package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.migration.MaidSavedData;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

@Mixin(SavedDataStorage.class)
public abstract class MaidSavedDataMixin {
    @Shadow @Final private Map<SavedDataType<?>, Optional<SavedData>> cache;
    @Shadow private CompletableFuture<?> pendingWriteFuture;
    @Unique private volatile boolean tlm$retryLocations;
    @Unique private volatile boolean tlm$retryArchive;

    // 原版在排队前已清除脏标记。包括建目录失败在内，只让 IO 线程通知，不在该线程访问游戏数据。
    @Inject(method = "tryWrite", at = @At(value = "INVOKE",
            target = "Lorg/slf4j/Logger;error(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V"))
    private void tlm$rememberFailure(SavedDataType<?> type, CompoundTag data, CallbackInfo ci) {
        if (!TouhouLittleMaid.MOD_ID.equals(type.id().getNamespace())) return;
        if (type == MaidWorldData.factory()) tlm$retryLocations = true;
        if (type == MaidArchive.factory()) tlm$retryArchive = true;
    }

    // 在下一次正常保存时重新编码当前表，不能重放失败时的旧快照。
    @Inject(method = "collectDirtyTagsToSave", at = @At("HEAD"))
    private void tlm$retryTables(CallbackInfoReturnable<Map<SavedDataType<?>, CompoundTag>> cir) {
        if (tlm$retryLocations) {
            tlm$retryLocations = false;
            cache.getOrDefault(MaidWorldData.factory(), Optional.empty()).ifPresent(SavedData::setDirty);
        }
        if (tlm$retryArchive) {
            tlm$retryArchive = false;
            cache.getOrDefault(MaidArchive.factory(), Optional.empty()).ifPresent(SavedData::setDirty);
        }
    }

    // 无新改动时原版 scheduleSave 会返回已完成的 future。关服或同步保存前须先知道上批是否失败。
    @Inject(method = "saveAndJoin", at = @At("HEAD"))
    private void tlm$finishPendingTables(CallbackInfo ci) {
        if (!pendingWriteFuture.isDone()
                && (cache.containsKey(MaidWorldData.factory()) || cache.containsKey(MaidArchive.factory()))) {
            pendingWriteFuture.join();
        }
    }

    // 仍在原版异步写盘线程执行。只改变两份女仆表的最终落盘路径。
    @WrapOperation(method = "tryWrite", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/nio/file/Path;)V"))
    private void tlm$replaceMaidTable(CompoundTag data, Path target, Operation<Void> write,
                                      SavedDataType<?> type, CompoundTag original) throws IOException {
        if (!TouhouLittleMaid.MOD_ID.equals(type.id().getNamespace())
                || type != MaidWorldData.factory() && type != MaidArchive.factory()) {
            write.call(data, target);
            return;
        }
        try {
            MaidSavedData.replace(target, path -> write.call(data, path));
            if (type == MaidWorldData.factory()) tlm$retryLocations = false;
            else tlm$retryArchive = false;
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            throw new IOException("Cannot save maid table (" + failure.getClass().getSimpleName() + ")");
        }
    }
}
