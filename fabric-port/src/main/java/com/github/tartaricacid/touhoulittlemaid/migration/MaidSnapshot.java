package com.github.tartaricacid.touhoulittlemaid.migration;

import cn.sh1rocu.touhoulittlemaid.mixin.accessor.TagValueOutputAccessor;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidItemManager;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.UUID;
import java.util.function.Consumer;

/** 档案、备份与收容只有完整写入才可提交。不保留诊断正文，避免泄漏物品或聊天内容。 */
public final class MaidSnapshot implements ProblemReporter {
    private static final ThreadLocal<MaidSnapshot> CURRENT = new ThreadLocal<>();
    private static final MaidSnapshot CHUNK = new MaidSnapshot(true);
    private final boolean world;
    private boolean failed;

    private MaidSnapshot(boolean world) {
        this.world = world;
    }

    @Override
    public ProblemReporter forChild(PathElement path) {
        return this;
    }

    @Override
    public void report(Problem problem) {
        failed = true;
    }

    /** 部分联动只返回编码错误。占位可以保留槽号，但不能冒充成功写出。 */
    public static void itemFailed() {
        var writing = CURRENT.get();
        if (writing != null && writing != CHUNK) writing.failed = true;
    }

    public static void storeChunk(Runnable store) {
        var outer = CURRENT.get();
        CURRENT.set(CHUNK);
        try {
            store.run();
        } finally {
            restore(outer);
        }
    }

    private static void restore(MaidSnapshot outer) {
        if (outer == null) CURRENT.remove();
        else CURRENT.set(outer);
    }

    public static boolean writingWorld(ValueOutput output) {
        var scope = CURRENT.get();
        return scope != null && scope.world && output instanceof TagValueOutputAccessor target
                && target.tlm$getOutput().contains(Entity.TAG_ID);
    }

    // 原版把任意 Throwable 包装成 ReportedException。内存耗尽等 VM 级错误不能继续尝试写盘。
    private static void checkFatal(Throwable failure) {
        for (int n = 0; n < 32 && failure != null; n++, failure = failure.getCause()) {
            if (failure instanceof VirtualMachineError fatal && !(fatal instanceof StackOverflowError)) throw fatal;
        }
    }

    /** 单独取回仍可编码的部分。一次失败不能阻止其他背包和装备格。 */
    public static void attempt(Runnable save) {
        try {
            save.run();
        } catch (RuntimeException | LinkageError | StackOverflowError error) {
            checkFatal(error);
            itemFailed();
        }
    }

    private static boolean location(Entity entity, ListTag pos) {
        // 原版保存乘客时采用载具的 X/Z 和乘客自己的 Y。
        var base = entity.getVehicle();
        if (base == null) base = entity;
        return LegacyRecord.position(pos) && pos.getDoubleOr(0, Double.NaN) == base.getX()
                && pos.getDoubleOr(1, Double.NaN) == entity.getY()
                && pos.getDoubleOr(2, Double.NaN) == base.getZ();
    }

    private static boolean equipment(EntityMaid maid, CompoundTag data) {
        var value = data.get("equipment");
        if (value != null && !(value instanceof CompoundTag)) return false;
        var slots = (CompoundTag) value;
        for (var slot : EquipmentSlot.VALUES) {
            var item = slot == EquipmentSlot.MAINHAND ? maid.equippedMainHand() : maid.getItemBySlot(slot);
            if (!ItemStacksResourceHandler.matchesSavedItem(item, slots == null ? null : slots.get(slot.getName()))) {
                return false;
            }
        }
        return true;
    }

