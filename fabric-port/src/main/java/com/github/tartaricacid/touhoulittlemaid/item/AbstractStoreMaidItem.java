package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent;
import cn.sh1rocu.touhoulittlemaid.api.extension.IItemEntity;
import com.github.tartaricacid.touhoulittlemaid.entity.data.ProfileData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.tooltip.ItemMaidTooltip;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;
import java.util.UUID;

import static net.minecraft.world.entity.Entity.TAG_CUSTOM_NAME;

public abstract class AbstractStoreMaidItem extends Item implements IItemEntity {
    private static final String MAID_OWNER = "Owner";

    public AbstractStoreMaidItem(Properties properties) {
        super(properties);
    }

    @Override
    public boolean tlm$onEntityItemUpdate(ItemStack stack, ItemEntity entity) {
        protectDrop(entity);
        return IItemEntity.super.tlm$onEntityItemUpdate(stack, entity);
    }

    static void protectDrop(ItemEntity entity) {
        if (entity.getAge() > -32768) {
            entity.setUnlimitedLifetime();
        }
        if (!entity.isCurrentlyGlowing()) {
            entity.setGlowingTag(true);
        }
        if (!entity.isInvulnerable()) {
            entity.setInvulnerable(true);
        }
        Vec3 position = entity.position();
        int minY = entity.level.getMinY();
        if (position.y < minY) {
            entity.setNoGravity(true);
            entity.setDeltaMovement(Vec3.ZERO);
            entity.setPos(position.x, minY, position.z);
        }
    }

    @Override
    public Optional<TooltipComponent> getTooltipImage(ItemStack stack) {
        CustomData maidInfo = stack.get(InitDataComponent.MAID_INFO);
        if (maidInfo == null) {
            return Optional.empty();
        }

        CompoundTag tag = LegacyRecord.source(maidInfo);
        try {
            String modelId = ProfileData.directGetModelId(tag);
            if (modelId.length() > 32767 || Identifier.tryParse(modelId) == null
                    || tag.contains(TAG_CUSTOM_NAME) && !LegacyRecord.bounded(tag.get(TAG_CUSTOM_NAME))) return Optional.empty();
            var customName = tag.contains(TAG_CUSTOM_NAME)
                    ? ComponentSerialization.CODEC.parse(NbtOps.INSTANCE, tag.get(TAG_CUSTOM_NAME)).result().orElse(null) : null;
            return Optional.of(new ItemMaidTooltip(modelId, customName));
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            return Optional.empty();
        }
    }

    public InteractionResult spawnFromStore(UseOnContext context, Player player, Level worldIn, EntityMaid maid, Runnable runnable) {
        if (!(worldIn instanceof ServerLevel level)) {
            return InteractionResult.SUCCESS;
        }
        ItemStack stack = context.getItemInHand();
        CustomData compoundData = stack.get(InitDataComponent.MAID_INFO);
        if (compoundData == null) {
            player.sendSystemMessage(Component.translatable("message.touhou_little_maid.photo.have_no_nbt_data"));
            return InteractionResult.FAIL;
        }

        CompoundTag maidCompound = LegacyRecord.source(compoundData);
        UUID ownerUid = LegacyRecord.uuid(maidCompound, MAID_OWNER);
        if (ownerUid == null || !MaidItemStorageHelper.isStoredMaid(maidCompound)) {
            player.sendSystemMessage(Component.translatable("message.touhou_little_maid.maid.restore_failed"));
            return InteractionResult.FAIL;
        }
        // 照片可以交给别人代放；归属仍从原数据恢复。魂符只能由主人释放。
        if (!stack.is(InitItems.PHOTO) && !player.getUUID().equals(ownerUid)) {
            MutableComponent msg = Component
                    .translatable("tooltips.touhou_little_maid.smart_slab.not_your_maid")
                    .withStyle(ChatFormatting.DARK_RED);
            player.sendSystemMessage(msg);
            return InteractionResult.FAIL;
        }

        if (!LegacyEncounter.ready(level, stack, player)) return InteractionResult.FAIL;
        var copy = stack.get(InitDataComponent.MAID_INFO).copyTag();
        if (!MaidItemStorageHelper.tryLoadMaid(stack, maid, copy)) {
            player.sendSystemMessage(Component.translatable("message.touhou_little_maid.maid.restore_failed"));
            return InteractionResult.FAIL;
        }
        maid.snapTo(context.getClickedPos().above(), 0, 0);
        if (!MaidItemStorageHelper.tryAddRestoredMaid(level, maid)) {
            player.sendSystemMessage(Component.translatable("message.touhou_little_maid.maid.restore_failed"));
            return InteractionResult.FAIL;
        }

        notifyReleased(maid, stack);
        maid.spawnExplosionParticle();
        maid.playSound(SoundEvents.PLAYER_SPLASH, 1.0F, worldIn.getRandom().nextFloat() * 0.1F + 0.9F);

        runnable.run();
        return InteractionResult.SUCCESS;
    }

    /** 女仆已入世，载体尚未消耗。外观通知失败也不能让同一份载体再次放出。 */
    static void notifyReleased(EntityMaid maid, ItemStack carrier) {
        try {
            MaidAndItemTransformEvent.AFTER_RELEASE.invoker().accept(maid, carrier);
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            LegacyEncounter.notificationFailed(maid, failure);
        }
    }
}
