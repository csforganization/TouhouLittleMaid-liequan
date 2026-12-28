package com.github.tartaricacid.touhoulittlemaid.entity.backpack.data;

import cn.sh1rocu.touhoulittlemaid.util.transfer.SafeItemStacks;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.fabric.api.transfer.v1.context.ContainerItemContext;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidConstants;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidStorage;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.fluid.base.SingleFluidStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ContainerStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageUtil;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MobBucketItem;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;

/** 流体以 Fabric 原生单位储存；只有菜单和提示换算为 mB。 */
public final class TankBackpackData extends SimpleContainer {
    public static final long CAPACITY = 10 * FluidConstants.BUCKET;
    public static final int CAPACITY_MB = 10_000;
    private final EntityMaid maid;
    private final SimpleContainerData data = new SimpleContainerData(2);
    private final SingleFluidStorage tank = SingleFluidStorage.withFixedCapacity(CAPACITY, this::syncGauge);

    // 只缓存这种流体能装出的物品及组件。余量、装备和过滤条件每次从现场读取。
    private FluidVariant tested;
    private ItemVariant filled;
    private MaidAutomation.TankSupply cachedSupply;

    private @Nullable ArrayList<Item> incompatible;
    private int retryInput;
    private int nextInputWarning;
    private int emptyUntil;
    private long emptyRevision;
    private boolean checkedStorage;

    public TankBackpackData(EntityMaid maid) {
        super(2);
        this.maid = maid;
    }

    public SimpleContainerData getDataAccess() {
        return data;
    }

    public static int milliBuckets(long amount) {
        return (int) (amount * 1000 / FluidConstants.BUCKET);
    }

    private void syncGauge() {
        if (tested != null && !tested.equals(tank.getResource())) {
            tested = null;
            cachedSupply = null;
            filled = null;
        }
        incompatible = null;
        emptyUntil = 0;
        data.set(0, milliBuckets(tank.getAmount()));
        data.set(1, BuiltInRegistries.FLUID.getId(tank.getResource().getFluid()));
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        // 读档直接恢复列表，不会重复触发转桶。失败的容器留在原槽，可直接取回。
        boolean moved = stack.getCount() == 1 && transfer(slot, stack, null);
        super.setItem(slot, moved ? ItemStack.EMPTY : stack);
    }

    /** 只记住不带额外组件、实际无法转入现有液体的种类。手动操作、库存空间和工单预留不缓存。 */
    boolean acceptsInput(Item item) {
        return incompatible == null || !incompatible.contains(item);
    }

    private boolean rejectInput(ItemStack stack, @Nullable TransactionContext parent) {
        if (parent != null) {
            if (incompatible == null) {
                incompatible = new ArrayList<>(2);
                retryInput = maid.tickCount + 100;
            }
            if (incompatible.size() < 16) incompatible.add(stack.getItem());
        }
        return false;
    }

    // 空库存的兜底检查最多间隔 60 刻。手持、星盘、库存和罐量变化可提前唤醒。
    boolean unchangedInputs() {
        if (incompatible != null && maid.tickCount >= retryInput) {
            incompatible = null;
            emptyUntil = 0;
        }
        return maid.tickCount < emptyUntil && emptyRevision == maid.getItemManager().backpackRevision()
                && checkedStorage == WorkInventory.active(maid);
    }

    void noInputs() {
        emptyRevision = maid.getItemManager().backpackRevision();
        checkedStorage = WorkInventory.active(maid);
        emptyUntil = maid.tickCount + 60;
    }

    boolean transfer(int slot, ItemStack stack, @Nullable TransactionContext parent) {
        long before = tank.getAmount();
        boolean automatic = parent != null;
        try (Transaction tx = Transaction.openNested(parent)) {
            var copy = new SimpleContainer(stack.copy());
            var context = ContainerItemContext.ofSingleSlot(ContainerStorage.of(copy, null).getSlot(0));
            var container = context.find(FluidStorage.ITEM);
            if (container == null) return rejectInput(stack, parent);
            long moved = StorageUtil.move(slot == 0 ? container : tank, slot == 0 ? tank : container,
                    variant -> true, automatic ? FluidConstants.BUCKET : CAPACITY, tx);
            var remainder = copy.getItem(0);
            // 自动入罐只接收整桶并退还一只空铁桶。手动槽也不能从没有发生变化的物品取液。
            if (moved <= 0 || ItemStack.matches(remainder, stack)
                    || automatic && (moved != FluidConstants.BUCKET || remainder.getCount() != 1 || !remainder.is(Items.BUCKET))) {
                return rejectInput(stack, parent);
            }
            if (!WorkInventory.store(maid, maid.getAvailableInv(false), remainder, false, tx).isEmpty()) return false;
            tx.commit();
            return true;
        } catch (RuntimeException | LinkageError failure) {
            // 子事务失败由调用者整体撤销。手动槽提交之后的通知出错时，不能把已转入的原物再放回格子。
            boolean committed = !automatic && tank.getAmount() != before;
            if (!automatic || reportInputProblem()) {
                TouhouLittleMaid.LOGGER.warn("Tank slot {} transfer of {} for {} failed (committed={}, {})",
                        slot, BuiltInRegistries.ITEM.getKey(stack.getItem()), maid.getUUID(), committed,
                        failure.getClass().getSimpleName());
            }
            return committed || rejectInput(stack, parent);
        }
    }

    /** 同一只女仆的自动入罐异常每分钟最多提醒一次，不限制手动处理和其他桶的尝试。 */
    boolean reportInputProblem() {
        if (maid.tickCount < nextInputWarning) return false;
        nextInputWarning = maid.tickCount + 1200;
        return true;
    }