    // 不重复编码物品。先检查可能被回调悄悄替换或清掉的必要字段，包括实际保存的位置和各表长度。
    private static boolean complete(Entity entity, CompoundTag data) {
        if (!entity.getUUID().equals(LegacyRecord.uuid(data, Entity.TAG_UUID))
                || !location(entity, data.getListOrEmpty(Entity.TAG_POS))
                || data.contains(LegacyRecord.WRITE_FAILURE) || data.contains(LegacyRecord.DUPLICATE)
                || data.contains(Entity.TAG_ID) && !data.getStringOr(Entity.TAG_ID, "")
                .equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString())) {
            return false;
        }
        if (entity instanceof EntityMaid maid) {
            var owner = maid.getOwnerReference();
            if (owner == null ? data.contains("Owner") : !owner.getUUID().equals(LegacyRecord.uuid(data, "Owner"))) {
                return false;
            }
            if (!LegacyRecord.counter(data, MaidArchive.GENERATION) || !LegacyRecord.counter(data, MaidArchive.REVISION)
                    || data.getLongOr(MaidArchive.GENERATION, 0) != maid.archiveGeneration
                    || data.getLongOr(MaidArchive.REVISION, 0) != maid.archiveRevision
                    || !(data.get("MaidAutomation") instanceof CompoundTag)) return false;
            var items = maid.getItemManager();
            if (!items.getMaidInv().matchesSavedSlots(data.get(MaidItemManager.MAID_INVENTORY_TAG))
                    || !items.getMaidBauble().matchesSavedSlots(data.get(MaidItemManager.MAID_BAUBLE_INVENTORY_TAG))
                    || !items.getTaskInv().matchesSavedSlots(data.get(MaidItemManager.MAID_TASK_INVENTORY_TAG))
                    || !items.getHideInv().matchesSavedSlots(data.get(MaidItemManager.MAID_HIDE_INVENTORY_TAG))
                    || !equipment(maid, data)) return false;
        } else if (entity instanceof EntityTombstone grave) {
            if (!grave.getOwnerId().equals(LegacyRecord.uuid(data, "OwnerId"))
                    || !grave.getItems().matchesSavedSlots(data.get("TombstoneItems"))) return false;
            if (grave.maidId() == null ? data.contains("MaidId")
                    : !grave.maidId().equals(LegacyRecord.uuid(data, "MaidId"))
                    || !LegacyRecord.integer(data.get(MaidArchive.GENERATION), grave.maidGeneration(), grave.maidGeneration())) {
                return false;
            }
        }
        return LegacyRecord.bounded(data);
    }

    private boolean completeWrite(Entity entity, CompoundTag data) {
        if (failed) return false;
        try {
            return complete(entity, data);
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            checkFatal(failure);
            return false;
        }
    }

    /** 原版串行写乘客。中途异常会留下部分列表，后续乘客仍要逐个尝试。 */
    private void retainPassengers(Entity entity, CompoundTag written, CompoundTag held, boolean interrupted) {
        if (entity.getPassengers().isEmpty()) return;
        var seen = new HashSet<UUID>();
        var rows = written.getListOrEmpty(Entity.TAG_PASSENGERS);
        if (!rows.isEmpty()) {
            if (interrupted) held.putBoolean("PassengersIncomplete", true);
            for (var row : rows) {
                if (row instanceof CompoundTag saved) seen.add(LegacyRecord.uuid(saved, Entity.TAG_UUID));
            }
        }
        failed = false;
        for (var rider : entity.getPassengers()) {
            if (seen.contains(rider.getUUID())) continue;
            var child = TagValueOutput.createWithContext(this, entity.registryAccess());
            attempt(() -> rider.saveAsPassenger(child));
            var saved = child.buildResult();
            if (!saved.isEmpty()) rows.add(saved);
        }
        if (!rows.isEmpty()) written.put(Entity.TAG_PASSENGERS, rows);
        if (failed) held.putBoolean("PassengersIncomplete", true);
    }

    /** 挂起后仍可能被其他模组添加乘客。每位乘客独立写出，不重放原件中从未进场的旧树。 */
    static void saveNewPassengers(Entity parent, CompoundTag saved) {
        var outer = CURRENT.get();
        var reporter = new MaidSnapshot(true);
        var rows = new ListTag();
        boolean incomplete = saved.contains(Entity.TAG_PASSENGERS) && !(saved.get(Entity.TAG_PASSENGERS) instanceof ListTag);
        CURRENT.set(reporter);
        try {
            for (var rider : parent.getPassengers()) {
                reporter.failed = false;
                var child = TagValueOutput.createWithContext(reporter, parent.registryAccess());
                try {
                    if (!rider.saveAsPassenger(child)) continue;
                } catch (RuntimeException | LinkageError | StackOverflowError error) {
                    checkFatal(error);
                    reporter.failed = true;
                }
                var draft = child.buildResult();
                if (!reporter.completeWrite(rider, draft)) {
                    incomplete = true;
                    if (!draft.contains(Entity.TAG_UUID)) draft.store(Entity.TAG_UUID, UUIDUtil.CODEC, rider.getUUID());
                }
                rows.add(draft);
            }
        } finally {
            restore(outer);
        }
        if (rows.isEmpty()) return;
        if (!incomplete) {
            var before = saved.getListOrEmpty(Entity.TAG_PASSENGERS);
            before.addAll(rows);
            saved.put(Entity.TAG_PASSENGERS, before);
            return;
        }
        var held = saved.getCompoundOrEmpty(LegacyRecord.WRITE_FAILURE);
        var previous = saved.get(LegacyRecord.WRITE_FAILURE);
        if (previous != null && !(previous instanceof CompoundTag)) held.put("Previous", previous);
        var batch = new CompoundTag();
        batch.put(Entity.TAG_PASSENGERS, rows);
        String field = "AdditionalPassengers";
        for (int i = 1; held.contains(field) || held.contains(field + "Incomplete"); i++) {
            field = "AdditionalPassengers" + i;
        }
        HeldWriteData.preserve(held, field, batch);
        held.putBoolean("PassengersIncomplete", true);
        saved.put(LegacyRecord.WRITE_FAILURE, held);
    }

    /** 仅用于实际区块保存。健康记录只写一次，成功后转交原版。失败时不把半份数据发布为可用活体。 */
    public static void writeWorld(Entity entity, ValueOutput output, Consumer<ValueOutput> save,
                                  Consumer<ValueOutput> inventory) {
        var outer = CURRENT.get();
        var reporter = new MaidSnapshot(true);
        var draft = TagValueOutput.createWithContext(reporter, entity.registryAccess());
        var target = ((TagValueOutputAccessor) output).tlm$getOutput();
        CURRENT.set(reporter);
        try {
            attempt(() -> save.accept(draft));
            var written = draft.buildResult();
            if (reporter.completeWrite(entity, written)) {
                written.entrySet().forEach(entry -> target.put(entry.getKey(), entry.getValue()));
                return;
            }
            boolean interrupted = reporter.failed;
            var held = new CompoundTag();
            target.put(LegacyRecord.WRITE_FAILURE, held);
            target.store(Entity.TAG_UUID, UUIDUtil.CODEC, entity.getUUID());
            target.store(Entity.TAG_POS, Vec3.CODEC, entity.position());
            reporter.failed = false;
            if (entity instanceof EntityMaid maid) {
                if (maid.getOwnerReference() != null) {
                    target.store("Owner", UUIDUtil.CODEC, maid.getOwnerReference().getUUID());
                }
                target.putLong(MaidArchive.GENERATION, maid.archiveGeneration);
                target.putLong(MaidArchive.REVISION, maid.archiveRevision);
                if (entity.level() instanceof ServerLevel level) {
                    attempt(() -> MaidArchive.get(level).holdFailedWrite(maid, held));
                }
            } else if (entity instanceof EntityTombstone grave) {
                target.store("OwnerId", UUIDUtil.CODEC, grave.getOwnerId());
            }
            var stock = TagValueOutput.createWithContext(reporter, entity.registryAccess());
            attempt(() -> inventory.accept(stock));
            HeldWriteData.preserve(held, "Inventory", stock.buildResult());
            if (reporter.failed) held.putBoolean("InventoryIncomplete", true);
            reporter.retainPassengers(entity, written, held, interrupted);
            HeldWriteData.preserve(held, "Partial", written);
            TouhouLittleMaid.LOGGER.warn("Liequan isolated incomplete entity write {} in {} at {} for offline review",
                    entity.getUUID(), entity.level().dimension().identifier(), entity.blockPosition());
        } finally {
            restore(outer);
        }
    }

    public static CompoundTag capture(EntityMaid maid, boolean asPassenger) {
        if (maid.legacyBlocked()) throw new IllegalStateException("Held maid cannot create a snapshot");
        var outer = CURRENT.get();
        var reporter = new MaidSnapshot(false);
        CURRENT.set(reporter);
        try {
            var output = TagValueOutput.createWithContext(reporter, maid.registryAccess());
            if (asPassenger) {
                if (!maid.saveAsPassenger(output)) throw new IllegalStateException("Maid no longer writable");
            } else {
                maid.saveWithoutId(output);
            }
            var result = output.buildResult();
            if (reporter.failed || !complete(maid, result)) {
                throw new IllegalStateException("Incomplete maid snapshot");
            }
            result.putString(Entity.TAG_ID, EntityMaid.ENTITY_ID.toString());
            return result;
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            checkFatal(failure);
            throw failure;
        } finally {
            restore(outer);
        }
    }
}
