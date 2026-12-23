package com.github.tartaricacid.touhoulittlemaid.client.event;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.item.ChairItemRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.item.GarageKitItemRenderer;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.VanillaConfig;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.ItemModel;
import net.minecraft.client.renderer.item.MissingItemModel;
import net.minecraft.client.renderer.special.SpecialModelRenderers;
import net.minecraft.resources.Identifier;

import java.util.function.BooleanSupplier;

public class RegisterSpecialModelEvent {
    public static void registerSpecialModelRenderers() {
        var mapper = SpecialModelRenderers.ID_MAPPER;
        mapper.put(ChairItemRenderer.CHAIR_ITEM_RENDERER, ChairItemRenderer.Unbaked.MAP_CODEC);
        mapper.put(GarageKitItemRenderer.GARAGE_KIT_ITEM_RENDERER, GarageKitItemRenderer.Unbaked.MAP_CODEC);

        Identifier totem = Identifier.withDefaultNamespace("totem_of_undying");
        Identifier bottle = Identifier.withDefaultNamespace("experience_bottle");
        ModelLoadingPlugin.register(context -> context.modifyItemModelAfterBake().register((original, bake) -> {
            if (totem.equals(bake.itemId())) {
                return replaceable(original, IdentifierUtil.modLoc("life_point"), () -> VanillaConfig.REPLACE_TOTEM_TEXTURE.get());
            }
            if (bottle.equals(bake.itemId())) {
                return replaceable(original, IdentifierUtil.modLoc("point_item"), () -> VanillaConfig.REPLACE_XP_BOTTLE_TEXTURE.get());
            }
            return original;
        }));
    }

    // 只在绘制时选模型，不改物品组件。关闭后仍使用当前资源包烘焙的原模型。
    private static ItemModel replaceable(ItemModel original, Identifier replacement, BooleanSupplier enabled) {
        return (state, stack, resolver, display, level, owner, seed) -> {
            ItemModel model = enabled.getAsBoolean() ? Minecraft.getInstance().getModelManager().getItemModel(replacement) : original;
            if (model instanceof MissingItemModel) {
                model = original;
            }
            model.update(state, stack, resolver, display, level, owner, seed);
        };
    }
}
