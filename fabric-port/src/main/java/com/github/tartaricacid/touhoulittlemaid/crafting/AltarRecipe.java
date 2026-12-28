package com.github.tartaricacid.touhoulittlemaid.crafting;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import cn.sh1rocu.touhoulittlemaid.util.neoforge.RecipeMatcher;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBox;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import com.github.tartaricacid.touhoulittlemaid.init.InitRecipes;
import com.github.tartaricacid.touhoulittlemaid.item.ItemFilm;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.EntityTypeUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

public class AltarRecipe implements Recipe<CraftingInput> {
    private final ItemStackTemplate result;
    private final List<Ingredient> ingredients;
    private final AltarPower cost;
    private final Identifier entityType;
    private final String langKey;

    public AltarRecipe(List<Ingredient> ingredients, float power, ItemStackTemplate result,
                       Identifier entityType, String langKey) {
        this(ingredients, AltarPower.fixed(power), result, entityType, langKey);
    }

    public AltarRecipe(List<Ingredient> ingredients, AltarPower power, ItemStackTemplate result,
                       Identifier entityType, String langKey) {
        this.result = result;
        this.ingredients = ingredients;
        this.cost = power;
        this.entityType = entityType;
        this.langKey = langKey;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        var nonEmptyItems = new ArrayList<ItemStack>(input.ingredientCount());
        for (var item : input.items()) {
            if (!item.isEmpty()) {
                if (!item.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).equals(ItemContainerContents.EMPTY)
                        || !item.getOrDefault(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY).isEmpty()) {
                    return false;
                }
                nonEmptyItems.add(item);
            }
        }
        if (nonEmptyItems.size() != this.ingredients.size()) {
            return false;
        }
        return RecipeMatcher.findMatches(nonEmptyItems, this.ingredients) != null;
    }

    @Override
    public ItemStack assemble(CraftingInput input) {
        return this.result.create();
    }

    public void spawnOutputEntity(ServerLevel world, BlockPos pos, @Nullable List<ItemStack> list) {
        trySpawnOutputEntity(world, pos, list);
    }

    /** 供祭坛确认产物入世后再消耗灵力与祭品。 */
    public boolean trySpawnOutputEntity(ServerLevel world, BlockPos pos, @Nullable List<ItemStack> list) {
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(entityType).orElse(null);
        if (type == null) {
            return false;
        }
        if (isItemCraft()) {
            ItemEntity item = new ItemEntity(world, pos.getX(), pos.getY(), pos.getZ(), this.result.create());
            return world.addFreshEntity(item);
        }

        if (type == InitEntities.BOX) {
            return this.spawnBoxMaid(world, pos);
        }

        if (type == InitEntities.MAID) {
            if (list != null) {
                for (ItemStack stack : list) {
                    if (stack.getItem() instanceof ItemFilm) {
                        return ItemFilm.spawnFromFilm(stack, world, pos) != null;
                    }
                }
            }
            // 非胶片的自定义女仆配方仍然生成新实体。
            EntityMaid maid = new EntityMaid(world);
            maid.snapTo(pos, 0, 0);
            maid.finalizeSpawn(world, world.getCurrentDifficultyAt(pos), EntitySpawnReason.EVENT, null);
            return world.addFreshEntity(maid);
        }

        var spawned = type.spawn(world, pos, EntitySpawnReason.EVENT);
        return spawned != null && world.getEntity(spawned.getUUID()) == spawned;
    }

    private boolean spawnBoxMaid(ServerLevel world, BlockPos pos) {
        EntityBox box = new EntityBox(world);
        box.setPos(pos.getX(), pos.getY(), pos.getZ());

        EntityMaid maid = new EntityMaid(world);
        maid.setPos(pos.getX(), pos.getY(), pos.getZ());
        maid.finalizeSpawn(world, world.getCurrentDifficultyAt(pos), EntitySpawnReason.EVENT, null);
        return maid.startRiding(box, true, true) && world.tryAddFreshEntityWithPassengers(box);
    }

    @Override
    public PlacementInfo placementInfo() {
        return PlacementInfo.NOT_PLACEABLE;
    }

    @Override
    public boolean showNotification() {
        return false;
    }

    @Override
    public String group() {
        return "";
    }

    @Override
    public boolean isSpecial() {
        return true;
    }

    @Override
    public RecipeSerializer<AltarRecipe> getSerializer() {
        return InitRecipes.ALTAR_RECIPE_SERIALIZER;
    }

    @Override
    public RecipeType<AltarRecipe> getType() {
        return InitRecipes.ALTAR_RECIPE;
    }

    @Override
    public RecipeBookCategory recipeBookCategory() {
        return InitRecipes.ALTAR_RECIPE_CATEGORY;
    }

    public List<Ingredient> getIngredients() {
        return ingredients;
    }

    /** 保留旧展示接口。实际结算要按玩家解析，不能把默认上限写回配方。 */
    public float getPower() {
        return cost.full() ? ServerConfig.playerPowerLimit() : cost.amount();
    }

    public AltarPower cost() {
        return cost;
    }

    public ItemStackTemplate getResult() {
        return result;
    }

    public boolean isItemCraft() {
        return entityType.equals(EntityType.getKey(EntityTypeUtil.item()));
    }

    public Identifier getEntityType() {
        return entityType;
    }

    public String getLangKey() {
        return langKey;
    }
}
