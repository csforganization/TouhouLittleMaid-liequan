package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import cn.sh1rocu.touhoulittlemaid.mixin.accessor.EntityAccessor;
import cn.sh1rocu.touhoulittlemaid.mixin.accessor.ExperienceOrbAccessor;
import cn.sh1rocu.touhoulittlemaid.util.transfer.*;
import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.backpack.IMaidBackpack;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidPickupEvent;
import com.github.tartaricacid.touhoulittlemaid.compat.clumps.ClumpedOrb;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagItem;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MealItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitAttribute;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.inventory.handler.BaubleItemHandler;
import com.github.tartaricacid.touhoulittlemaid.inventory.handler.MaidBackpackHandler;
import com.github.tartaricacid.touhoulittlemaid.inventory.handler.MaidInvWrapper;
import com.github.tartaricacid.touhoulittlemaid.item.ItemFilm;
import com.github.tartaricacid.touhoulittlemaid.mixin.accessor.ArrowAccessor;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.network.message.ItemBreakPackage;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagItem.MAID_VANISHING_BLOCKLIST_ITEM;
import static net.minecraft.world.item.enchantment.EnchantmentEffectComponents.PREVENT_EQUIPMENT_DROP;

/**
 * 物品管理类，各种形式的物品存入与取出
 */
@MaidManagerDef(alias = "itemManager", exposeView = true)
public class MaidItemManager {
    public static final String MAID_INVENTORY_TAG = "MaidInventory";
    public static final String MAID_BAUBLE_INVENTORY_TAG = "MaidBaubleInventory";
    public static final String MAID_HIDE_INVENTORY_TAG = "MaidHideInventory";
    public static final String MAID_TASK_INVENTORY_TAG = "MaidTaskInventory";
    private static final String ACTIVE_CONSUMPTION = "MaidActiveConsumption";
    private static final EquipmentSlot[] MENDING_SLOTS = {EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private final EntityMaid maid;
    /**
     * 护甲栏包装类
     */
    private final ResourceHandler<ItemVariant> armorInvWrapper;
    /**
     * 主副手包装类
     */
    private final ResourceHandler<ItemVariant> handsInvWrapper;
    /**
     * 女仆主背包
     */
    private final MaidBackpackHandler maidInv;
    /**
     * 女仆饰品栏
     */
    private final BaubleItemHandler maidBauble;
    /**
     * 用于暂存副手物品的物品栏
     */
    private final ItemStacksResourceHandler hideInv;
    /**
     * 用于工作任务可能需要的物品栏
     */
    private final ItemStacksResourceHandler taskInv;
    @Nullable BucketHand bucketHand;
    private int tapWaitUntil;
    @Nullable WorkGrip grip;
    // 视图只引用固定的槽处理器，不快照物品。容量变化时三个视图同时失效。
    private RangedResourceHandler<ItemVariant> accessibleSlots;
    private MaidInvWrapper backpackOnly;
    private MaidInvWrapper handsThenBackpack;
    private MaidInvWrapper backpackThenHands;
    private Vec3 emptyPickupPosition;
    private int emptyPickupChecks;

    public MaidItemManager(EntityMaid entityMaid) {
        this.maid = entityMaid;
        this.armorInvWrapper = (ResourceHandler<ItemVariant>) LivingEntityEquipmentWrapper.of(maid, EquipmentSlot.Type.HUMANOID_ARMOR);
        this.handsInvWrapper = (ResourceHandler<ItemVariant>) LivingEntityEquipmentWrapper.of(maid, EquipmentSlot.Type.HAND);
        this.maidInv = new MaidBackpackHandler(36, maid);
        this.maidBauble = new BaubleItemHandler(30);
        this.hideInv = new ItemStacksResourceHandler(1);
        this.taskInv = new ItemStacksResourceHandler(9);
    }

    /** 开阀后留在接水锅旁等原模组出水。只打断拾取、偷吃等低优先级路线。 */
    public void waitForTap(int ticks) {
        tapWaitUntil = maid.tickCount + ticks;
    }

    public boolean collectingLiquid() {
        return maid.tickCount < tapWaitUntil || holdingBucket();
    }

    public boolean holdingBucket() {
        return bucketHand != null && bucketHand.active();
    }

    public boolean holdingWorkItem() {
        return grip != null;
    }

    public boolean preparingAction() {
        return grip != null && grip.preparing();
    }

    public void menuClosed() {
        // 浏览期间保留真实主手。关闭后重新核对玩家可能移动过的物品。
        if (bucketHand != null) bucketHand.finish(maid);
        WorkGrip.release(maid);
    }

    public void retryPutAway() {
        if (bucketHand != null && !bucketHand.active() && !maid.isUsingItem()) bucketHand.finish(maid);
        if (grip == null || WorkHand.swinging(maid) || grip.preparing() && !grip.pending()) return;
        if (grip.pending() || !maid.getTaskManager().isCookingBusy()
                || maid.getScheduleDetail() != net.minecraft.world.entity.schedule.Activity.WORK) WorkGrip.release(maid);
    }

    @SuppressWarnings("deprecation")
    public static boolean canInsertItem(ItemStack stack) {
        var blacklist = MaidConfig.MAID_BACKPACK_BLACKLIST.get();
        if (!blacklist.isEmpty() && blacklist.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())) {
            return false;
        }
        return stack.getItem().canFitInsideContainerItems();
    }

