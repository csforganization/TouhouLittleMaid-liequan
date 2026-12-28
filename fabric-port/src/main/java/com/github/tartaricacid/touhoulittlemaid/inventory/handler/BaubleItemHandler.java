package com.github.tartaricacid.touhoulittlemaid.inventory.handler;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.api.bauble.IMaidBauble;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.item.bauble.BaubleManager;
import it.unimi.dsi.fastutil.ints.Int2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectSortedMap;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.minecraft.core.NonNullList;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.BiPredicate;

public class BaubleItemHandler extends ItemStacksResourceHandler {
    // 只在饰品类首次装入时判断。第三方继承的实现也必须执行，无法判断时保守保留回调。
    private static final ClassValue<Boolean> HAS_TICK = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("onTick", EntityMaid.class, ItemStack.class).getDeclaringClass() != IMaidBauble.class;
            } catch (ReflectiveOperationException | SecurityException | LinkageError ignored) {
                return true;
            }
        }
    };

    /**
     * 存储 IMaidBauble 对象的数组，该数组和饰品栏不同等大小
     */
    private final Int2ObjectSortedMap<IMaidBauble> baubles = new Int2ObjectRBTreeMap<>();
    /**
     * 存储所有物品的缓存集合，用于提高查询效率
     */
    private final Map<Item, ItemStack> baubleItemsCache = new IdentityHashMap<>(4);
    private final BitSet ticking = new BitSet(0);
    private int revision;

    /** 饰品槽提交变动的版本号。原位修改仍由使用方在下次正常轮询时复核。 */
    public int revision() {
        return revision;
    }

    /**
     * 构建默认大小（1 格）的饰品栏
     */
    public BaubleItemHandler() {
        this(1);
    }

    /**
     * 构建 size 大小的饰品栏
     *
     * @param size 饰品栏大小
     */
    public BaubleItemHandler(int size) {
        super(size);
    }

    /**
     * 通过输入的 NonNullList<ItemStack> 构建饰品栏大小
     *
     * @param stacks 输入的 NonNullList<ItemStack>
     */
    public BaubleItemHandler(NonNullList<ItemStack> stacks) {
        super(stacks);
        rebuildBaubles();
    }

    /**
     * 设定指定格子的物品的 IMaidBauble 对象
     *
     * @param slot   指定的格子
     * @param bauble 设定的 IMaidBauble 对象
     */
    private void setBaubleInSlot(int slot, @Nullable IMaidBauble bauble) {
        validateSlotIndex(slot);
        if (bauble == null) {
            baubles.remove(slot);
            ticking.clear(slot);
        } else {
            baubles.put(slot, bauble);
            ticking.set(slot, HAS_TICK.get(bauble.getClass()));
        }
    }

    /**
     * 获取指定格子的 IMaidBauble 对象
     *
     * @param slot 指定的格子
     * @return 获取的 IMaidBauble 对象
     */
    @Nullable
    public IMaidBauble getBaubleInSlot(int slot) {
        ItemStack stack = stacks.get(slot);
        if (stack.isEmpty()) {
            return null;
        } else {
            return ServerConfig.baubleDisabled(stack.getItem()) ? null : baubles.get(slot);
        }
    }

    /**
     * 当内容改变时触发的方法
     *
     * @param slot          触发的格子
     * @param previousStack 内容改变前的物品堆
     */
    @Override
    protected void onContentsChanged(int slot, @Nonnull ItemStack previousStack) {
        // 更新饰品信息
        this.updateBaubles(slot);
        // 更新物品缓存
        this.updateBaublesCache();
    }

    /**
     * 更新指定格子的饰品信息
     *
     * @param slot 指定的格子
     */
    protected void updateBaubles(int slot) {
        ItemStack stack = stacks.get(slot);
        if (stack.isEmpty()) {
            setBaubleInSlot(slot, null);
        } else {
            setBaubleInSlot(slot, BaubleManager.getBauble(stack));
        }
    }

    protected void updateBaublesCache() {
        revision++;
        baubleItemsCache.clear();
        for (int baubleSlot : baubles.keySet()) {
            ItemStack stack = stacks.get(baubleSlot);
            if (!stack.isEmpty()) {
                baubleItemsCache.put(stack.getItem(), stack);
            }
        }
    }

    /**
     * 物品是否合法
     *
     * @param slot     格子
     * @param resource 传入的ItemVariant
     * @return 物品是否合法
     */
    @Override
    public boolean isValid(int slot, @Nonnull ItemVariant resource) {
        return !ServerConfig.baubleDisabled(resource.getItem()) && BaubleManager.getBauble(resource.toStack()) != null;
    }

    /**
     * 插入物品时的逻辑
     */
    @Override
    public int insert(int slot, @Nonnull ItemVariant resource, int amount, @Nonnull TransactionContext parent) {
        if (isValid(slot, resource)) {
            return super.insert(slot, resource, amount, parent);
        } else {
            return 0;
        }
    }

    /**
     * 处理反序列化时的饰品加载
     */
    @Override
    public void deserialize(ValueInput input) {
        super.deserialize(input);
        rebuildBaubles();
    }

    @Override
    protected void setStacks(NonNullList<ItemStack> stacks) {
        super.setStacks(stacks);
        rebuildBaubles();
    }

    private void rebuildBaubles() {
        baubles.clear();
        ticking.clear();
        for (int i = 0; i < size(); i++) updateBaubles(i);
        updateBaublesCache();
    }

    /** 被动饰品没有每刻回调，受伤、死亡、进餐等事件仍按原槽序处理全部饰品。 */
    public void tick(EntityMaid maid) {
        for (int slot = ticking.nextSetBit(0); slot >= 0; slot = ticking.nextSetBit(slot + 1)) {
            var stack = stacks.get(slot);
            if (!stack.isEmpty() && !ServerConfig.baubleDisabled(stack.getItem())) {
                baubles.get(slot).onTick(maid, stack);
            }
            if (stack.isEmpty() && stacks.get(slot) == stack) {
                setBaubleInSlot(slot, null);
                updateBaublesCache();
            }
        }
    }

    public boolean fireEvent(BiPredicate<IMaidBauble, ItemStack> function) {
        if (baubles.isEmpty()) return false;
        var iterator = baubles.int2ObjectEntrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            int slot = entry.getIntKey();

            IMaidBauble bauble = entry.getValue();
            // 特殊，因为存在直接修改库存物品的情况，需要直接获取
            ItemStack stack = stacks.get(slot);

            boolean canceled = !stack.isEmpty() && !ServerConfig.baubleDisabled(stack.getItem()) && function.test(bauble, stack);
            // 原位破损或消耗不会触发 onContentsChanged。短路前清理，但别移除回调换上的新饰品。
            if (stack.isEmpty() && stacks.get(slot) == stack) {
                iterator.remove();
                ticking.clear(slot);
                updateBaublesCache();
            }
            if (canceled) {
                return true;
            }
        }
        return false;
    }

    public int getBaubleSlot(IMaidBauble bauble) {
        for (var entry : baubles.int2ObjectEntrySet()) {
            if (entry.getValue() == bauble && getBaubleInSlot(entry.getIntKey()) != null) {
                return entry.getIntKey();
            }
        }
        return -1;
    }

    public boolean containsItem(Item item) {
        var stack = baubleItemsCache.get(item);
        if (stack == null) return false;
        if (stack.isEmpty()) {
            // 被动饰品也可能由外部事件原位消耗，同种饰品可能还有另一件。
            updateBaublesCache();
            if (!baubleItemsCache.containsKey(item)) return false;
        }
        return !ServerConfig.baubleDisabled(item);
    }

    public void clearAll() {
        revision++;
        this.stacks.clear();
        this.baubles.clear();
        this.ticking.clear();
        this.baubleItemsCache.clear();
    }

    /**
     * 获取需要同步到客户端饰品
     */
    public Int2ObjectSortedMap<ItemStack> getSyncClientBauble(EntityMaid maid) {
        Int2ObjectSortedMap<ItemStack> sync = new Int2ObjectRBTreeMap<>();
        for (var entry : baubles.int2ObjectEntrySet()) {
            int index = entry.getIntKey();
            ItemStack stack = ItemUtil.getStack(this, index);
            if (!stack.isEmpty() && !ServerConfig.baubleDisabled(stack.getItem()) && entry.getValue().syncClient(maid, stack)) {
                sync.put(index, stack);
            }
        }
        return sync;
    }

    protected void validateSlotIndex(int slot) {
        if (slot < 0 || slot >= stacks.size())
            throw new RuntimeException("Slot " + slot + " not in valid range - [0," + stacks.size() + ")");
    }
}
