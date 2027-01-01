package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyMigration;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.migration.MaidSnapshot;
import cn.sh1rocu.touhoulittlemaid.api.extension.IEntity;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.client.render.MaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidEquipEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTickEvent;
import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.api.task.IRangedAttackTask;
import com.github.tartaricacid.touhoulittlemaid.client.entity.GeckoMaidEntity;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagEntity;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidBrain;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidUpdateActivityFromSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.control.MaidMoveControl;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.navigation.MaidPathNavigation;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleDataCollection;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleRegister;
import com.github.tartaricacid.touhoulittlemaid.entity.data.TaskData;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.Type;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.MaidFishingHook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.network.message.SendEffectPackage;
import com.github.tartaricacid.touhoulittlemaid.util.AirSpace;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.EntityTypeUtil;
import com.github.tartaricacid.touhoulittlemaid.world.backups.MaidBackupsManager;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import com.google.common.collect.Lists;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.monster.CrossbowAttackMob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.time.Duration;
import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.config.ServerConfig.MAID_AI_TIME_DEBUG;
import static com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidBrain.BRAIN_PROVIDER;
import static com.github.tartaricacid.touhoulittlemaid.inventory.handler.MaidBackpackHandler.BACKPACK_ITEM_SLOT;

public class EntityMaid extends MaidManagerHost implements IEntity, CrossbowAttackMob {
    public long archiveGeneration;
    public long archiveRevision;
    private boolean worldLoad;
    @Nullable private CompoundTag pendingLegacy;
    private boolean convertedCarrier;
    @Nullable private CompoundTag blockedLegacy;
    private boolean heldPassengers;

    public void expectWorldData() {
        worldLoad = true;
    }

    public boolean legacyBlocked() {
        return blockedLegacy != null;
    }

    public boolean heldAfterWriteFailure() {
        return blockedLegacy != null && blockedLegacy.contains(LegacyRecord.WRITE_FAILURE)
                && !blockedLegacy.contains(LegacyRecord.DUPLICATE);
    }

    /** 挂起实体不会加载主人及档案计数。只能凭保存的原始身份重建写入故障标记。 */
    public boolean failedWriteMatches(MaidArchive.Entry entry) {
        var raw = blockedLegacy;
        return raw != null && raw.get(LegacyRecord.WRITE_FAILURE) instanceof CompoundTag
                && entry.id().equals(LegacyRecord.uuid(raw, TAG_UUID))
                && entry.owner().equals(LegacyRecord.uuid(raw, "Owner"))
                && LegacyRecord.integer(raw.get(MaidArchive.GENERATION), entry.generation(), entry.generation())
                && LegacyRecord.integer(raw.get(MaidArchive.REVISION), entry.revision(), entry.revision());
    }

    public boolean fromConvertedCarrier() {
        return convertedCarrier;
    }

    public boolean hasMatchingWorldData(MaidArchive.Entry entry) {
        return pendingLegacy != null && !convertedCarrier && getOwnerReference() != null
                && entry.id().equals(getUUID()) && entry.owner().equals(getOwnerReference().getUUID())
                && entry.generation() == archiveGeneration && entry.revision() == archiveRevision;
    }

    /** 仅在服务端主线程的 UUID 登记前调用。冲突记录和无法读取的旧记录一样原样留存。 */
    public boolean blockConflictingLegacy() {
        if (pendingLegacy == null) return false;
        blockedLegacy = pendingLegacy;
        pendingLegacy = null;
        return true;
    }

    public void holdDuplicate() {
        if (blockedLegacy != null || blockConflictingLegacy()) {
            blockedLegacy = LegacyRecord.holdDuplicate(this, blockedLegacy);
        }
    }

    @Override
    public void load(ValueInput input) {
        boolean world = worldLoad;
        worldLoad = false;
        var raw = world ? LegacyRecord.source(input) : null;
        if (raw == null || !(level() instanceof ServerLevel server)) {
            super.load(input);
            return;
        }
        if (LegacyEncounter.valid(server, raw, false)) {
            // 只保留到区段管理器核实身份。即使是当前版本，也要能原样保存冲突记录。
            pendingLegacy = raw;
            try {
                super.load(input);
                return;
            } catch (RuntimeException | LinkageError | StackOverflowError failure) {
                LegacyEncounter.failed(raw, failure);
            }
        }
        pendingLegacy = null;
        heldPassengers = raw.contains(TAG_PASSENGERS);
        blockedLegacy = LegacyRecord.suspend(this, raw);
    }

    @Override
    public void saveWithoutId(ValueOutput output) {
        if (blockedLegacy != null && LegacyRecord.save(this, output, blockedLegacy, heldPassengers)) return;
        if (MaidSnapshot.writingWorld(output)) {
            MaidSnapshot.writeWorld(this, output, super::saveWithoutId, this::saveRecoveryInventory);
        } else {
            super.saveWithoutId(output);
        }
    }