    public static boolean canCarry(EntityMaid maid, ItemStack stack) {
        if (stack.getItem() instanceof BlockItem block && block.getBlock() instanceof ShulkerBoxBlock
                && maid.getMaidBauble().containsItem(InitItems.INVENTORY_ASTROLABE)) {
            return !MaidConfig.MAID_BACKPACK_BLACKLIST.get().contains(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        }
        return canInsertItem(stack);
    }

    public ResourceHandler<ItemVariant> getArmorInvWrapper() {
        return armorInvWrapper;
    }

    public ResourceHandler<ItemVariant> getHandsInvWrapper() {
        return handsInvWrapper;
    }

    public long backpackRevision() {
        return maidInv.revision();
    }

    public ItemStacksResourceHandler getMaidInv() {
        return maidInv;
    }

    public BaubleItemHandler getMaidBauble() {
        return maidBauble;
    }

    public ItemStacksResourceHandler getHideInv() {
        return hideInv;
    }

    public ItemStacksResourceHandler getTaskInv() {
        return taskInv;
    }

    /**
     * 获取女仆的全部物品栏（不考虑任何限制）
     * <p>
     * 一般情况下不应该调用此访问
     */
    public CombinedResourceHandler<ItemVariant> getAllInv() {
        return new CombinedResourceHandler<>(
                getArmorInvWrapper(),
                getHandsInvWrapper(),
                getMaidInv(),
                getMaidBauble()
        );
    }

    /**
     * 获取可用的背包物品栏（因为女仆背包是可变大小的）
     * <p>
     * 返回 MaidInvWrapper，方便触发 MaidRequestItemEvent 事件时使用
     */
    public CombinedResourceHandler<ItemVariant> getAvailableBackpackInv() {
        updateAccessibleSlots();
        if (backpackOnly == null) backpackOnly = new MaidInvWrapper(maid, accessibleSlots);
        return backpackOnly;
    }

    /**
     * 获取可用的背包物品栏 + 主手物品栏（因为女仆背包是可变大小的）
     * <p>
     * 返回 MaidInvWrapper，方便触发 MaidRequestItemEvent 事件时使用
     *
     * @param handsFirst 是否将手持物品栏放在前面，放在前面会优先使用手持物品栏的物品
     */
    public CombinedResourceHandler<ItemVariant> getAvailableInv(boolean handsFirst) {
        updateAccessibleSlots();
        if (handsFirst) {
            if (handsThenBackpack == null) {
                handsThenBackpack = new MaidInvWrapper(maid, handsInvWrapper, accessibleSlots);
            }
            return handsThenBackpack;
        }
        if (backpackThenHands == null) {
            backpackThenHands = new MaidInvWrapper(maid, accessibleSlots, handsInvWrapper);
        }
        return backpackThenHands;
    }

    private void updateAccessibleSlots() {
        int size = maid.getMaidBackpackType().getAvailableMaxContainerIndex();
        if (accessibleSlots != null && accessibleSlots.size() == size) return;
        accessibleSlots = RangedResourceHandler.of(maidInv, 0, size);
        backpackOnly = handsThenBackpack = backpackThenHands = null;
    }

    /**
     * 直接将指定坐标处方块的掉落物放入女仆背包里，如果放不下了就掉落在地上
     *
     * @param state       准备被挖掘的方块状态
     * @param level       世界
     * @param pos         方块坐标
     * @param blockEntity 方块实体（可能为 null）
     * @param tool        挖掘方块使用的工具
     */
    public void dropResourcesToMaidInv(BlockState state, Level level, BlockPos pos, @Nullable BlockEntity blockEntity, ItemStack tool) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        var availableInv = getAvailableInv(false);
        Block.getDrops(state, serverLevel, pos, blockEntity, maid, tool).forEach(stack -> {
            ItemStack remindItemStack = WorkInventory.store(maid, availableInv, stack, false, null);
            if (!remindItemStack.isEmpty()) {
                Block.popResource(level, pos, remindItemStack);
            }
        });
        state.spawnAfterBreak(serverLevel, pos, tool, true);
    }

