package com.github.tartaricacid.touhoulittlemaid.api.event;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

import java.util.function.BiConsumer;

/**
 * 当把女仆转成物品或从物品转成女仆时触发的事件。
 * <p>
 * 比如魂符收取女仆、相机拍照、女仆死亡掉落胶片都会触发
 */
public abstract class MaidAndItemTransformEvent {
    /**
     * 当前打算保存或写入数据的女仆实体
     * <p>
     * 注意此时还没给这个女仆实体附加下面的 data 数据
     */
    private final EntityMaid maid;
    /**
     * 当前打算保存或写入数据的物品，可能是魂符、胶片等
     * <p>
     * 注意此时还没给这个物品附加下面的 data 数据
     */
    private final ItemStack item;
    /**
     * 打算保存或写入的数据，仅包含女仆实体数据
     */
    private final CompoundTag data;

    public static final Event<ToItemCallback> TO_ITEM = EventFactory.createArrayBacked(ToItemCallback.class, callbacks -> event -> {
        for (ToItemCallback callback : callbacks) {
            callback.onToItem(event);
        }
    });

    public static final Event<ToMaidCallback> TO_MAID = EventFactory.createArrayBacked(ToMaidCallback.class, callbacks -> event -> {
        for (ToMaidCallback callback : callbacks) {
            callback.onToMaid(event);
        }
    });

    /** 只在召回通过代次与归属校验，或照片、魂符、神龛胶片成功放出后触发。 */
    public interface CarrierCallback {
        void accept(EntityMaid maid, ItemStack carrier);
    }

    public static final Event<CarrierCallback> AFTER_RECALL = carrierEvent();
    public static final Event<CarrierCallback> AFTER_RELEASE = carrierEvent();

    private static Event<CarrierCallback> carrierEvent() {
        return EventFactory.createArrayBacked(CarrierCallback.class, callbacks -> (maid, carrier) -> {
            for (var callback : callbacks) callback.accept(maid, carrier);
        });
    }

    /** 可选外观模组可以延迟绑定，避免要求女仆模组成为硬依赖。 */
    public static void registerCarrierCallbacks(BiConsumer<EntityMaid, ItemStack> recall,
                                                BiConsumer<EntityMaid, ItemStack> release) {
        AFTER_RECALL.register(recall::accept);
        AFTER_RELEASE.register(release::accept);
    }

    public interface ToItemCallback {
        void onToItem(ToItem event);
    }

    public interface ToMaidCallback {
        void onToMaid(ToMaid event);
    }

    public MaidAndItemTransformEvent(EntityMaid maid, ItemStack item, CompoundTag data) {
        this.maid = maid;
        this.item = item;
        this.data = data;
    }

    public EntityMaid getMaid() {
        return maid;
    }

    public ItemStack getItem() {
        return item;
    }

    public CompoundTag getData() {
        return data;
    }

    public static class ToItem extends MaidAndItemTransformEvent {
        public ToItem(EntityMaid maid, ItemStack item, CompoundTag data) {
            super(maid, item, data);
        }
    }

    public static class ToMaid extends MaidAndItemTransformEvent {
        public ToMaid(EntityMaid maid, ItemStack item, CompoundTag data) {
            super(maid, item, data);
        }
    }
}
