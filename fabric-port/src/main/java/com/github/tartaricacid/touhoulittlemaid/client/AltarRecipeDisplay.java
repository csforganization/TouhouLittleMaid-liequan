package com.github.tartaricacid.touhoulittlemaid.client;

import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.MissingItemModel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.List;

/** JEI 与创造栏共用同一个配方身份；模型按 Forge 的命名习惯取路径末段。 */
public final class AltarRecipeDisplay {
    private AltarRecipeDisplay() {
    }

    public static ItemStack output(RecipeHolder<AltarRecipe> holder) {
        if (holder.value().isItemCraft()) {
            return holder.value().getResult().create();
        }
        ItemStack stack = InitItems.ENTITY_PLACEHOLDER.getDefaultInstance();
        stack.set(DataComponents.RECIPES, List.of(holder.id()));
        stack.set(DataComponents.ITEM_NAME, description(holder));
        Identifier model = modelId(holder);
        if (!(Minecraft.getInstance().getModelManager().getItemModel(model) instanceof MissingItemModel)) {
            stack.set(DataComponents.ITEM_MODEL, model);
        }
        return stack;
    }

    public static Component description(RecipeHolder<AltarRecipe> holder) {
        AltarRecipe recipe = holder.value();
        Language language = Language.getInstance();
        if (!recipe.getLangKey().isBlank() && language.has(recipe.getLangKey())) {
            return Component.translatable(recipe.getLangKey());
        }
        if (recipe.isItemCraft()) {
            return Component.translatable("jei.touhou_little_maid.altar_craft.item_craft.result");
        }
        Identifier id = modelId(holder);
        String key = "jei." + id.getNamespace() + ".altar_craft." + id.getPath() + ".result";
        if (language.has(key)) {
            return Component.translatable(key);
        }
        return BuiltInRegistries.ENTITY_TYPE.getOptional(recipe.getEntityType()).map(EntityType::getDescription)
                .orElseGet(() -> Component.translatable("item.touhou_little_maid.entity_placeholder"));
    }

    private static Identifier modelId(RecipeHolder<AltarRecipe> holder) {
        return holder.id().identifier().withPath(path -> path.substring(path.lastIndexOf('/') + 1));
    }
}
