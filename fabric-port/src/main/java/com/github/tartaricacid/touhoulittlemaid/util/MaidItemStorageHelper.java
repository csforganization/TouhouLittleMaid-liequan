package com.github.tartaricacid.touhoulittlemaid.util;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.data.BackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.data.StatsData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidBackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidItemManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyBackpack;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.MaidSnapshot;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import org.apache.commons.lang3.function.Consumers;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

import static net.minecraft.world.entity.Entity.TAG_ID;

public final class MaidItemStorageHelper {
    /**
     * 将女仆数据保存到物品中
     *
     * @param stack     物品
     * @param maid      女仆实体
     * @param tagEditor 用于编辑女仆数据的函数，比如胶片需要剔除部分内容
     */
    public static void saveMaid(ItemStack stack, EntityMaid maid, Consumer<CompoundTag> tagEditor) {
        trySaveMaid(stack, maid, tagEditor);
    }

    /** 转换成功前不交付物品、不改管理档案。原有 void 入口保留给联动，实际收容必须检查结果。 */
    public static boolean trySaveMaid(ItemStack stack, EntityMaid maid, Consumer<CompoundTag> tagEditor) {
        if (maid.legacyBlocked() || stack.getCount() != 1) return false;
        boolean film = stack.is(InitItems.FILM);
        if (!film && (!maid.isAlive() || !maid.getPassengers().isEmpty())) return false;
        boolean home = maid.isHomeModeEnable();
        var center = maid.getHomePosition();
        int radius = maid.getHomeRadius();
        boolean committed = false;
        try {
            // 收容后的快照应关闭 Home，失败时要连同工作中心、半径一起还原。
            maid.setHomeModeEnable(false);
            var original = MaidSnapshot.capture(maid, false);
            tagEditor.accept(original);
            if (!LegacyRecord.bounded(original)) return false;

            var edited = original.copy();
            var target = stack.copy();
            try {
                MaidAndItemTransformEvent.TO_ITEM.invoker().onToItem(new MaidAndItemTransformEvent.ToItem(maid, target, edited));
                if (!target.is(stack.getItem()) || target.getCount() != 1 || !LegacyRecord.bounded(edited)
                        || !sameIdentity(original, edited) || !sameInventory(original, edited)
                        || maid.level() instanceof ServerLevel server && !LegacyEncounter.validSnapshot(server, edited, film)) {
                    throw new IllegalArgumentException("Invalid maid snapshot after conversion");
                }
            } catch (RuntimeException | LinkageError | StackOverflowError failure) {
                LegacyEncounter.failed(original, failure);
                if (!film) return false;
                // 死亡时物品已移交墓碑，不能回滚死亡或使用回调留下的半成品。
                // 只保留回调前已执行 sanitizeFilmMaidData 的原件。
                if (maid.level() instanceof ServerLevel server && !LegacyEncounter.validSnapshot(server, original, true)) return false;
                target = stack.copy();
                edited = original;
            }
            stack.applyComponents(target.getComponentsPatch());
            stack.set(InitDataComponent.MAID_INFO, CustomData.of(edited));
            if (maid.level() instanceof ServerLevel level && (maid.isAddedToLevel() || film)) {
                MaidArchive.get(level).stored(maid, stack, edited);
            }
            committed = true;
            return true;
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            LegacyEncounter.notificationFailed(maid, failure);
            return false;
        } finally {
            if (!committed) {
                maid.setHomeModeEnable(home);
                maid.setHomeTo(center, radius);
            }
        }
    }

    private static boolean sameInventory(CompoundTag before, CompoundTag after) {
        return Objects.equals(before.get(MaidItemManager.MAID_INVENTORY_TAG), after.get(MaidItemManager.MAID_INVENTORY_TAG))
                && Objects.equals(before.get(MaidItemManager.MAID_BAUBLE_INVENTORY_TAG), after.get(MaidItemManager.MAID_BAUBLE_INVENTORY_TAG))
                && Objects.equals(before.get(MaidItemManager.MAID_HIDE_INVENTORY_TAG), after.get(MaidItemManager.MAID_HIDE_INVENTORY_TAG))
                && Objects.equals(before.get(MaidItemManager.MAID_TASK_INVENTORY_TAG), after.get(MaidItemManager.MAID_TASK_INVENTORY_TAG))
                && Objects.equals(before.get(LivingEntity.TAG_EQUIPMENT), after.get(LivingEntity.TAG_EQUIPMENT))
                && Objects.equals(before.get(MaidBackpackManager.STATE_TAG), after.get(MaidBackpackManager.STATE_TAG))
                && Objects.equals(before.get("CookingJobs"), after.get("CookingJobs"));
    }