    /** 特殊桶的组件可能被原版方块或联动容器转换。只自动使用能按原样取回的普通空桶。 */
    public static boolean workBucket(ItemStack stack) {
        return stack.is(Items.BUCKET) && stack.getComponentsPatch().isEmpty();
    }

    public static ItemStack findWorkBucket(EntityMaid maid) {
        return WorkInventory.peek(maid, maid.getAvailableInv(true), item -> item == Items.BUCKET, TankBackpackData::workBucket);
    }

    /** 先用和背包出液槽相同的容器接口试装。罐里不足一桶、流体没有对应桶等情况不参与工作。 */
    @Nullable
    MaidAutomation.TankSupply workSupply() {
        int units = (int) (tank.getAmount() / FluidConstants.BUCKET);
        if (units < 1 || Transaction.isOpen()) return null;
        var fluid = tank.getResource();
        if (!fluid.equals(tested)) {
            try (var preview = Transaction.openOuter()) {
                filled = ItemVariant.of(fillOne(new ItemStack(Items.BUCKET), preview));
            } catch (RuntimeException | LinkageError unavailable) {
                filled = ItemVariant.blank();
                TouhouLittleMaid.LOGGER.warn("Cannot preview tank fluid {} for {} ({})",
                        BuiltInRegistries.FLUID.getKey(fluid.getFluid()), maid.getUUID(), unavailable.getClass().getSimpleName());
            }
            tested = fluid;
            cachedSupply = null;
        }
        if (filled.isBlank()) return null;
        if (cachedSupply == null || cachedSupply.units() != units) cachedSupply = new MaidAutomation.TankSupply(filled, units);
        return cachedSupply;
    }

    /** 面板在配置允许列表前也可以选中罐内的联动液体，物品只是预览。 */
    public ItemStack previewBucket() {
        var supply = workSupply();
        return supply == null ? ItemStack.EMPTY : supply.bucket().toStack();
    }

    private ItemStack fillOne(ItemStack empty, TransactionContext tx) {
        var copy = new SimpleContainer(empty.copy());
        var context = ContainerItemContext.ofSingleSlot(ContainerStorage.of(copy, null).getSlot(0));
        var container = context.find(FluidStorage.ITEM);
        if (container == null || StorageUtil.move(tank, container, v -> true, FluidConstants.BUCKET, tx)
                != FluidConstants.BUCKET) return ItemStack.EMPTY;
        var full = copy.getItem(0);
        return full.getCount() == 1 && !full.is(Items.BUCKET) && !(full.getItem() instanceof MobBucketItem)
                ? full : ItemStack.EMPTY;
    }

    /** 扣罐和主手换桶在同一个事务中提交。手里的实物或流体在准备期间变动时全部回滚。 */
    boolean fillHand(ItemVariant expected) {
        var held = maid.equippedMainHand();
        long before = tank.getAmount();
        if (!workBucket(held) || held.getCount() != 1 || before < FluidConstants.BUCKET || Transaction.isOpen()) return false;
        var hands = maid.getHandsInvWrapper();
        try (var tx = Transaction.openOuter()) {
            var full = fillOne(held, tx);
            if (full.isEmpty() || !expected.matches(full) || hands.extract(0, ItemVariant.of(held), 1, tx) != 1
                    || hands.insert(0, expected, 1, tx) != 1) return false;
            tx.commit();
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            // 事务的完成监听器也可能抛错。若已真正换桶且扣液，不能把这次操作误报为失败。
            if (tank.getAmount() == before - FluidConstants.BUCKET && maid.equippedMainHand().getCount() == 1
                    && expected.matches(maid.equippedMainHand())) {
                TouhouLittleMaid.LOGGER.warn("Tank transfer committed despite listener error for {} ({})",
                        maid.getUUID(), unavailable.getClass().getSimpleName());
                return true;
            }
            // 出液接口出错后停止尝试这种流体，不能在每轮工作时都调用故障接口。
            tested = tank.getResource();
            filled = ItemVariant.blank();
            cachedSupply = null;
            TouhouLittleMaid.LOGGER.warn("Cannot draw tank fluid {} for {} ({})",
                    BuiltInRegistries.FLUID.getKey(tested.getFluid()), maid.getUUID(), unavailable.getClass().getSimpleName());
            return false;
        }
    }

    public void save(ValueOutput output) {
        SafeItemStacks.saveContainer(output, getItems());
        tank.writeValue(output.child("fluid"));
    }

    public void read(ValueInput input) {
        SafeItemStacks.loadContainer(input, getItems());
        readFluid(input.childOrEmpty("fluid"));
    }

    private void readFluid(ValueInput input) {
        tank.readValue(input);
        if (tank.amount <= 0 || tank.variant.isBlank()) {
            tank.amount = 0;
            tank.variant = FluidVariant.blank();
        }
        tank.amount = Math.min(CAPACITY, tank.amount);
        syncGauge();
    }

    // 物品只携带流体，功能格由卸包掉落或墓碑单独接收。
    public CompoundTag fluidTag() {
        return fluidTag(maid.registryAccess(), tank.variant, tank.amount);
    }

    public static CompoundTag fluidTag(HolderLookup.Provider registries, FluidVariant variant, long amount) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registries);
        var storage = SingleFluidStorage.withFixedCapacity(CAPACITY, () -> {});
        storage.variant = variant;
        storage.amount = amount;
        storage.writeValue(output);
        return output.buildResult();
    }

    public void loadFluidTag(CompoundTag tag) {
        readFluid(TagValueInput.create(ProblemReporter.DISCARDING, maid.registryAccess(), tag));
    }
}
