package com.github.tartaricacid.touhoulittlemaid.client.event;

import com.github.tartaricacid.touhoulittlemaid.mixin.client.PendingTagAccessor;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagNetworkSerialization;
import net.minecraft.world.item.Item;

import java.lang.ref.WeakReference;

/**
 * 远程服 /reload 时，配方包可能在客户端主线程应用上一包物品标签之前解码。
 * 用原版 PendingTags 保存这一次更新的引用。网络线程只填充新建的私有集合，注册表仍由主线程更新。
 */
public final class PendingRecipeTags {
    private static final ThreadLocal<WeakReference<PendingRecipeTags>> READING = new ThreadLocal<>();

    private final RegistryAccess access;
    private final Registry.PendingTags<Item> tags;
    private volatile boolean applied;

    @SuppressWarnings("unchecked")
    public PendingRecipeTags(RegistryAccess access, TagNetworkSerialization.NetworkPayload payload) {
        this.access = access;
        var registry = access.lookupOrThrow(Registries.ITEM);
        var data = payload.resolve(registry);
        tags = registry.prepareTagReload(data);
        // OPTIONAL_CONTENTS_STREAM_CODEC 在解码时就会查 size。不能改动已经发布的内置标签。
        var lookup = tags.lookup();
        data.tags().forEach((key, items) -> {
            var tag = lookup.getOrThrow(key);
            if (!tag.isBound()) ((PendingTagAccessor<Item>) tag).tlm$bindPending(items);
        });
        // 强引用只随本次标签包保留，断线不让 Netty 线程留住整个世界。
        READING.set(new WeakReference<>(this));
    }

    public Registry.PendingTags<Item> tags() {
        return tags;
    }

    public void applied() {
        applied = true;
    }

    public static HolderLookup<Item> lookup(RegistryAccess access) {
        var ref = READING.get();
        if (ref == null) return null;
        var pending = ref.get();
        if (pending == null || pending.applied) {
            READING.remove();
            return null;
        }
        return pending.access == access ? pending.tags.lookup() : null;
    }
}