    /**
     * 用于物品的耐久损失，同步到附近的玩家，发出破碎的效果
     */
    public void hurtAndBreak(ItemStack stack, int amount) {
        if (maid.level instanceof ServerLevel serverLevel) {
            stack.hurtAndBreak(amount, serverLevel, null/*maid*/, stackIn -> {
                ItemStack instance = stackIn.getDefaultInstance();
                ItemBreakPackage msg = new ItemBreakPackage(maid.getId(), instance);
                NetworkHandler.sendToNearby(maid, msg);
            });
        }
    }

    public boolean pickupArrow(AbstractArrow arrow, boolean simulate) {
        MaidPickupEvent.ArrowResult event = new MaidPickupEvent.ArrowResult(maid, arrow, simulate);
        MaidPickupEvent.ARROW_RESULT.invoker().onArrowResult(event);
        if (event.isCanceled()) {
            return event.isCanPickup();
        }
        if (!maid.level.isClientSide() && arrow.isAlive() && arrow.shakeTime <= 0) {
            // 先判断箭是否处于可以拾起的状态
            if (arrow.pickup != AbstractArrow.Pickup.ALLOWED) {
                return false;
            }
            // 能够塞入
            ItemStack stack = getArrowFromEntity(arrow);
            if (stack.isEmpty()) {
                return false;
            }
            var inv = getAvailableInv(false);
            try (var tx = net.fabricmc.fabric.api.transfer.v1.transaction.Transaction.openOuter()) {
                var rest = ItemsUtil.insertItemStacked(inv, stack, false, tx);
                if (!rest.isEmpty() && !WorkInventory.storeOverflow(maid, rest, false, tx).isEmpty()) return false;
                if (!simulate) tx.commit();
            }
            // 非模拟状态下，清除实体箭
            if (!simulate) {
                // 这是向客户端同步数据用的，如果加了这个方法，会有短暂的拾取动画和音效
                maid.take(arrow, 1);
                maid.tryPlayMaidPickupSound();
                arrow.discard();
            }
            return true;
        }
        return false;
    }

    public boolean pickupItem(ItemEntity entityItem, boolean simulate) {
        return pickupItem(entityItem, simulate, false);
    }

    public boolean pickupItem(ItemEntity entityItem, boolean simulate, boolean product) {
        if (HanetsukiGame.reservedForOther(entityItem, maid)) return false;
        MaidPickupEvent.ItemResultPre event = new MaidPickupEvent.ItemResultPre(maid, entityItem, simulate);
        MaidPickupEvent.ITEM_RESULT_PRE.invoker().onItemResultPre(event);
        if (event.isCanceled()) {
            return event.isCanPickup();
        }
        if (!maid.level.isClientSide() && entityItem.isAlive() && !entityItem.hasPickUpDelay()) {
            // 获取实体的物品堆
            ItemStack itemstack = entityItem.getItem();
            // 检查物品是否合法
            if (!canCarry(maid, itemstack)) {
                return false;
            }
            // 获取数量，为后面方面用
            int count = itemstack.getCount();
            var inv = getAvailableInv(false);
            if (product) {
                itemstack = WorkInventory.store(maid, inv, itemstack, simulate, null);
            } else {
                itemstack = ItemsUtil.insertItemStacked(inv, itemstack, simulate, null);
                if (!itemstack.isEmpty()) {
                    // 普通拾取优先使用随身槽。模拟时不能再次计算已试装的空位。
                    itemstack = WorkInventory.storeOverflow(maid, itemstack, simulate, null);
                }
            }
            if (count == itemstack.getCount()) {
                return false;
            }
            if (!simulate) {
                // 这是向客户端同步数据用的，如果加了这个方法，会有短暂的拾取动画和音效
                maid.take(entityItem, count - itemstack.getCount());
                maid.tryPlayMaidPickupSound();
                ItemStack copy = entityItem.getItem().copyWithCount(count - itemstack.getCount());
                maid.getBackpackManager().automation().pickedUp(copy);
                // 如果遍历塞完后发现为空了
                if (itemstack.isEmpty()) {
                    // 清除这个实体
                    entityItem.discard();
                } else {
                    // 将物品数量同步到客户端
                    entityItem.setItem(itemstack);
                }
                MaidPickupEvent.ITEM_RESULT_POST.invoker().onItemResultPost(new MaidPickupEvent.ItemResultPost(maid, copy));
            }
            return true;
        }
        return false;
    }

