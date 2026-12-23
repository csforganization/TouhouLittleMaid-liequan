package com.github.tartaricacid.touhoulittlemaid.util;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.data.BackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.data.StatsData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidBackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidItemManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import org.apache.commons.lang3.function.Consumers;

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
        // 一定要把女仆 home 设置为 false，避免后续放出后里面传送走的 bug
        maid.setHomeModeEnable(false);

        TagValueOutput valueOutput = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, maid.registryAccess());
        maid.saveWithoutId(valueOutput);
        CompoundTag maidTag = valueOutput.buildResult();

        maidTag.putString(TAG_ID, EntityMaid.ENTITY_ID.toString());
        tagEditor.accept(maidTag);

        var event = new MaidAndItemTransformEvent.ToItem(maid, stack, maidTag);
        MaidAndItemTransformEvent.TO_ITEM.invoker().onToItem(event);

        stack.set(InitDataComponent.MAID_INFO, CustomData.of(maidTag));
    }

    /** 只转换备份；由命令确认有空位后交付，不将携带库存的照片丢在地上。 */
    public static ItemStack createMaidPhoto(Level worldIn, CompoundTag data) {
        ValueInput input = TagValueInput.create(ProblemReporter.DISCARDING, worldIn.registryAccess(), data);
        Optional<Entity> optional = EntityType.create(input, worldIn, new EntitySpawnRequest(EntitySpawnReason.SPAWN_ITEM_USE, false));
        if (optional.isEmpty() || !(optional.get() instanceof EntityMaid maid)) {
            return ItemStack.EMPTY;
        }

        ItemStack photo = InitItems.PHOTO.getDefaultInstance();
        MaidItemStorageHelper.saveMaid(photo, maid, Consumers.nop());
        return photo;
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

        RegistryAccess access = maid.level().registryAccess();
        ValueInput input = TagValueInput.create(ProblemReporter.DISCARDING, access, maidTag);
        maid.load(input);
    }

    public static boolean isStoredMaid(CompoundTag data) {
        return EntityMaid.ENTITY_ID.toString().equals(data.getStringOr(TAG_ID, ""))
                && data.read(Entity.TAG_UUID, UUIDUtil.CODEC).isPresent();
    }

    public static boolean tryAddRestoredMaid(ServerLevel level, EntityMaid maid) {
        if (!maid.isAlive()) {
            return false;
        }
        // getEntityInAnyDimension 只能看到正在跟踪的实体。其他维度未跟踪的实体也可能已占用 UUID。
        for (ServerLevel dimension : level.getServer().getAllLevels()) {
            if (dimension.entityManager.isLoaded(maid.getUUID())) {
                return false;
            }
        }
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
        removeEmptyInventory(tag, MaidItemManager.MAID_INVENTORY_TAG);
        removeEmptyInventory(tag, MaidItemManager.MAID_BAUBLE_INVENTORY_TAG);
        removeEmptyInventory(tag, MaidItemManager.MAID_HIDE_INVENTORY_TAG);
        removeEmptyInventory(tag, MaidItemManager.MAID_TASK_INVENTORY_TAG);
        tag.getCompound(AttachmentTarget.NBT_ATTACHMENT_KEY).ifPresent(data -> {
            data.remove(BackpackData.KEY);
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
