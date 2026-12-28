package cn.sh1rocu.touhoulittlemaid.mixin.accessor;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(CustomData.class)
public interface CustomDataAccessor {
    /** 只读，不能把来自存档或不可变组件的标签写回或交给可修改它的代码。 */
    @Accessor("tag")
    CompoundTag tlm$readOnlyTag();
}