    public void pickupXPOrb(ExperienceOrb entityXPOrb) {
        MaidPickupEvent.ExperienceResult event = new MaidPickupEvent.ExperienceResult(maid, entityXPOrb, false);
        MaidPickupEvent.EXPERIENCE_RESULT.invoker().onExperienceResult(event);
        if (event.isCanceled()) {
            return;
        }
        if (!maid.level.isClientSide() && entityXPOrb.isAlive() && entityXPOrb.tickCount > 2) {
            // 这是向客户端同步数据用的，如果加了这个方法，会有短暂的拾取动画和音效
            maid.take(entityXPOrb, 1);
            maid.tryPlayMaidPickupSound();

            if (entityXPOrb instanceof ClumpedOrb clumped) {
                giveRepairExperience(maidBauble, clumped.tlm$takeOne());
                return;
            }
            giveRepairExperience(maidBauble, entityXPOrb.getValue());
            // 合并的球共享面值，每次拾取只结算一个，剩余的球保留原面值。
            var orb = (ExperienceOrbAccessor) entityXPOrb;
            int count = orb.tlm$count();
            if (count <= 1) {
                entityXPOrb.discard();
            } else {
                orb.tlm$setCount(count - 1);
            }
        }
    }

    public void pickupPowerPoint(EntityPowerPoint powerPoint) {
        MaidPickupEvent.PowerPointResult event = new MaidPickupEvent.PowerPointResult(maid, powerPoint, false);
        MaidPickupEvent.POWERPOINT_RESULT.invoker().onPowerPointResult(event);
        if (event.isCanceled()) {
            return;
        }
        if (!maid.level.isClientSide() && powerPoint.isAlive() && powerPoint.throwTime == 0) {
            // 这是向客户端同步数据用的，如果加了这个方法，会有短暂的拾取动画和音效
            powerPoint.take(maid, 1);
            maid.tryPlayMaidPickupSound();

            // P 点则可以修补女仆身上所有的物品栏（包括背包）
            giveRepairExperience(new CombinedResourceHandler<>(maidBauble, maidInv),
                    EntityPowerPoint.transPowerValueToXpValue(powerPoint.getValue()));
            powerPoint.discard();
        }
    }

    public boolean canPickup(Entity pickupEntity, boolean checkInWater) {
        if (!(pickupEntity instanceof ItemEntity || pickupEntity instanceof AbstractArrow
                || pickupEntity instanceof ExperienceOrb || pickupEntity instanceof EntityPowerPoint)) return false;
        if (maid.isPickup()) {
            if (checkInWater && pickupEntity.isInWater()) {
                return false;
            }
            PickType pickupType = maid.getConfigManager().getPickupType();
            if (pickupType.canPickItem() && pickupEntity instanceof ItemEntity entity) {
                return pickupItem(entity, true);
            }
            if (pickupType.canPickItem() && pickupEntity instanceof AbstractArrow entity) {
                return pickupArrow(entity, true);
            }
            if (pickupType.canPickXp() && pickupEntity instanceof ExperienceOrb) {
                return true;
            }
            return pickupType.canPickXp() && pickupEntity instanceof EntityPowerPoint;
        }
        return false;
    }

    void pickupEntities() {
        // 连续两次空查后，静止女仆每四刻错峰检查。移动、传送、上次捡到东西都立即恢复。
        Vec3 position = maid.position();
        if (!position.equals(emptyPickupPosition)) {
            emptyPickupChecks = 0;
        } else if (emptyPickupChecks >= 2 && ((maid.tickCount + maid.getId()) & 3) != 0) {
            return;
        }
        AABB pickupBox;
        AttributeInstance attribute = maid.getAttribute(InitAttribute.MAID_PICKUP_RANGE);
        if (attribute != null) {
            pickupBox = maid.getBoundingBox().inflate(attribute.getValue());
        } else {
            pickupBox = maid.getBoundingBox().inflate(0.5);
        }

        List<Entity> entityList = maid.level.getEntities(maid, pickupBox, maid::canPickup);
        if (entityList.isEmpty()) {
            emptyPickupPosition = position;
            emptyPickupChecks = Math.min(2, emptyPickupChecks + 1);
            return;
        }
        emptyPickupPosition = null;
        if (maid.isAlive()) {
            for (Entity entityPickup : entityList) {
                // 如果是物品
                if (entityPickup instanceof ItemEntity entity) {
                    pickupItem(entity, false);
                }
                // 如果是经验
                if (entityPickup instanceof ExperienceOrb entity) {
                    pickupXPOrb(entity);
                }
                // 如果是 P 点
                if (entityPickup instanceof EntityPowerPoint entity) {
                    pickupPowerPoint(entity);
                }
                // 如果是箭
                if (entityPickup instanceof AbstractArrow entity) {
                    pickupArrow(entity, false);
                }
            }
        }
    }

