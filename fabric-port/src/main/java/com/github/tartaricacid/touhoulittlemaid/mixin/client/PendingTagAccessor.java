package com.github.tartaricacid.touhoulittlemaid.mixin.client;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

@Mixin(HolderSet.Named.class)
public interface PendingTagAccessor<T> {
    @Invoker("bind")
    void tlm$bindPending(List<Holder<T>> contents);
}
