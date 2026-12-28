package cn.sh1rocu.touhoulittlemaid.mixin.accessor;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(TagValueInput.class)
public interface TagValueInputAccessor {
    /** 只读，不能把来自存档或不可变组件的标签写回或交给可修改它的代码。 */
    @Accessor("input")
    CompoundTag tlm$readOnlyTag();

    @Accessor("problemReporter")
    ProblemReporter tlm$reporter();
}