    void addItemsToTomb(EntityTombstone tombstone) {
        // 女仆物品栏
        var allInv = new CombinedResourceHandler<>(armorInvWrapper, handsInvWrapper, maidInv, maidBauble, hideInv, taskInv);
        // 需要考虑消失诅咒附魔
        this.destroyVanishingCursedItems(allInv);
        // 将物品栏里的物品都放入墓碑里
        for (int i = 0; i < allInv.size(); i++) {
            ItemVariant resource = allInv.getResource(i);
            if (resource.isBlank()) {
                continue;
            }
            // 入槽限制会随配置改变，死亡时应按存量搬运，而不是按当前允许插入的容量。
            int amount = allInv.getAmountAsInt(i);
            try (Transaction tx = Transaction.openOuter()) {
                if (allInv.extract(i, resource, amount, tx) == amount
                        && ResourceHandlerUtil.insertStacking(tombstone.getItems(), resource, amount, tx) == amount) {
                    tx.commit();
                }
            }
        }
        // 背包额外数据
        IMaidBackpack maidBackpack = maid.getMaidBackpackType();
        tombstone.insertItem(maidBackpack.getTakeOffItemStack(ItemStack.EMPTY, null, maid));
        maidBackpack.onSpawnTombstone(maid, tombstone);
        // 胶片
        ItemStack filmItem = ItemFilm.maidToFilm(maid);
        tombstone.insertItem(filmItem);
    }

    private void destroyVanishingCursedItems(CombinedResourceHandler<ItemVariant> invWrapper) {
        if (maid.level instanceof ServerLevel level && level.getGameRules().get(GameRules.KEEP_INVENTORY)) {
            return;
        }
        for (int i = 0; i < invWrapper.size(); ++i) {
            ItemStack stack = ItemUtil.getStack(invWrapper, i);
            if (!stack.isEmpty() && EnchantmentHelper.has(stack, PREVENT_EQUIPMENT_DROP) && !stack.is(MAID_VANISHING_BLOCKLIST_ITEM)) {
                ItemsUtil.extractItem(invWrapper, i, stack.getCount(), false, null);
            }
        }
    }

    /**
     * 将之前临时存在背包里的物品再次放在对应的手上
     *
     */
    void backCurrentHandItemStack(EntityMaid maid) {
        var hide = this.getHideInv();
        ItemStack offhandItem = maid.getItemInHand(InteractionHand.OFF_HAND);
        if (!offhandItem.isEmpty()) {
            var backpackInv = getAvailableBackpackInv();
            ItemStack stack = WorkInventory.store(maid, backpackInv, offhandItem.copy(), false, null);
            if (!stack.isEmpty()) {
                // 吃喝前副手没有换下装备时，满包也能把余物留在原手。
                if (hide.getAmountAsInt(0) == 0) {
                    maid.setItemInHand(InteractionHand.OFF_HAND, stack);
                    return;
                }
                ItemEntity itemEntity = new ItemEntity(maid.level(), maid.getX(), maid.getY() + 0.5, maid.getZ(), stack);
                maid.level.addFreshEntity(itemEntity);
            }
        }
        ItemStack stack = ItemUtil.getStack(hide, 0);
        ItemStack output = ItemsUtil.extractItem(hide, 0, stack.getCount(), false, null);
        maid.setItemInHand(InteractionHand.OFF_HAND, output);
    }

    void onEquipItem(EquipmentSlot slot, ItemStack oldItem, ItemStack newItem) {
        if (newItem.isEmpty() || ((EntityAccessor) maid).tlm$firstTick() || !slot.isArmor()) {
            return;
        }

        // 触发成就
        if (maid.getOwner() instanceof ServerPlayer serverPlayer) {
            InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.ANY_EQUIPMENT);
        }