    // 独立于出错的实体附加数据回调，分别保留仍能写出的背包、工作格和装备。
    private void saveRecoveryInventory(ValueOutput output) {
        MaidSnapshot.attempt(() -> itemManager.save(output));
        MaidSnapshot.attempt(() -> backpackManager.save(output));
        var slots = output.child("equipment");
        for (var slot : EquipmentSlot.values()) {
            MaidSnapshot.attempt(() -> {
                var item = slot == EquipmentSlot.MAINHAND ? equippedMainHand() : getItemBySlot(slot);
                if (!item.isEmpty()) slots.store(slot.getName(), ItemStack.CODEC, item);
            });
        }
    }

    // 原版 Fabric 的外观字段与 Showcase 的服务端授权库独立。保留值，但不据此伪造模型授权。
    @Nullable private LegacyLook legacyLook;

    private record LegacyLook(boolean enabled, String id, String texture, String name) {
        @Nullable
        static LegacyLook read(ValueInput input) {
            boolean enabled = input.getBooleanOr("IsYsmModel", false);
            String id = input.getStringOr("YsmModelId", "");
            String texture = input.getStringOr("YsmModelTexture", "");
            String name = input.getStringOr("YsmModelName", "");
            return enabled || !id.isEmpty() || !texture.isEmpty() || !name.isEmpty()
                    ? new LegacyLook(enabled, id, texture, name) : null;
        }

        void save(ValueOutput output) {
            output.putBoolean("IsYsmModel", enabled);
            output.putString("YsmModelId", id);
            output.putString("YsmModelTexture", texture);
            output.putString("YsmModelName", name);
        }
    }

    public static final Identifier ENTITY_ID = IdentifierUtil.modLoc("maid");
    public static final ResourceKey<EntityType<?>> ENTITY_KEY = ResourceKey.create(Registries.ENTITY_TYPE, ENTITY_ID);
    public static final EntityType<EntityMaid> TYPE = EntityType.
            Builder.<EntityMaid>of(EntityMaid::new, MobCategory.CREATURE)
            .sized(0.6f, 1.5f)
            .clientTrackingRange(10)
            .build(ENTITY_KEY);

    private boolean isAddedToLevel;
    @Nullable ItemStack workHand;
    int nextHandAction;

    @Override
    public ItemStack getItemBySlot(EquipmentSlot slot) {
        if (slot == EquipmentSlot.MAINHAND && workHand != null) return workHand;
        return super.getItemBySlot(slot);
    }

    /** 库存事务必须始终读原装备槽，不能把交互中已经取出的物品再算成库存。 */
    public ItemStack equippedMainHand() {
        return super.getItemBySlot(EquipmentSlot.MAINHAND);
    }

    /**
     * AI 超时检测
     */
    private static final long WARNING_TIME_NANOS = Duration.ofMillis(50L).toNanos();

