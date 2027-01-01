package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.google.common.collect.ImmutableMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.function.IntSupplier;

public class MaidFeedAnimalTask extends MaidChoreTask {
    private static final int MAX_DELAY_TIME = 12;
    private final float speedModifier;
    private final IntSupplier maxAnimalCount;
    private long chatBubbleKey = -1;

    public MaidFeedAnimalTask(float speedModifier, int maxAnimalCount) {
        this(speedModifier, () -> maxAnimalCount);
    }

    public MaidFeedAnimalTask(float speedModifier, IntSupplier maxAnimalCount) {
        super(ImmutableMap.of(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES, MemoryStatus.VALUE_PRESENT,
                MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT));
        this.speedModifier = speedModifier;
        this.maxAnimalCount = maxAnimalCount;
        this.setMaxCheckRate(MAX_DELAY_TIME);
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        var visible = getEntities(maid);
        if (reachedLimit(visible, maid, maxAnimalCount.getAsInt())) {
            chatBubbleKey = maid.getChatBubbleManager().addTextChatBubbleIfTimeout(
                    "chat_bubble.touhou_little_maid.inner.feed_animal.max_number", chatBubbleKey);
            return;
        }

        // 空牧场和只有幼崽的牧场不展开星盘。食物只是本次搜索的样本，真正喂食时再扣一份。
        List<ItemStack> samples = null;
        var route = new MaidHerdRoute();
        for (var entity : visible.findAll(e -> e instanceof Animal animal && animal.isAlive() && animal.getAge() == 0
                && animal.canFallInLove() && maid.isWithinHome(animal.blockPosition()))) {
            if (samples == null) {
                samples = WorkInventory.samples(maid, maid.getAvailableInv(false));
                if (samples.isEmpty()) return;
            }
            var animal = (Animal) entity;
            var food = mealFor(animal, samples);
            if (food.isEmpty()) continue;
            if (!animal.closerThan(maid, 2)) {
                if (!route.reachableFirst(maid, animal)) continue;
                approach(maid, animal, speedModifier);
                return;
            }
            if (!MaidInteraction.visible(maid, animal)) continue;
            maid.getLookControl().setLookAt(animal);
            prepare(maid, food, held -> {
                if (!stillNear(worldIn, maid, animal) || animal.getAge() != 0 || !animal.canFallInLove()
                        || !animal.isFood(held) || reachedLimit(getEntities(maid), maid, maxAnimalCount.getAsInt())) return held;
                animal.setInLove(null);
                WorkHand.swing(maid, InteractionHand.MAIN_HAND);
                afterAction(maid);
                if (maid.getOwner() instanceof ServerPlayer serverPlayer) {
                    InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.MAID_FEED_ANIMAL);
                }
                return ItemStack.EMPTY;
            });
            return;
        }
        approach(maid, route.alternative(maid), speedModifier);
    }

    public static boolean reachedLimit(NearestVisibleLivingEntities visible, EntityMaid maid, int limit) {
        if (limit <= 0) return true;
        if (visible.nearbyEntities().size() < limit) return false;
        for (var ignored : visible.findAll(e -> e instanceof Animal && e.isAlive() && maid.isWithinHome(e.blockPosition()))) {
            if (--limit == 0) return true;
        }
        return false;
    }

    public static boolean eats(Animal animal, List<ItemStack> samples) {
        return !mealFor(animal, samples).isEmpty();
    }

    private static ItemStack mealFor(Animal animal, List<ItemStack> samples) {
        for (var sample : samples) if (animal.isFood(sample)) return sample;
        return ItemStack.EMPTY;
    }

    private NearestVisibleLivingEntities getEntities(EntityMaid maid) {
        return maid.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES).orElse(NearestVisibleLivingEntities.empty());
    }
}