    /** 只转换备份；由命令确认有空位后交付，不将携带库存的照片丢在地上。 */
    public static ItemStack createMaidPhoto(Level worldIn, CompoundTag data) {
        if (worldIn instanceof ServerLevel level && !LegacyEncounter.validSnapshot(level, data, false)) return ItemStack.EMPTY;
        try {
            ValueInput input = TagValueInput.create(ProblemReporter.DISCARDING, worldIn.registryAccess(), data);
            Optional<Entity> optional = EntityType.create(input, worldIn, new EntitySpawnRequest(EntitySpawnReason.SPAWN_ITEM_USE, false));
            if (optional.isEmpty() || !(optional.get() instanceof EntityMaid maid) || !maid.isAlive()
                    || !maid.getUUID().equals(LegacyRecord.uuid(data, Entity.TAG_UUID))) return ItemStack.EMPTY;

            ItemStack photo = InitItems.PHOTO.getDefaultInstance();
            if (!trySaveMaid(photo, maid, Consumers.nop())) return ItemStack.EMPTY;
            var output = photo.get(InitDataComponent.MAID_INFO);
            if (!photo.is(InitItems.PHOTO) || photo.getCount() != 1 || output == null) return ItemStack.EMPTY;
            var raw = LegacyRecord.source(output);
            if (worldIn instanceof ServerLevel level && (!LegacyEncounter.validSnapshot(level, raw, false)
                    || !sameIdentity(data, raw))) return ItemStack.EMPTY;
            return photo;
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            LegacyEncounter.failed(data, failure);
            return ItemStack.EMPTY;
        }
    }

    /**
     * 将 NBT 数据写入女仆实体中
     *
     * @param stack   存储女仆数据的物品，这里仅用于事件
     * @param maid    准备写入 NBT 的女仆对象
     * @param maidTag 准备写入的 NBT
     */
    public static void loadMaid(ItemStack stack, EntityMaid maid, CompoundTag maidTag) {
        var event = new MaidAndItemTransformEvent.ToMaid(maid, stack, maidTag);
        MaidAndItemTransformEvent.TO_MAID.invoker().onToMaid(event);

        apply(maid, maidTag);
    }

    private static void apply(EntityMaid maid, CompoundTag maidTag) {
        RegistryAccess access = maid.level().registryAccess();
        ValueInput input = TagValueInput.create(ProblemReporter.DISCARDING, access, maidTag);
        maid.load(input);
    }

    private static boolean sameIdentity(CompoundTag before, CompoundTag after) {
        var id = LegacyRecord.uuid(before, Entity.TAG_UUID);
        var owner = LegacyRecord.uuid(before, "Owner");
        return id != null && owner != null && id.equals(LegacyRecord.uuid(after, Entity.TAG_UUID))
                && owner.equals(LegacyRecord.uuid(after, "Owner"))
                && before.getLongOr(MaidArchive.GENERATION, 0) == after.getLongOr(MaidArchive.GENERATION, 0)
                && before.getLongOr(MaidArchive.REVISION, 0) == after.getLongOr(MaidArchive.REVISION, 0);
    }

    /** 仅在 ready 完成预检后使用。转换事件和附件解码均有可能失败，临时实体绝不入场。 */
    public static boolean tryLoadMaid(ItemStack stack, EntityMaid maid, CompoundTag tag) {
        var id = LegacyRecord.uuid(tag, Entity.TAG_UUID);
        var owner = LegacyRecord.uuid(tag, "Owner");
        if (id == null || owner == null) return false;
        try {
            if (!(maid.level() instanceof ServerLevel level)) return false;
            var source = stack.get(InitDataComponent.MAID_INFO);
            if (source == null) return false;
            var before = LegacyRecord.source(source);
            // 扩展只能写副本，异常时不消耗玩家手中的原件。回调后再检查身份和将被实际读取的字段。
            var inventory = stack.is(InitItems.FILM) ? tag.copy() : before;
            var event = new MaidAndItemTransformEvent.ToMaid(maid, stack.copy(), tag);
            MaidAndItemTransformEvent.TO_MAID.invoker().onToMaid(event);
            if (!sameIdentity(before, tag) || before.contains(LegacyEncounter.CONVERTED) != tag.contains(LegacyEncounter.CONVERTED)
                    || !LegacyEncounter.validSnapshot(level, tag, stack.is(InitItems.FILM))
                    || !sameInventory(inventory, tag)) return false;
            apply(maid, tag);
            if (!id.equals(maid.getUUID()) || maid.getOwnerReference() == null
                    || !owner.equals(maid.getOwnerReference().getUUID()) || maid.legacyBlocked()) return false;
            // 联动可能能读取旧附件却无法重新写出。此时不能消耗手中的唯一原件。
            return sameIdentity(before, MaidSnapshot.capture(maid, false));
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            LegacyEncounter.failed(tag, failure);
            return false;
        }
    }