    /**
     * 女仆默认同步数据
     */
    private static final EntityDataAccessor<Boolean> DATA_SYNC_INVULNERABLE = SynchedEntityData.defineId(EntityMaid.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<ItemStack> BACKPACK_ITEM_SHOW = SynchedEntityData.defineId(EntityMaid.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<ChatBubbleDataCollection> CHAT_BUBBLE = SynchedEntityData.defineId(EntityMaid.class, ChatBubbleRegister.INSTANCE);

    /**
     * 检查玩家是否正在打开女仆的 GUI 的标志位，打开 GUI 后女仆会暂停 Brain 的执行
     */
    public boolean guiOpening = false;
    /**
     * 女仆钓鱼实体的引用
     */
    public @Nullable MaidFishingHook fishing = null;
    /**
     * 女仆当前处于什么形态的渲染，是手办、雕像还是 GUI 内渲染等等
     */
    public MaidRenderState renderState = MaidRenderState.ENTITY;
    /**
     * 用于女仆 GUI 界面内的效果的渲染
     */
    private List<SendEffectPackage.EffectData> effects = Lists.newArrayList();

    protected EntityMaid(EntityType<EntityMaid> type, Level world) {
        super(type, world);
        // SynchedEntityData 默认值与初值共用引用。气泡会原地增删，不能连同新跟踪者的比较基准一起改。
        if (!world.isClientSide()) {
            this.entityData.set(CHAT_BUBBLE, ChatBubbleDataCollection.getEmptyCollection(), true);
        }
        super.initMaidManagers(this);

        this.moveControl = new MaidMoveControl(this);
        // 启用实体持久化，也许能解决难以复现的女仆实体丢失问题
        this.setPersistenceRequired();
    }

    public EntityMaid(Level worldIn) {
        this(TYPE, worldIn);
    }

    public static EntityDataAccessor<ChatBubbleDataCollection> getChatBubbleKey() {
        return CHAT_BUBBLE;
    }

    // Fabric:
    @SuppressWarnings("unchecked")
    @Override
    public @Nullable <A> A getAttached(AttachmentType<A> type) {
        if (this.level().isClientSide() && type == GeckoMaidEntity.TYPE && !this.hasAttached(type)) {
            GeckoMaidEntity<EntityMaid> attach = new GeckoMaidEntity<>(this);
            this.setAttached(GeckoMaidEntity.TYPE, attach);
            return (A) attach;
        }
        return super.getAttached(type);
    }

    @Override
    public <A> @Nullable A setAttached(AttachmentType<A> type, @Nullable A value) {
        A previous = super.setAttached(type, value);
        // /data 在实体重读完成后才写入 Fabric 附件。面板、指令和联动写入走同一个变更入口。
        if (type == TaskData.TYPE && taskManager != null && brain != null) {
            if (level() instanceof ServerLevel server) {
                taskManager.onTaskChanged(server, (TaskData) previous, (TaskData) value);
            } else if (animationManager != null && previous instanceof TaskData before
                    && (!(value instanceof TaskData after) || !before.taskId().equals(after.taskId()) || before.schedule() != after.schedule())) {
                // 首次同步任务、移动 Home 中心或调整半径不会打断正在显示的工作动作。
                animationManager.clearWorkItem();
            }
        }
        return previous;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        // Entity 在装备栏初始化前定义同步数据。部分模组的无敌判定需要先读取盔甲。
        builder.define(DATA_SYNC_INVULNERABLE, false);
        builder.define(BACKPACK_ITEM_SHOW, ItemStack.EMPTY);
        builder.define(CHAT_BUBBLE, ChatBubbleDataCollection.getEmptyCollection());
    }

    @Override
    protected PathNavigation createNavigation(Level levelIn) {
        return new MaidPathNavigation(this, levelIn);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Brain<EntityMaid> getBrain() {
        return (Brain<EntityMaid>) super.getBrain();
    }

    @Override
    protected Brain<? extends LivingEntity> makeBrain(Brain.Packed packedBrain) {
        Brain<EntityMaid> brain = BRAIN_PROVIDER.makeBrain(this, packedBrain);
        MaidBrain.registerBrainGoals(brain, this);
        return brain;
    }

    public void refreshBrain(ServerLevel serverWorldIn) {
        Brain<EntityMaid> oldBrain = this.getBrain();
        oldBrain.stopAll(serverWorldIn, this);
        this.brain = makeBrain(oldBrain.pack());
    }

    @Override
    protected void customServerAiStep(ServerLevel level) {
        boolean debugTiming = MAID_AI_TIME_DEBUG.get();
        long timeRecord = debugTiming ? Util.getNanos() : 0;

        // 当玩家打开女仆的 GUI 时，暂停女仆的 Brain 执行
        if (!guiOpening) {
            Profiler.get().push("maidBrain");
            this.getBrain().tick(level, this);
            Profiler.get().pop();
        }

        // 如果开启了 Debug 模式，此处会记录每次 AI 执行的时间
        // 超过 50ms 就会在控制台输出警告日志，方便开发者定位性能问题
        if (debugTiming) timeRecord = Util.getNanos() - timeRecord;
        if (timeRecord > WARNING_TIME_NANOS) {
            double timeMs = timeRecord / 1000000.0;
            BlockPos blockPos = this.blockPosition();
            String taskId = this.getTask().getUid().toString();
            int searchRange = this.getHomeRadius();
            TouhouLittleMaid.LOGGER.error(
                    "Maid's AI taking too long! Time: {} ms, Pos: ({},{},{}), Task ID: {}, Search Range: {}",
                    timeMs, blockPos.getX(), blockPos.getY(), blockPos.getZ(),
                    taskId, searchRange
            );
        }

        super.customServerAiStep(level);
    }

    @Override
    public void tick() {
        if (blockedLegacy != null) return;
        if (level() instanceof ServerLevel) taskManager.enforceDisabledTask();
        if (!MaidTickEvent.isTickCanceled(this)) {
            super.tick();
            this.getMaidBauble().tick(this);
        }

        if (this.level instanceof ServerLevel serverLevel) {
            if (getOwnerReference() != null) MaidArchive.get(serverLevel).tick(this);
            // 先扩为 long，避免大间隔乘法溢出和 abs(Integer.MIN_VALUE) 仍为负数。
            long interval = ServerConfig.MAID_BACKUP_INTERVAL_SECONDS.get() * 20L;
            long offset = Math.abs((long) this.getUUID().hashCode()) % interval;
            if (serverLevel.getGameTime() % interval == offset) {
                MaidBackupsManager.save(serverLevel.getServer(), this);
            }
        } else {
            animationManager.tickClient();
        }
    }

    @Override
    public void baseTick() {
        super.baseTick();

        this.backpackManager.tick();
        this.soundManager.tick();
        this.climbManager.tick();
        if (level().isClientSide()) this.particleManager.tick();
        this.miscManager.tick();
        this.gameManager.tick();
    }

    @Override
    public void rideTick() {
        super.rideTick();

        // 强制让女仆和骑乘的实体一个朝向，黑名单的除外
        Entity vehicle = this.getVehicle();
        if (vehicle != null && !vehicle.is(TagEntity.MAID_VEHICLE_ROTATE_BLOCKLIST)) {
            this.setYHeadRot(vehicle.getYRot());
            this.setYBodyRot(vehicle.getYRot());
        }
    }

    @Override
    public void aiStep() {
        super.aiStep();

        this.updateSwingTime();
        this.getNavigationManager().tick();

        if (!level.isClientSide()) {
            this.itemManager.mendEquipment();
            this.chatBubbleManager.tick();
            this.favorabilityManager.tick();
            this.taskManager.tick();
            this.combatManager.tick();
            this.combatManager.aiStep();
        }
    }

    @Override
    public InteractionResult mobInteract(Player playerIn, InteractionHand hand) {
        if (blockedLegacy != null) {
            playerIn.sendSystemMessage(Component.translatable("message.touhou_little_maid.migration.invalid"));
            return InteractionResult.FAIL;
        }
        return this.miscManager.mobInteract(playerIn, hand);
    }

    // 原版由附近的正常生物收集可推动的实体并计算挤压伤害，仅暂停本实体的 tick 无法隔离。
    @Override
    public boolean isPushable() {
        return blockedLegacy == null && super.isPushable();
    }

    @Override
    public boolean isAttackable() {
        return blockedLegacy == null && super.isAttackable();
    }

    @Override
    public boolean canBeSeenAsEnemy() {
        return blockedLegacy == null && super.canBeSeenAsEnemy();
    }

    @Override
    public boolean canBeHitByProjectile() {
        return blockedLegacy == null && super.canBeHitByProjectile();
    }

    @Override
    protected void pushEntities() {
        super.pushEntities();

        // 只有拾物模式开启，驯服状态下才可以捡起物品
        if (!level().isClientSide() && this.isPickup() && this.isTame()) {
            itemManager.pickupEntities();
        }
    }

    @Override
    public boolean isWithinMeleeAttackRange(LivingEntity target) {
        return combatManager.isWithinMeleeAttackRange(target);
    }

    @Override
    public boolean doHurtTarget(ServerLevel level, Entity target) {
        return combatManager.doHurtTarget(level, target, super::doHurtTarget);
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        return blockedLegacy == null && combatManager.hurtServer(level, source, amount, super::hurtServer);
    }

//    @Nullable
//    public Stack<DamageContainer> getDamageContainers() {
//        return this.damageContainers;
//    }

    @Override
    public float getDamageAfterArmorAbsorb(DamageSource damageSource, float damage) {
        return super.getDamageAfterArmorAbsorb(damageSource, damage);
    }

    @Override
    public float getDamageAfterMagicAbsorb(DamageSource damageSource, float damage) {
        return super.getDamageAfterMagicAbsorb(damageSource, damage);
    }

    @Override
    protected void actuallyHurt(ServerLevel level, DamageSource damageSrc, float damageAmount) {
        this.combatManager.actuallyHurt(level, damageSrc, damageAmount);
    }

    @Override
    protected void handlePortal() {
        if (this.level() instanceof ServerLevel) {
            // 独自接触传送门只避让。被抱时由主人完成跨维度传送，两种情况均推进冷却。
            this.processPortalCooldown();
            this.teleportManager.handlePortal();
        }
    }

    @Override
    public final boolean isAddedToLevel() {
        return this.isAddedToLevel;
    }

    @Override
    public void onAddedToLevel() {
        this.isAddedToLevel = true;
        if (blockedLegacy != null) return;
        if (this.level instanceof ServerLevel server) {
            // 区段可能从未开始跟踪就被保存并卸载，不能等 onTrackingEnd 才登记。
            // 在首次建档成功前保留原件，避免碰到只能读、不能重新序列化的旧附件。
            boolean hidden = server.getEntity(getUUID()) != this;
            try {
                if (pendingLegacy != null && isAlive() && LegacyEncounter.original(pendingLegacy, false)
                        && LegacyMigration.onEncounter(server.getServer())) LegacyEncounter.contents(server, this);
                MaidArchive.get(server).track(this, hidden);
            } catch (RuntimeException | LinkageError | StackOverflowError failure) {
                if (!blockConflictingLegacy()) throw failure;
                LegacyEncounter.snapshotFailed(this, failure);
            } finally {
                pendingLegacy = null;
            }
            if (blockedLegacy == null) updateMaidIndex(hidden);
        }
    }

    @Override
    public void onRemovedFromLevel() {
        this.isAddedToLevel = false;
        if (blockedLegacy != null) return;
        if (this.level instanceof ServerLevel server) {
            if (isAlive()) MaidArchive.get(server).track(this, true);
            updateMaidIndex(true);
        }
    }

    private void updateMaidIndex(boolean hidden) {
        if (getOwnerReference() == null) {
            return;
        }
        MaidWorldData data = MaidWorldData.get(this.level);
        if (data == null) {
            return;
        }
        if (hidden && isAlive()) {
            data.addInfo(this);
        } else {
            data.removeInfo(this);
        }
    }

    @Override
    public void die(DamageSource cause) {
        if (blockedLegacy == null) this.deathManager.die(cause, super::die);
    }

    public boolean isDead() {
        return this.dead;
    }

    @Override
    public void setChargingCrossbow(boolean isCharging) {
        this.animationManager.setChargingCrossbow(isCharging);
    }

    @Override
    public void onCrossbowAttackPerformed() {
        this.noActionTime = 0;
    }

    @Override
    @Nullable
    public LivingEntity getTarget() {
        // 实现 CrossbowAttackMob 接口中拿到目标实体的方法
        return this.brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
    }

    @Override
    public ItemStack getProjectile(ItemStack weaponStack) {
        // 弩在装载时的 tryLoadProjectiles 方法会从这里拿到需要装填的物品
        return this.combatManager.getProjectile(weaponStack);
    }

    @Override
    public void thunderHit(ServerLevel world, LightningBolt lightning) {
        super.thunderHit(world, lightning);
        this.miscManager.thunderHit(world, lightning);
    }

    @Override
    public void hurtArmor(DamageSource damageSource, float damage) {
        this.doHurtEquipment(
                damageSource, damage,
                EquipmentSlot.FEET, EquipmentSlot.LEGS,
                EquipmentSlot.CHEST, EquipmentSlot.HEAD
        );
    }

    @Override
    public void performRangedAttack(LivingEntity target, float distanceFactor) {
        this.combatManager.performRangedAttack(target, distanceFactor);
    }

    @Override
    public boolean wantsToAttack(LivingEntity target, @Nullable LivingEntity owner) {
        // 避免女仆攻击盔甲
        return target.getType() != EntityTypeUtil.armorStand();
    }

    @Override
    public boolean hasLineOfSight(Entity target) {
        if (target instanceof LivingEntity && level() instanceof ServerLevel server && getTask() instanceof IRangedAttackTask) {
            return combatManager.hasRangedSight(server, target);
        }
        return super.hasLineOfSight(target);
    }

    @Override
    public boolean canAttack(LivingEntity target) {
        if (this.getTask() instanceof IAttackTask attackTask) {
            return attackTask.canAttack(this, target);
        }
        return super.canAttack(target);
    }

    @Override
    public void addAdditionalSaveData(ValueOutput output) {
        super.addAdditionalSaveData(output);
        if (legacyLook != null) legacyLook.save(output);
        if (archiveGeneration != 0) output.putLong(MaidArchive.GENERATION, archiveGeneration);
        if (archiveRevision != 0) output.putLong(MaidArchive.REVISION, archiveRevision);

        this.statsManager.save(output);
        this.itemManager.save(output);
        this.backpackManager.save(output);
        this.deathManager.save(output);
        this.favorabilityManager.save(output);
        this.taskManager.save(output);
        this.killRecordManager.save(output);
        this.aiChatManager.save(output);
    }

    @Override
    public void readAdditionalSaveData(ValueInput input) {
        Brain<EntityMaid> previousBrain = this.getBrain();
        // 原地重读时父类会直接替换 Brain。先让旧行为在原 Brain 上释放瞄准、蓄力等状态。
        if (this.level() instanceof ServerLevel serverLevel) {
            previousBrain.stopAll(serverLevel, this);
        }
        super.readAdditionalSaveData(input);
        legacyLook = LegacyLook.read(input);
        convertedCarrier = input.getIntOr(LegacyEncounter.CONVERTED, 0) == 1;
        archiveGeneration = input.getLongOr(MaidArchive.GENERATION, 0);
        archiveRevision = input.getLongOr(MaidArchive.REVISION, 0);
        // 原版仅在读到 Brain 时重建行为。省略它的召唤也要绑定已加载的任务和日程附件。
        if (this.brain == previousBrain && this.level() instanceof ServerLevel) {
            this.brain = makeBrain(previousBrain.pack());
        }

        this.statsManager.read(input);
        this.itemManager.read(input);
        this.backpackManager.read(input);
        this.deathManager.read(input, pendingLegacy != null && LegacyEncounter.original(pendingLegacy, false));
        this.favorabilityManager.read(input);
        this.taskManager.read(input);
        this.killRecordManager.read(input);
        this.aiChatManager.read(input);
        // 星盘、背包容量和日程恢复后，只收好实物，绝不在读档时再次向水源取液。
        if (level() instanceof ServerLevel) {
            BucketHand.recover(this, input);
            WorkGrip.recover(this, input);
        }

        // 因为原版的无敌状态不会自动同步，故需要在这里手动设置同步
        this.setSyncInvulnerable(this.isInvulnerable());

        // 背包内的装饰栏有特殊渲染效果，需要手动同步到客户端
        ItemStack backpackItem = ItemUtil.getStack(itemManager.getMaidInv(), BACKPACK_ITEM_SLOT);
        this.setBackpackShowItem(backpackItem);
    }

    @Override
    protected void dropEquipment(ServerLevel level) {
        if (blockedLegacy == null) this.deathManager.dropEquipment(level);
    }

    @Override
    public void remove(RemovalReason reason) {
        if (blockedLegacy == null && reason == RemovalReason.DISCARDED && level() instanceof ServerLevel server && !isRemoved()) {
            MaidArchive.get(server).beforeDiscard(this);
        }
        if (blockedLegacy == null) this.deathManager.remove(reason);
        super.remove(reason);
    }

    void resumeConsumption(InteractionHand hand, int remaining) {
        // 恢复原版计时，不重放开始使用时的振动、饰品、治疗或好感事件。
        this.useItem = getItemInHand(hand);
        this.useItemRemaining = remaining;
        setLivingEntityFlag(LIVING_ENTITY_FLAG_OFF_HAND, hand == InteractionHand.OFF_HAND);
        setLivingEntityFlag(LIVING_ENTITY_FLAG_IS_USING, true);
    }

    @Override
    public void stopUsingItem() {
        // 正常喝完、主动中断和手中物品被替换都会走到这里。
        this.getSwimManager().resetEatBreatheItem();
        this.combatManager.resetCombatUse();
        super.stopUsingItem();
    }

    @Override
    protected void completeUsingItem() {
        boolean usingOffhand = getUsedItemHand() == InteractionHand.OFF_HAND;
        super.completeUsingItem();
        if (usingOffhand) {
            this.itemManager.backCurrentHandItemStack(this);
        }
    }

    @Override
    public void handleExtraItemsCreatedOnUse(ItemStack convertedStack) {
        this.itemManager.handleExtraItemsCreatedOnUse(convertedStack);
    }

    @Override
    protected boolean isAlwaysExperienceDropper() {
        return true;
    }

    @Override
    public int getBaseExperienceReward(ServerLevel level) {
        return this.getExperience();
    }

    @Override
    protected Component getTypeName() {
        return this.miscManager.getTypeName();
    }

    @Nullable
    @Override
    public SpawnGroupData finalizeSpawn(ServerLevelAccessor worldIn, DifficultyInstance difficultyIn,
                                        EntitySpawnReason reason, @Nullable SpawnGroupData spawnDataIn) {
        return this.miscManager.finalizeSpawn(worldIn, difficultyIn, reason, spawnDataIn);
    }

    @Override
    public void setItemSlot(EquipmentSlot slot, ItemStack stack) {
        super.setItemSlot(slot, stack);
        if (!this.level.isClientSide()) {
            MaidEquipEvent maidEquipEvent = new MaidEquipEvent(this, slot, stack);
            MaidEquipEvent.CALLBACK.invoker().post(maidEquipEvent);
        }
    }

    public boolean firstTick() {
        return this.firstTick;
    }

    @Override
    public void onEquipItem(EquipmentSlot slot, ItemStack oldItem, ItemStack newItem) {
        super.onEquipItem(slot, oldItem, newItem);
        this.itemManager.onEquipItem(slot, oldItem, newItem);
    }

    @Override
    public void playSound(SoundEvent soundEvent, float volume, float pitch) {
        if (this.soundManager.playSound(soundEvent, volume, pitch)) {
            return;
        }
        super.playSound(soundEvent, volume, pitch);
    }

    @Nullable
    @Override
    protected SoundEvent getAmbientSound() {
        return this.soundManager.getAmbientSound();
    }

    @Nullable
    @Override
    protected SoundEvent getHurtSound(DamageSource damageSourceIn) {
        return this.soundManager.getHurtSound(damageSourceIn);
    }

    @Nullable
    @Override
    protected SoundEvent getDeathSound() {
        return this.soundManager.getDeathSound();
    }

    @Override
    public float getVoicePitch() {
        return 1 + random.nextFloat() * 0.1F;
    }

    @Override
    public float getEyeHeight(Pose pose) {
        boolean sittingPose = isMaidInSittingPose();
        float multiply = sittingPose ? 0.65F : 0.85F;
        return this.getDimensions(pose).height() * multiply;
    }

    @Override
    public boolean canBeABaby() {
        // 没有幼年形态的女仆
        return false;
    }

    @Override
    @Nullable
    public AgeableMob getBreedOffspring(ServerLevel serverWorld, AgeableMob ageableMob) {
        // 没有幼年形态的女仆
        return null;
    }

    @Override
    public boolean isFood(ItemStack stack) {
        // 女仆不可繁殖
        return false;
    }

    public boolean canPathReach(BlockPos pos) {
        Path path = this.getNavigation().createPath(pos, 0);
        return path != null && path.canReach();
    }

    public boolean canPathReach(Entity entity) {
        Path path = this.getNavigation().createPath(entity, 0);
        return path != null && path.canReach();
    }

    /**
     * 给 MaidMeleeAttack 使用，用于判断当前任务是否能够近战
     * <p>
     * 如果返回 true，则表示当前是远程攻击，不是近战攻击
     */
    @Override
    public boolean canUseNonMeleeWeapon(ItemStack itemStack) {
        return getTask() instanceof IRangedAttackTask;
    }

    /**
     * 因为原版默认的攻击识别范围是固定死的 16 格，但是一些远程武器我们希望获得超视距打击
     * 通过修改此处来获得更远的攻击距离
     */
    public boolean canSee(LivingEntity target) {
        if (this.getTask() instanceof IRangedAttackTask rangedTask) {
            return rangedTask.canSee(this, target);
        }
        return BehaviorUtils.canSee(this, target);
    }

    /**
     * 实体搜索范围
     */
    public AABB searchDimension() {
        // 仅工作时，才搜索 task 的范围，避免性能压力
        if (this.getScheduleDetail() == Activity.WORK) {
            return this.getTask().searchDimension(this);
        }
        return TaskManager.getIdleTask().searchDimension(this);
    }

    /**
     * 实体搜索范围的水平范围值
     */
    public float searchRadius() {
        return this.getTask().searchRadius(this);
    }

    @Override
    protected void updateUsingItem(ItemStack usingItem) {
        if (this.itemManager.prepareUseTick(usingItem)) {
            super.updateUsingItem(usingItem);
        }
    }

    public void setUseItemRemainingTicks(int ticks) {
        this.useItemRemaining = ticks;
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        // 修正睡觉时渲染问题，默认 64 格内渲染
        double range = 64.0 * getViewScale();
        return distance < range * range;
    }

    @Override
    public void startSleeping(BlockPos pos) {
        super.startSleeping(pos);

        // 睡觉时自动满血，增加好感度，并触发睡觉成就
        this.setHealth(this.getMaxHealth());
        this.favorabilityManager.apply(Type.SLEEP);
        if (this.getOwner() instanceof ServerPlayer serverPlayer) {
            InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.MAID_SLEEP);
        }
    }

    public boolean isMaidInSittingPose() {
        return super.isInSittingPose();
    }

    @Override
    public boolean isWithinHome() {
        return this.isWithinHome(this.blockPosition());
    }

    @Override
    public boolean isWithinHome(BlockPos pos) {
        if (hasHome()) {
            return this.getHomePosition().distSqr(pos) < (double) (this.getHomeRadius() * this.getHomeRadius());
        }
        return true;
    }

    @Override
    public void setHomeTo(BlockPos pos, int distance) {
        this.taskManager.setHomeTo(pos, distance);
    }

    @Override
    public BlockPos getHomePosition() {
        return this.taskManager.getHomePosition();
    }

    @Override
    public int getHomeRadius() {
        return this.taskManager.getHomeRadius();
    }

    @Override
    public boolean hasHome() {
        return this.isHomeModeEnable();
    }

    public BlockPos getBrainSearchPos() {
        if (this.hasHome()) {
            return this.getHomePosition();
        } else {
            return this.blockPosition();
        }
    }

    /**
     * 当前女仆是否能够执行移动相关的任务
     */
    public boolean canBrainMoving() {
        return !this.isMaidInSittingPose()
                && !this.isPassenger()
                && !this.isSleeping()
                && !this.isLeashed();
    }

    public ItemStack getBackpackShowItem() {
        return this.entityData.get(BACKPACK_ITEM_SHOW);
    }

    public void setBackpackShowItem(ItemStack stack) {
        this.entityData.set(BACKPACK_ITEM_SHOW, stack);
    }

    public boolean getSyncInvulnerable() {
        return this.entityData.get(DATA_SYNC_INVULNERABLE);
    }

    public void setSyncInvulnerable(boolean isInvulnerable) {
        super.setInvulnerable(isInvulnerable);
        this.entityData.set(DATA_SYNC_INVULNERABLE, isInvulnerable);
    }

    /** 主人明确切换待命。读档和模型预览只恢复姿势，不替主人变更指令。 */
    public void setStandby(boolean standby) {
        if (isMaidInSittingPose() == standby || !(level() instanceof ServerLevel server)) return;
        setInSittingPose(standby);
        getNavigation().stop();
        var brain = getBrain();
        brain.eraseMemory(MemoryModuleType.WALK_TARGET);
        brain.eraseMemory(MemoryModuleType.PATH);
        if (standby) {
            brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
            setTarget(null);
        }
        brain.lastScheduleUpdate = server.getGameTime() - 21;
        MaidUpdateActivityFromSchedule.updateActivityFromSchedule(this);
        if (!standby && hasHome() && canBrainMoving()) {
            getSchedulePos().restrictTo(this);
            getSchedulePos().walkHome(this);
        }
    }

    @Override
    public void setInSittingPose(boolean inSittingPose) {
        super.setInSittingPose(inSittingPose);
        this.setOrderedToSit(inSittingPose);
    }

    @Override
    public float getLuck() {
        return (float) this.getAttributeValue(Attributes.LUCK);
    }

    public boolean hasFishingHook() {
        return this.fishing != null;
    }

    public void setEffects(List<SendEffectPackage.EffectData> effects) {
        this.effects = effects;
    }

    public List<SendEffectPackage.EffectData> getEffects() {
        return effects;
    }

    @Override
    public Vec3 handleOnClimbable(Vec3 deltaMovement) {
        Vec3 oriDelta = super.handleOnClimbable(deltaMovement);
        return this.climbManager.handleOnClimbable(oriDelta);
    }

    public PathNavigation getRawNavigation() {
        return this.navigation;
    }

    @Override
    public boolean onClimbable() {
        return this.climbManager.onClimbable(super::onClimbable);
    }

    @Override
    public Vec3 handleRelativeFrictionAndCalculateMovement(Vec3 deltaMovement, float friction) {
        return this.climbManager.handleRelativeFrictionAndCalculateMovement(deltaMovement, friction);
    }

    public void setNavigation(PathNavigation navigation) {
        this.navigation = navigation;
    }

    @Override
    @SuppressWarnings("deprecation")
    public boolean isPushedByFluid() {
        return !this.getSwimManager().wantToSwim();
    }

    @Override
    protected void checkInsideBlocks(List<Entity.Movement> moves, InsideBlockEffectApplier.StepBasedCollector effects) {
        if (moves.size() == 1 && level() instanceof ServerLevel server) {
            var move = moves.getFirst();
            if (AirSpace.swept(server, move, makeBoundingBox(move.to()))) return;
        }
        super.checkInsideBlocks(moves, effects);
    }

    @Override
    public boolean isInWall() {
        // 仅跳过眼部探测盒完全处于空气的情况。不缓存方块，活塞或放置方块后本刻就要生效。
        if (level() instanceof ServerLevel server && !noPhysics && getBbWidth() <= 1.25F) {
            double radius = (getBbWidth() * 0.8F) * 0.5;
            double eye = getEyeY();
            if (AirSpace.empty(server, Mth.floor(getX() - radius), Mth.floor(eye - 5.0E-7), Mth.floor(getZ() - radius),
                    Mth.floor(getX() + radius), Mth.floor(eye + 5.0E-7), Mth.floor(getZ() + radius))) return false;
        }
        return super.isInWall();
    }

    // 只有纯向下的位移且脚底仍贴着上次的静态支撑面，碰撞结果才必然为零。
    // 站立中心严格落在方块内时，其中心至少与相邻支撑同样近。边界、悬挑和动态形状仍由原版判断。
    private boolean standingOnSolidGround() {
        if (!(level() instanceof ServerLevel server) || !onGround() || isPassenger() || isInWater() || isInLava()) return false;
        var support = mainSupportingBlockPos.orElse(null);
        if (support == null) return false;
        if (getX() <= support.getX() || getX() >= support.getX() + 1
                || getZ() <= support.getZ() || getZ() >= support.getZ() + 1) return false;
        double feet = getBoundingBox().minY;
        if (feet != getY()) return false;
        var chunk = server.getChunkSource().getChunkNow(support.getX() >> 4, support.getZ() >> 4);
        if (chunk == null) return false;
        var state = chunk.getBlockState(support);
        if (state.getBlock().hasDynamicShape()) return false;
        if (state.is(Blocks.FARMLAND)) return feet == support.getY() + 15.0 / 16.0;
        return feet == support.getY() + 1 && state.isCollisionShapeFullBlock(server, support)
                && !chunk.getBlockState(blockPosition()).hasLargeCollisionShape();
    }

    @Override
    protected Vec3 collide(Vec3 movement) {
        if (movement.x == 0 && movement.z == 0 && movement.y < 0 && movement.y >= -0.12
                && movement == getDeltaMovement() && standingOnSolidGround()) return Vec3.ZERO;
        return super.collide(movement);
    }

    @Override
    protected void checkSupportingBlock(boolean grounded, @Nullable Vec3 movement) {
        if (grounded && movement == Vec3.ZERO && standingOnSolidGround()) return;
        super.checkSupportingBlock(grounded, movement);
    }

    @Override
    public void move(MoverType type, Vec3 movement) {
        // 仅限制场内主动移动，不改属性、寻路倍率、竖直速度或活塞等外部位移。
        if (type == MoverType.SELF && gameManager.isOnCourt()) {
            Vec3 limited = gameManager.limitCourtMovement(movement);
            if (limited != movement && movement == getDeltaMovement()) setDeltaMovement(limited);
            movement = limited;
        }
        super.move(type, movement);
    }

    @Override
    public void travel(Vec3 travelVector) {
        this.climbManager.travel(travelVector, super::travel);
    }

    @Override
    public EntityDimensions getDefaultDimensions(Pose pose) {
        if (pose == Pose.SWIMMING) {
            return this.getSwimManager().getSwimmingDimensions();
        }
        return super.getDefaultDimensions(pose);
    }

    @Override
    public void updateSwimming() {
        this.getSwimManager().updateSwimming();
    }

    @Override
    public boolean isVisuallySwimming() {
        return this.isSwimming();
    }

    public void setUseItem(ItemStack stack) {
        this.useItem = stack;
    }

    @Override
    @Nullable
    public ItemStack getItemBlockingWith() {
        return this.combatManager.getItemBlockingWith();
    }

    @Override
    public float applyItemBlocking(ServerLevel level, DamageSource source, float damage) {
        return this.combatManager.applyItemBlocking(
                level, source, damage, super::applyItemBlocking
        );
    }

    @Override
    public void spawnItemParticles(ItemStack stack, int amount) {
        particleManager.spawnItemParticles(stack, amount);
    }
}