        // 如果是下界合金
        if (this.isNetheriteArmor(newItem)) {
            // 检查全身装备
            for (EquipmentSlot slotIn : EquipmentSlot.values()) {
                if (!slotIn.isArmor() || slotIn == slot || slotIn == EquipmentSlot.BODY) {
                    continue;
                }
                ItemStack itemBySlot = maid.getItemBySlot(slotIn);
                if (!isNetheriteArmor(itemBySlot)) {
                    return;
                }
            }
            // 触发事件
            if (maid.getOwner() instanceof ServerPlayer serverPlayer) {
                InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.ALL_NETHERITE_EQUIPMENT);
            }
        }
    }

    boolean prepareUseTick(ItemStack usingItem) {
        // 处理问题 https://github.com/TartaricAcid/TouhouLittleMaid/issues/1003
        // 检测女仆是否处于异常的进食状态：正在使用物品但手中物品不是可正常使用状态下的物品
        if (maid.isUsingItem()) {
            ItemStack currentItem = maid.getUseItem();
            // 如果正在使用物品但该物品无法继续使用（例如食物已被移除），则强制停止使用
            if (currentItem.isEmpty() || currentItem.getUseDuration(maid) <= 0) {
                maid.stopUsingItem();
                return false;
            }
        }

        if (!usingItem.isEmpty()) {
            AttributeInstance attribute = maid.getAttribute(InitAttribute.MAID_USE_ITEM_SPEED);
            if (attribute != null) {
                int remaining = maid.getUseItemRemainingTicks();
                int speed = (int) attribute.getValue();
                // 原版还会减 1，且仅在恰好归零时完成消费。最后一步不能跳过零。
                if (remaining > 0 && speed > remaining && (usingItem.has(DataComponents.CONSUMABLE) || MealItems.specialMeal(usingItem)) && !usingItem.useOnRelease()) {
                    speed = remaining;
                }
                maid.setUseItemRemainingTicks(remaining - speed + 1);
            }
        }
        return true;
    }

    void save(ValueOutput output) {
        maidInv.serialize(output.child(MAID_INVENTORY_TAG));
        maidBauble.serialize(output.child(MAID_BAUBLE_INVENTORY_TAG));
        hideInv.serialize(output.child(MAID_HIDE_INVENTORY_TAG));
        taskInv.serialize(output.child(MAID_TASK_INVENTORY_TAG));
        if (bucketHand != null) bucketHand.save(maid, output);
        if (grip != null) grip.save(maid, output);
        if (maid.isUsingItem() && maid.isAlive()) {
            InteractionHand hand = maid.getUsedItemHand();
            ItemStack held = maid.getItemInHand(hand);
            int remaining = maid.getUseItemRemainingTicks();
            if (held == maid.getUseItem() && canResume(held, remaining)) {
                ValueOutput use = output.child(ACTIVE_CONSUMPTION);
                use.putString("Hand", hand.name());
                use.putInt("Remaining", remaining);
                use.store("Expected", ItemStack.CODEC, held);
            }
        }
    }

    void read(ValueInput input) {
        grip = null;
        tapWaitUntil = 0;
        maidInv.deserialize(input.childOrEmpty(MAID_INVENTORY_TAG));
        maidBauble.deserialize(input.childOrEmpty(MAID_BAUBLE_INVENTORY_TAG));
        hideInv.deserialize(input.childOrEmpty(MAID_HIDE_INVENTORY_TAG));
        taskInv.deserialize(input.childOrEmpty(MAID_TASK_INVENTORY_TAG));
        if (!(maid.level() instanceof ServerLevel)) {
            return;
        }
        // 原地重读会替换装备，但原版仍引用旧栈，下一刻还会按物品类型沿用旧计时。
        // 只接管消耗品；匹配时直接绑定新栈，不重复触发开始或结束使用事件。
        boolean using = maid.isUsingItem();
        if (using && !maid.getUseItem().has(DataComponents.CONSUMABLE) && !MealItems.specialMeal(maid.getUseItem())) {
            return;
        }
        boolean resumed = maid.isAlive() && input.child(ACTIVE_CONSUMPTION).map(this::resumeConsumption).orElse(false);
        if (using && !resumed) {
            maid.stopUsingItem();
        }
    }

    private boolean canResume(ItemStack held, int remaining) {
        if (MealItems.specialMeal(held)) return remaining > 0 && remaining <= held.getUseDuration(maid);
        var consumable = held.get(DataComponents.CONSUMABLE);
        return !held.isEmpty() && consumable != null && remaining > 0
                && remaining <= consumable.consumeTicks() && held.getUseDuration(maid) == consumable.consumeTicks();
    }

    private boolean resumeConsumption(ValueInput use) {
        String name = use.getStringOr("Hand", "");
        int remaining = use.getIntOr("Remaining", 0);
        for (InteractionHand hand : InteractionHand.values()) {
            if (!hand.name().equals(name)) continue;
            // 装备才是存量，快照只用于核对数量和组件；没有进度的旧档不能从隐藏槽猜测动作。
            ItemStack held = maid.getItemInHand(hand);
            if (canResume(held, remaining) && ItemStack.matches(held, use.read("Expected", SafeItemStacks.OPTIONAL).orElse(ItemStack.EMPTY))) {
                maid.resumeConsumption(hand, remaining);
                return true;
            }
        }
        return false;
    }

    /**
     * 当需要临时调换手中物品和背包内物品时，可调用此方法
     * 当置换后的物品使用完后会自动将之前的手中物品再次返回到手上
     *
     * @param itemStack 当前手上的物品（必须是能使用--需要持续使用的物品）
     */
    public void memoryHandItemStack(ItemStack itemStack) {
        var hide = getHideInv();
        // 先检查内部存储是否已经有物品了，有就掉落
        ItemStack hideItemStack = ItemUtil.getStack(hide, 0);
        if (!hideItemStack.isEmpty()) {
            ItemStack extractItem = ItemsUtil.extractItem(hide, 0, hideItemStack.getCount(), false, null);
            if (!extractItem.isEmpty()) {
                ItemEntity itemEntity = new ItemEntity(maid.level(), maid.getX(), maid.getY() + 0.5, maid.getZ(), extractItem);
                maid.level.addFreshEntity(itemEntity);
            }
        }
        // 然后存入我们的物品
        ItemsUtil.insertItemStacked(hide, itemStack, false, null);
    }

    /**
     * 当女仆吃完后的容器无处可存，就直接以实体形式掉落
     */
    void handleExtraItemsCreatedOnUse(ItemStack convertedStack) {
        var availableInv = this.getAvailableInv(false);
        if (WorkInventory.active(maid)) {
            WorkInventory.give(maid, convertedStack);
            return;
        }
        try (Transaction tx = Transaction.openOuter()) {
            ItemVariant resource = ItemVariant.of(convertedStack);
            int insert = availableInv.insert(resource, convertedStack.count(), tx);
            // 如果女仆背包满了，掉落在地上
            if (insert < convertedStack.count()) {
                ItemStack droppedStack = convertedStack.copyWithCount(convertedStack.count() - insert);
                ItemEntity itemEntity = new ItemEntity(maid.level, maid.getX(), maid.getY(), maid.getZ(), droppedStack);
                maid.level.addFreshEntity(itemEntity);
            }
            tx.commit();
        }
    }

    /** 按实体编号错开检查。存量经验每轮只修一件，独立于拾取开关和新拾取的经验。 */
    void mendEquipment() {
        long phase = (long) maid.tickCount + maid.getId();
        if (phase % 20 != 0 || !maid.isAlive() || maid.legacyBlocked() || !(maid.level() instanceof ServerLevel level)
                || !ServerConfig.MEND_WITH_STORED_XP.get() || phase % (ServerConfig.MEND_INTERVAL.get() * 20) != 0) return;
        int saved = maid.getExperience();
        if (saved <= 0) return;
        int remaining = repairItems(level, maidBauble, saved, true);
        if (remaining != saved) maid.setExperience(remaining);
    }

    private void giveRepairExperience(ResourceHandler<ItemVariant> inventory, int experience) {
        if (!(maid.level() instanceof ServerLevel level) || experience <= 0) return;
        int remaining = repairItems(level, inventory, experience, false);
        if (remaining > 0) {
            maid.setExperience((int) Math.min(Integer.MAX_VALUE, (long) maid.getExperience() + remaining));
        }
    }

    private ItemStack repairStack(ResourceHandler<ItemVariant> inventory, int slot) {
        if (slot >= MENDING_SLOTS.length) return ItemUtil.getStack(inventory, slot - MENDING_SLOTS.length);
        EquipmentSlot equipment = MENDING_SLOTS[slot];
        // 不改变跨刻借用的工具凭据。归还工作物品后再检查原主手。
        if (equipment == EquipmentSlot.MAINHAND) return grip == null ? maid.equippedMainHand() : ItemStack.EMPTY;
        return maid.getItemBySlot(equipment);
    }

    private int repairItems(ServerLevel level, ResourceHandler<ItemVariant> inventory, int experience, boolean stored) {
        int size = MENDING_SLOTS.length + inventory.size();
        int[] candidates = null;
        int count = 0;
        for (int slot = 0; slot < size; slot++) {
            if (slot >= MENDING_SLOTS.length && inventory.getAmountAsInt(slot - MENDING_SLOTS.length) == 0) continue;
            ItemStack stack = repairStack(inventory, slot);
            if (stack.isDamaged() && !stack.is(TagItem.MAID_MENDING_BLOCKLIST_ITEM)
                    && EnchantmentHelper.has(stack, EnchantmentEffectComponents.REPAIR_WITH_XP)) {
                if (candidates == null) candidates = new int[size];
                candidates[count++] = slot;
            }
        }
        int attempts = stored ? Math.min(count, 1) : count;
        while (experience > 0 && attempts-- > 0) {
            int index = maid.getRandom().nextInt(count);
            int slot = candidates[index];
            candidates[index] = candidates[--count];
            ItemStack repaired = repairStack(inventory, slot);
            if (!repaired.isDamaged()) continue;
            int limit = repaired.getDamageValue();
            if (stored) {
                int min = ServerConfig.MEND_MIN.get();
                int max = ServerConfig.MEND_MAX.get();
                limit = Math.min(limit, maid.getRandom().nextIntBetweenInclusive(Math.min(min, max), Math.max(min, max)));
            }
            // 大额存量不直接传给浮点附魔计算，避免修补量溢出后多扣经验。
            int budget = stored ? Math.min(experience, limit) : experience;
            int capacity = EnchantmentHelper.modifyDurabilityToRepairFromXp(level, repaired, budget);
            int repair = Math.min(capacity, limit);
            if (repair <= 0) continue;
            if (slot < MENDING_SLOTS.length) {
                // 直接修改装备，保留正在使用的盾、弓等物品的引用。
                repaired.setDamageValue(repaired.getDamageValue() - repair);
            } else {
                int indexInBag = slot - MENDING_SLOTS.length;
                int amount = repaired.getCount();
                ItemVariant before = ItemVariant.of(repaired);
                repaired.setDamageValue(repaired.getDamageValue() - repair);
                // 饰品和背包读到的是副本。原槽替换成功后才结算经验。
                try (Transaction tx = Transaction.openOuter()) {
                    if (inventory.extract(indexInBag, before, amount, tx) != amount
                            || inventory.insert(indexInBag, ItemVariant.of(repaired), amount, tx) != amount) continue;
                    tx.commit();
                }
            }
            // 拾球沿用原版取整。存量会反复检查，不能用同一点经验无限修复单次磨损。
            long cost = (long) repair * budget;
            experience -= (int) (stored ? Math.ceilDiv(cost, capacity) : cost / capacity);
        }
        return experience;
    }

    private boolean isNetheriteArmor(ItemStack stack) {
        //FIXME 判断合理?
        if (stack.has(DataComponents.EQUIPPABLE) && stack.has(DataComponents.REPAIRABLE)) {
            return stack.get(DataComponents.REPAIRABLE).isValidRepairItem(Items.NETHERITE_INGOT.getDefaultInstance());
        }
        return false;
    }

    private ItemStack getArrowFromEntity(AbstractArrow entity) {
        if (entity instanceof ArrowAccessor mixinArrow) {
            if (mixinArrow.tlmInGround() || entity.isNoPhysics()) {
                return mixinArrow.getTlmPickupItem();
            }
        }
        return ItemStack.EMPTY;
    }

    public interface View {
        MaidItemManager getItemManager();

        default ResourceHandler<ItemVariant> getArmorInvWrapper() {
            return getItemManager().getArmorInvWrapper();
        }

        default ResourceHandler<ItemVariant> getHandsInvWrapper() {
            return getItemManager().getHandsInvWrapper();
        }

        default ItemStacksResourceHandler getMaidInv() {
            return getItemManager().getMaidInv();
        }

        default BaubleItemHandler getMaidBauble() {
            return getItemManager().getMaidBauble();
        }

        default ItemStacksResourceHandler getHideInv() {
            return getItemManager().getHideInv();
        }

        default ItemStacksResourceHandler getTaskInv() {
            return getItemManager().getTaskInv();
        }

        default CombinedResourceHandler<ItemVariant> getAllInv() {
            return getItemManager().getAllInv();
        }

        default CombinedResourceHandler<ItemVariant> getAvailableBackpackInv() {
            return getItemManager().getAvailableBackpackInv();
        }

        default CombinedResourceHandler<ItemVariant> getAvailableInv(boolean handsFirst) {
            return getItemManager().getAvailableInv(handsFirst);
        }

        default void dropResourcesToMaidInv(BlockState state, Level level, BlockPos pos,
                                            @Nullable BlockEntity blockEntity, ItemStack tool) {
            getItemManager().dropResourcesToMaidInv(state, level, pos, blockEntity, tool);
        }

        default void hurtAndBreak(ItemStack stack, int amount) {
            getItemManager().hurtAndBreak(stack, amount);
        }

        default boolean pickupArrow(AbstractArrow arrow, boolean simulate) {
            return getItemManager().pickupArrow(arrow, simulate);
        }

        default boolean pickupItem(ItemEntity entityItem, boolean simulate) {
            return getItemManager().pickupItem(entityItem, simulate);
        }

        default void pickupXPOrb(ExperienceOrb entityXPOrb) {
            getItemManager().pickupXPOrb(entityXPOrb);
        }

        default void pickupPowerPoint(EntityPowerPoint powerPoint) {
            getItemManager().pickupPowerPoint(powerPoint);
        }

        default boolean canPickup(Entity pickupEntity, boolean checkInWater) {
            return getItemManager().canPickup(pickupEntity, checkInWater);
        }

        default boolean canPickup(Entity pickupEntity) {
            return getItemManager().canPickup(pickupEntity, false);
        }

        default void memoryHandItemStack(ItemStack itemStack) {
            getItemManager().memoryHandItemStack(itemStack);
        }
    }
}