    public static boolean isStoredMaid(CompoundTag data) {
        return EntityMaid.ENTITY_ID.toString().equals(data.getStringOr(TAG_ID, ""))
                && LegacyRecord.uuid(data, Entity.TAG_UUID) != null;
    }

    public static boolean tryAddRestoredMaid(ServerLevel level, EntityMaid maid) {
        if (!maid.isAlive() || maid.legacyBlocked()) {
            return false;
        }
        // getEntityInAnyDimension 只能看到正在跟踪的实体。其他维度未跟踪的实体也可能已占用 UUID。
        if (LegacyRecord.occupied(level, maid.getUUID())) return false;
        // 已经卸载的有主女仆不再占用原版登记表，仍须查世界索引。
        MaidWorldData data = MaidWorldData.get(level);
        if (data != null && data.containsMaid(maid.getUUID())) {
            return false;
        }
        return level.addFreshEntity(maid);
    }

    /**
     * 胶片化时，需要删除的 tag 数据
     */
    public static void sanitizeFilmMaidData(CompoundTag tag) {
        tag.remove(MaidBackpackManager.STATE_TAG);
        tag.remove("CookingJobs");
        tag.remove("MaidActiveConsumption");
        tag.remove("MaidBucketHand");
        // 原工具和手中物品已交给墓碑，复活后不能用旧工作槽或借用地址处理新装备。
        tag.remove("MaidWorkGrip");
        tag.remove("CookingUtensils");
        removeEmptyInventory(tag, MaidItemManager.MAID_INVENTORY_TAG);
        removeEmptyInventory(tag, MaidItemManager.MAID_BAUBLE_INVENTORY_TAG);
        removeEmptyInventory(tag, MaidItemManager.MAID_HIDE_INVENTORY_TAG);
        removeEmptyInventory(tag, MaidItemManager.MAID_TASK_INVENTORY_TAG);
        tag.getCompound(AttachmentTarget.NBT_ATTACHMENT_KEY).ifPresent(data -> {
            data.remove(BackpackData.KEY);
            // 旧版死亡时液体随背包物品交给墓碑，胶片残留的附件不能再次兑付。
            data.remove(LegacyBackpack.KEY);
            // 经验已作为经验球掉落；保留好感等字段，不能删除整个 stats 附件。
            data.getCompound(StatsData.TYPE.identifier().toString()).ifPresent(stats -> stats.putInt("experience", 0));
        });

        tag.remove(Entity.TAG_POS);
        tag.remove(Entity.TAG_MOTION);
        tag.remove(Entity.TAG_FALL_DISTANCE);
        tag.remove(Entity.TAG_FIRE);
        tag.remove(Entity.TAG_AIR);
        tag.remove(Entity.TAG_PASSENGERS);

        tag.remove(LivingEntity.TAG_EQUIPMENT);
        tag.remove(LivingEntity.TAG_HEALTH);
        tag.remove(LivingEntity.TAG_HURT_TIME);
        tag.remove(LivingEntity.TAG_DEATH_TIME);
        //tag.remove(LivingEntity.TAG_HURT_BY_TIMESTAMP);

        tag.remove(Leashable.LEASH_TAG);

        tag.remove("TicksFrozen");
        tag.remove("HasVisualFire");
        tag.remove("active_effects"); // LivingEntity.TAG_ACTIVE_EFFECTS
    }

    private static void removeEmptyInventory(CompoundTag tag, String key) {
        // 旧胶片可能仍保存着因黑名单变更而未交给墓碑的物品。只剔除确认已搬空的槽表。
        tag.getCompound(key).flatMap(inventory -> inventory.getList("stacks"))
                .filter(stacks -> stacks.stream().allMatch(slot -> slot instanceof CompoundTag item && item.isEmpty()))
                .ifPresent(stacks -> tag.remove(key));
    }
}
