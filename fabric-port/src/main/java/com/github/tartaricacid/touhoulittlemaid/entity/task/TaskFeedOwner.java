package com.github.tartaricacid.touhoulittlemaid.entity.task;

import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.api.task.IFeedTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFeedOwnerTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MealItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.github.tartaricacid.touhoulittlemaid.util.SoundUtil;
import com.google.common.collect.Lists;
import com.mojang.datafixers.util.Pair;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.item.consume_effects.ClearAllStatusEffectsConsumeEffect;
import net.minecraft.world.item.consume_effects.ConsumeEffect;
import net.minecraft.world.item.consume_effects.RemoveStatusEffectsConsumeEffect;

import javax.annotation.Nullable;
import java.util.List;

//FIXME EffectCures API removed, need to find replacement for milk cure check

public class TaskFeedOwner implements IFeedTask {
    public static final Identifier UID = IdentifierUtil.modLoc("feed");

    @Override
    public Identifier getUid() {
        return UID;
    }

    @Override
    public ItemStack getIcon() {
        return Items.COOKED_BEEF.getDefaultInstance();
    }

    private boolean canRemoveEffect(List<ConsumeEffect> consumeEffects, MobEffectInstance effect) {
        for (ConsumeEffect consumeEffect : consumeEffects) {
            if (consumeEffect instanceof RemoveStatusEffectsConsumeEffect(var effects)) {
                if (effects.contains(effect.getEffect())) {
                    return true;
                }
            } else if (consumeEffect instanceof ClearAllStatusEffectsConsumeEffect c) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isFood(ItemStack stack, Player owner) {
        if (MealItems.isBag(stack)) return MealItems.nutrition(stack) != null && stack.getUseDuration(owner) > 0;
        Consumable consumable = stack.get(DataComponents.CONSUMABLE);
        if (consumable == null) return MealItems.isSpecialDrink(stack) && stack.getUseDuration(owner) > 0;

        List<ConsumeEffect> el = consumable.onConsumeEffects();
        if (stack.getItem() == Items.MILK_BUCKET) {
            for (MobEffectInstance effect : owner.getActiveEffects()) {
                if (isHarmfulEffect(effect) && effect.getDuration() > 60 && canRemoveEffect(el, effect)) {
                    return true;
                }
            }
            return false;
        }
        if (!stack.has(DataComponents.FOOD) && !MealItems.isSpecialDrink(stack)) return false;
        // 数据包声明的饮品也要看实际组件，避免把带有中毒等负面效果的食物喂给主人。
        for (int i = 0; i < el.size(); i++) {
            if (el.get(i) instanceof ApplyStatusEffectsConsumeEffect effects) {
                for (var effect : effects.effects()) if (isHarmfulEffect(effect)) return false;
            }
        }
        return true;
    }

    public static boolean needsFoodOrTreatment(Player owner) {
        if (owner.getFoodData().needsFood() || owner.getHealth() * 2 < owner.getMaxHealth() || owner.hasEffect(MobEffects.POISON)) return true;
        if (!owner.getActiveEffects().isEmpty()) {
            for (var effect : owner.getActiveEffects()) {
                if (effect.getDuration() > 60 && isHarmfulEffect(effect)) return true;
            }
        }
        return false;
    }

    @Override
    public boolean enableEating(EntityMaid maid) {
        // 喂食任务的口粮留给主人，紧急回血和水下呼吸依然独立处理。
        return false;
    }

    @Override
    public Priority getPriority(ItemStack stack, Player owner) {
        if (stack.is(Items.MILK_BUCKET)) {
            return Priority.HIGH;
        }

        // 蜂蜜瓶可以清除中毒效果，所以当玩家拥有中毒效果时，应当优先使用
        if (stack.is(Items.HONEY_BOTTLE) && owner.hasEffect(MobEffects.POISON)) {
            return Priority.HIGH;
        }

        if (stack.is(Items.GOLDEN_APPLE)) {
            if (owner.getHealth() * 2 < owner.getMaxHealth()) {
                return Priority.HIGH;
            } else {
                return Priority.LOWEST;
            }
        }

        if (MealItems.isDrink(stack) && !stack.has(DataComponents.FOOD)) {
            return owner.getFoodData().needsFood() ? Priority.LOW : Priority.NONE;
        }
        if (stack.has(DataComponents.FOOD) || MealItems.isBag(stack)) {
            FoodData foodData = owner.getFoodData();
            if (!foodData.needsFood()) {
                return Priority.LOWEST;
            }
            FoodProperties food = MealItems.nutrition(stack);
            int heal = 0;
            if (food != null) {
                heal = food.nutrition();
            }
            int hunger = 20 - foodData.getFoodLevel();
            if (heal >= hunger) {
                return Priority.HIGH;
            } else {
                return Priority.LOW;
            }
        }

        return Priority.NONE;
    }

    @Override
    public ItemStack feed(ItemStack stack, Player owner) {
        // 由原版处理消耗效果、声音及 USE_REMAINDER（包括堆叠时给玩家的额外容器）。
        return stack.finishUsingItem(owner.level, owner);
    }

    @Nullable
    @Override
    public SoundEvent getAmbientSound(EntityMaid maid) {
        return SoundUtil.environmentSound(maid, InitSounds.MAID_FEED, 0.3f);
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createBrainTasks(EntityMaid maid) {
        return Lists.newArrayList(Pair.of(5, new MaidFeedOwnerTask(this, 2, 0.6f)));
    }

    private static boolean isHarmfulEffect(MobEffectInstance effect) {
        return effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL;
    }

    @Override
    public String getMaidActionSummary() {
        return "Offer the hungry owner food, tea or alcoholic drinks";
    }
}
