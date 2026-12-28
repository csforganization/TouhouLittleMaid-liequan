package cn.sh1rocu.touhoulittlemaid.mixin.common;

import com.github.tartaricacid.touhoulittlemaid.migration.LegacyStack;
import com.mojang.serialization.Codec;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.storage.TagValueInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(TagValueInput.class)
public abstract class LegacyStackInputMixin {
    // 只包装原版物品读取，不替换全局 ItemStack、配方、网络、数据包或第三方的编解码器。
    @ModifyVariable(method = "wrapTypedList", at = @At("HEAD"), argsOnly = true)
    private <T> Codec<T> tlm$legacySlots(Codec<T> codec, String key, ListTag list, Codec<T> original) {
        return switch (key) {
            case "Items", "Inventory", "EnderItems" -> LegacyStack.physical(codec);
            default -> codec;
        };
    }

    @ModifyVariable(method = "read(Ljava/lang/String;Lcom/mojang/serialization/Codec;)Ljava/util/Optional;",
            at = @At("HEAD"), argsOnly = true)
    private <T> Codec<T> tlm$legacyItem(Codec<T> codec, String key, Codec<T> original) {
        return switch (key) {
            case "equipment" -> LegacyStack.equipment(codec);
            case "Item", "item", "Book", "RecordItem", "BookItem", "SaddleItem", "ArmorItem", "DecorItem" ->
                    LegacyStack.physical(codec);
            default -> codec;
        };
    }
}
