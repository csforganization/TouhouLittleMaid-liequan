package com.github.tartaricacid.touhoulittlemaid.entity.item;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import net.fabricmc.fabric.api.transfer.v1.item.PlayerInventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.UUID;

import static net.minecraft.network.syncher.EntityDataSerializers.COMPONENT;

public class EntityTombstone extends Entity {
    public static final Identifier ENTITY_ID = IdentifierUtil.modLoc("tombstone");
    public static final ResourceKey<EntityType<?>> ENTITY_KEY = ResourceKey.create(Registries.ENTITY_TYPE, ENTITY_ID);
    public static final EntityType<EntityTombstone> TYPE = EntityType
            .Builder.<EntityTombstone>of(EntityTombstone::new, MobCategory.MISC)
            .sized(0.8f, 1.2f)
            .clientTrackingRange(10)
            .build(ENTITY_KEY);

    private static final String OWNER_ID_TAG = "OwnerId";
    private static final String TOMBSTONE_ITEMS_TAG = "TombstoneItems";
    private static final String MAID_NAME_TAG = "MaidName";

    private static final EntityDataAccessor<Component> MAID_NAME = SynchedEntityData.defineId(EntityTombstone.class, COMPONENT);

    // 考虑其他模组会添加额外的存储内容，加之饰品模组拓展了数量，故将墓碑存储上限修改为 256 组
    private final ItemStacksResourceHandler items = new ItemStacksResourceHandler(256);

    // 墓碑标记所有者，避免其他玩家窃取物品
    private UUID ownerId = Util.NIL_UUID;

    public EntityTombstone(EntityType<?> entityTypeIn, Level level) {
        super(entityTypeIn, level);
    }

    public EntityTombstone(Level level, UUID ownerId, Vec3 pos) {
        this(TYPE, level);
        this.ownerId = ownerId;
        this.setPos(pos);
    }

    public void insertItem(ItemStack item) {
        ItemsUtil.insertItemStacked(this.items, item, false, null);
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 position) {
        ItemStack itemInHand = player.getItemInHand(hand);

        // 只能主手触发
        if (hand != InteractionHand.MAIN_HAND || isRemoved()) {
            return InteractionResult.PASS;
        }
        // 归属和物品只在服务端保存。客户端等待服务端确认后再移除墓碑。
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }

        // 主人转换工具可以收回墓碑
        if (player.getUUID().equals(this.ownerId) || itemInHand.is(InitItems.OWNER_CONVERSION_TOOL)) {
            if (!transferItems(player)) {
                player.sendSystemMessage(Component.translatable("message.touhou_little_maid.tombstone.player_inventory_full.1"));
                player.sendSystemMessage(Component.translatable("message.touhou_little_maid.tombstone.player_inventory_full.2"));
                return InteractionResult.FAIL;
            }
            this.discard();
            return InteractionResult.SUCCESS;
        }

        Component displayName = InitItems.OWNER_CONVERSION_TOOL.getDefaultInstance().getDisplayName();
        player.sendSystemMessage(Component.translatable("message.touhou_little_maid.tombstone.not_yours.1"));
        player.sendSystemMessage(Component.translatable("message.touhou_little_maid.tombstone.not_yours.2").append(displayName));
        return super.interact(player, hand, position);
    }

    private boolean transferItems(Player player) {
        var inventory = PlayerInventoryStorage.of(player);
        boolean force = player.isSecondaryUseActive();
        // 同一事务累计占用空间。普通取回容不下整批时回滚两端，只有 Shift 允许溢出落地。
        try (Transaction tx = Transaction.openOuter()) {
            for (int i = 0; i < items.size(); i++) {
                var resource = items.getResource(i);
                if (resource.isBlank()) {
                    continue;
                }
                int amount = items.getAmountAsInt(i);
                if (items.extract(i, resource, amount, tx) != amount) {
                    return false;
                }
                if (force) {
                    inventory.offerOrDrop(resource, amount, tx);
                } else if (inventory.offer(resource, amount, tx) != amount) {
                    return false;
                }
            }
            tx.commit();
            return true;
        }
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(MAID_NAME, Component.empty());
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        input.read(OWNER_ID_TAG, UUIDUtil.CODEC).ifPresent(t -> this.ownerId = t);
        this.items.deserialize(input.childOrEmpty(TOMBSTONE_ITEMS_TAG));
        input.read(MAID_NAME_TAG, ComponentSerialization.CODEC).ifPresent(this::setMaidName);
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        output.store(OWNER_ID_TAG, UUIDUtil.CODEC, this.ownerId);
        this.items.serialize(output.child(TOMBSTONE_ITEMS_TAG));
        output.store(MAID_NAME_TAG, ComponentSerialization.CODEC, this.getMaidName());
    }

    @Override
    public void tick() {
        if (!this.level.isClientSide()) {
            this.checkBelowWorld();
        }
    }

    @Override
    public boolean skipAttackInteraction(Entity pEntity) {
        return true;
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource pSource, float pAmount) {
        return false;
    }

    @Override
    public void move(MoverType pType, Vec3 pPos) {
    }

    @Override
    public void push(Entity entity) {
    }

    @Override
    public void push(double pX, double pY, double pZ) {
    }

    @Override
    protected boolean repositionEntityAfterLoad() {
        return false;
    }

    @Override
    public void thunderHit(ServerLevel pLevel, LightningBolt pLightning) {
    }

    @Override
    public void refreshDimensions() {
    }

    @Override
    public void remove(RemovalReason reason) {
        if (reason.shouldDestroy()) {
            MaidWorldData maidWorldData = MaidWorldData.get(level);
            if (maidWorldData != null) {
                maidWorldData.removeTombstones(this);
            }
        }
        super.remove(reason);
    }

    @Override
    public boolean canCollideWith(Entity entity) {
        return false;
    }

    @Override
    public boolean isPickable() {
        return this.isAlive();
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public void setMaidName(@Nullable Component name) {
        if (name != null) {
            this.entityData.set(MAID_NAME, name);
        }
    }

    public Component getMaidName() {
        return this.entityData.get(MAID_NAME);
    }

    public ItemStacksResourceHandler getItems() {
        return items;
    }
}
