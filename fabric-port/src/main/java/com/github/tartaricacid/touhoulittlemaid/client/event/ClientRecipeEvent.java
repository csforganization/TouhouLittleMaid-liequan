package com.github.tartaricacid.touhoulittlemaid.client.event;


import com.github.tartaricacid.touhoulittlemaid.client.gui.item.ChefHatScreen;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe;
import com.github.tartaricacid.touhoulittlemaid.init.InitRecipes;
import net.fabricmc.fabric.api.recipe.v1.sync.SynchronizedRecipes;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.List;

public class ClientRecipeEvent {
    public static List<RecipeHolder<AltarRecipe>> ALTAR_RECIPES = List.of();

    public static void onRecipeReceived(Minecraft client, SynchronizedRecipes recipes) {
        update(List.copyOf(recipes.getAllOfType(InitRecipes.ALTAR_RECIPE)));
        if (client.gui.screen() instanceof ChefHatScreen book) book.recipesChanged();
    }

    public static void clear() {
        update(List.of());
    }

    private static void update(List<RecipeHolder<AltarRecipe>> recipes) {
        ALTAR_RECIPES = recipes;
        // 原版缓存键不含数据包配方。让下一次原版刷新同时重建创造栏和搜索树。
        CreativeModeTabs.CACHED_PARAMETERS = null;
    }
}
