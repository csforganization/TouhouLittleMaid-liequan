package com.github.tartaricacid.touhoulittlemaid.entity.task;

import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFeedAnimalTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidHerdRoute;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidMeleeAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.misc.MonsterType;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.task.DefaultMaidTaskConfigContainer;
import com.github.tartaricacid.touhoulittlemaid.util.SoundUtil;
import com.google.common.base.Predicates;
import com.google.common.collect.Lists;
import com.mojang.datafixers.util.Pair;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.*;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

public class TaskFeedAnimal implements IAttackTask {
    public static final Identifier UID = IdentifierUtil.modLoc("feed_animal");
    private static final int MAX_STOP_ATTACK_DISTANCE = 8;

    @Override
    public Identifier getUid() {
        return UID;
    }

    @Override
    public ItemStack getIcon() {
        return Items.WHEAT.getDefaultInstance();
    }

    @Nullable
    @Override
    public SoundEvent getAmbientSound(EntityMaid maid) {
        return SoundUtil.environmentSound(maid, InitSounds.MAID_FEED_ANIMAL, 0.5f);
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createBrainTasks(EntityMaid maid) {
        var search = new HerdSearch();
        BehaviorControl<EntityMaid> supplementedTask = StartAttacking.create((level, e) -> hasAssaultWeapon(e),
                (level, e) -> search.find(e, level.getGameTime()));
        BehaviorControl<EntityMaid> findTargetTask = StopAttackingIfTargetInvalid.create(
                (level, target) -> !hasAssaultWeapon(maid) || farAway(target, maid));
        BehaviorControl<Mob> moveToTargetTask = SetWalkTargetFromAttackTargetIfTargetOutOfReach.create(0.6f);
        BehaviorControl<EntityMaid> attackTargetTask = MaidMeleeAttack.create(20);

        return Lists.newArrayList(
                Pair.of(5, new MaidFeedAnimalTask(0.6f, () -> MaidConfig.FEED_ANIMAL_MAX_NUMBER.get())),
                Pair.of(6, supplementedTask),
                Pair.of(6, findTargetTask),
                Pair.of(6, moveToTargetTask),
                Pair.of(6, attackTargetTask)
        );
    }

    // 每个大脑独立，只给没有找到目标的自动筛选留出至多 4 刻间隔。指定目标和已在攻击的目标照常逐次复核。
    private final class HerdSearch {
        private long retry;
        private long revision;

        Optional<? extends LivingEntity> find(EntityMaid maid, long time) {
            long current = maid.getItemManager().backpackRevision();
            if (time < retry && current == revision) return Optional.empty();
            var target = findFirstValidAttackTarget(maid);
            if (target.isEmpty()) {
                retry = time + 4 - Math.floorMod(time + maid.getId(), 4);
                revision = current;
            } else {
                retry = 0;
            }
            return target;
        }
    }

    private Optional<? extends LivingEntity> findFirstValidAttackTarget(EntityMaid maid) {
        if (!hasSurplus(maid)) return Optional.empty();
        List<ItemStack> samples = null;
        var route = new MaidHerdRoute();
        for (var entity : getEntities(maid).findAll(e -> eligible(maid, e))) {
            if (samples == null) {
                samples = WorkInventory.samples(maid, maid.getAvailableInv(false));
                if (samples.isEmpty()) return Optional.empty();
            }
            if (MaidFeedAnimalTask.eats((Animal) entity, samples) && route.reachableFirst(maid, entity)) return Optional.of(entity);
        }
        return Optional.ofNullable(route.alternative(maid));
    }

    private boolean hasSurplus(EntityMaid maid) {
        return MaidFeedAnimalTask.reachedLimit(getEntities(maid), maid, MaidConfig.FEED_ANIMAL_MAX_NUMBER.get() - 2);
    }

    private boolean eligible(EntityMaid maid, LivingEntity target) {
        return target instanceof Animal animal && animal.isAlive() && maid.isWithinHome(animal.blockPosition())
                && animal.getAge() == 0 && animal.canFallInLove()
                && IAttackTask.attackType(maid, target) != MonsterType.FRIENDLY;
    }

    @Override
    public boolean canAttack(EntityMaid maid, LivingEntity target) {
        // 指定目标和延续旧目标都不能绕过畜牧数量、可见性与保护规则。
        return eligible(maid, target) && getEntities(maid).contains(target) && hasSurplus(maid)
                && !WorkInventory.peek(maid, maid.getAvailableInv(false), ((Animal) target)::isFood).isEmpty();
    }

    @Override
    public List<Pair<String, Predicate<EntityMaid>>> getConditionDescription(EntityMaid maid) {
        return Lists.newArrayList(Pair.of("can_feed", Predicates.alwaysTrue()), Pair.of("assault_weapon", this::hasAssaultWeapon));
    }

    @Override
    public MenuProvider getTaskConfigGuiProvider(EntityMaid maid) {
        final int entityId = maid.getId();
        return new ExtendedMenuProvider<>() {
            @Override
            public Integer getScreenOpeningData(ServerPlayer serverPlayer) {
                return entityId;
            }

            @Override
            public Component getDisplayName() {
                return Component.literal("Maid Task Config Container");
            }

            @Override
            public AbstractMaidContainer createMenu(int index, Inventory playerInventory, Player player) {
                return new DefaultMaidTaskConfigContainer(index, playerInventory, entityId);
            }

            @Override
            public boolean shouldCloseCurrentScreen() {
                return false;
            }
        };
    }

    @Override
    public boolean isWeapon(EntityMaid maid, ItemStack stack) {
        ItemAttributeModifiers attributes = stack.get(DataComponents.ATTRIBUTE_MODIFIERS);
        if (attributes == null) return false;
        var modifiers = attributes.modifiers();
        for (int i = 0; i < modifiers.size(); i++) {
            if (modifiers.get(i).attribute().is(Attributes.ATTACK_DAMAGE)) return true;
        }
        return false;
    }

    private NearestVisibleLivingEntities getEntities(EntityMaid maid) {
        return maid.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES).orElse(NearestVisibleLivingEntities.empty());
    }

    private boolean hasAssaultWeapon(EntityMaid maid) {
        return isWeapon(maid, maid.getMainHandItem());
    }

    private boolean farAway(LivingEntity target, EntityMaid maid) {
        return maid.distanceTo(target) > MAX_STOP_ATTACK_DISTANCE;
    }

    @Override
    public String getMaidActionSummary() {
        return "Feed and breed animals";
    }
}
