package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.MaidSnapshot;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.entity.ChunkEntities;
import net.minecraft.world.level.entity.EntityPersistentStorage;
import cn.sh1rocu.touhoulittlemaid.api.extension.IEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Consumer;
import java.util.stream.Stream;

@Mixin(PersistentEntitySectionManager.class)
public class PersistentEntitySectionManagerMixin {
    // 只标记原版实体区块实际写出的作用域，包含骑在船或其他实体上的女仆。
    // 命令、跨维复制、备份和收容均不能把失败的局部资料当成一个正常副本。
    @WrapOperation(method = "storeChunkSections", require = 2, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/entity/EntityPersistentStorage;storeEntities(Lnet/minecraft/world/level/entity/ChunkEntities;)V"))
    private void tlm$writingEntities(EntityPersistentStorage<?> storage, ChunkEntities<?> entities, Operation<Void> save) {
        if (entities.isEmpty()) save.call(storage, entities);
        else MaidSnapshot.storeChunk(() -> save.call(storage, entities));
    }

    // 原版按实体的实时坐标选保存区块。坏坐标只临时定位到来源区块，写盘仍保留原始坐标。
    @WrapOperation(method = "processPendingLoads", at = @At(value = "INVOKE",
            target = "Ljava/util/stream/Stream;forEach(Ljava/util/function/Consumer;)V"))
    private void tlm$keepSuspendedInSourceChunk(Stream<EntityAccess> stream, Consumer<EntityAccess> add,
                                               Operation<Void> original, @Local ChunkEntities<?> batch) {
        Consumer<EntityAccess> checked = access -> {
            if (access instanceof EntityMaid maid && maid.legacyBlocked()
                    || access instanceof EntityTombstone grave && grave.legacyBlocked()) {
                var entity = (Entity) access;
                var pos = batch.getPos();
                if (!entity.isPassenger() && !entity.chunkPosition().equals(pos)) {
                    entity.setPos(pos.getMiddleBlockX() + 0.5, entity.getY(), pos.getMiddleBlockZ() + 0.5);
                    entity.setOldPosAndRot();
                }
            }
            add.accept(access);
        };
        original.call(stream, checked);
    }

    @Inject(method = "addEntity", at = @At("HEAD"), cancellable = true)
    private void tlm$rejectSupersededMaid(EntityAccess access, boolean loaded, CallbackInfoReturnable<Boolean> cir) {
        if (access instanceof EntityMaid maid && maid.level() instanceof ServerLevel server) {
            // 先排除已登记身份的故障副本。普通旧记录仍需先判断是否已被主动召回或删除。
            if (loaded && maid.heldAfterWriteFailure() && LegacyRecord.occupied(server, maid.getUUID())) {
                maid.holdDuplicate();
            } else if (!MaidArchive.get(server).admit(maid)) {
                cir.setReturnValue(false);
            } else if (loaded && !maid.heldAfterWriteFailure() && LegacyRecord.occupied(server, maid.getUUID())) {
                maid.holdDuplicate();
            }
        } else if (access instanceof EntityTombstone tombstone && tombstone.level() instanceof ServerLevel server) {
            tombstone.finishWorldLoad(loaded && LegacyRecord.occupied(server, tombstone.getUUID()));
            if (!tombstone.legacyBlocked() && !MaidArchive.get(server).prepare(tombstone)) cir.setReturnValue(false);
        }
    }

    // 新实体和读档都走这里。可见区段的实体已收到 onTrackingStart，隐藏区段没有此回调。
    @Inject(method = "addEntity", at = @At("RETURN"))
    private void tlm$addedToWorld(EntityAccess access, boolean loaded, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() || !(access instanceof Entity entity) || entity.isRemoved()) return;
        if (access instanceof IEntity tracked && !tracked.isAddedToLevel()) tracked.onAddedToLevel();
        if (loaded || entity instanceof net.minecraft.world.entity.item.ItemEntity) {
            LegacyEncounter.admitted(entity, loaded);
        }
    }
}
