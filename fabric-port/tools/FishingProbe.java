package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidFishedEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityChair;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.MaidFishingHook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFishing;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.advancements.predicates.entity.FishingHookPredicate;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Server-only controlled bites. Loot generation, callbacks, rod damage and item/XP spawns are real. */
public final class FishingProbe implements DedicatedServerModInitializer {
    private static final class Hook extends MaidFishingHook {
        final int id;
        int events, rolls, awards, nested;

        Hook(EntityMaid maid, ServerLevel level, int id) {
            super(maid, level, 2, 100, maid.position().add(0, 0, 2));
            this.id = id;
            nibble = 2;
            check(level.addFreshEntity(this), "hook admission");
        }

        void reel(ServerLevel level) {
            onNibble(level);
        }

        void water(ServerLevel level, boolean expected) {
            setPos(8.5, 79.5, 8.5);
            checkOpenWater(blockPosition());
            check(isOpenWaterFishing() == expected, "open water");
            for (var condition : List.of(Optional.of(true), Optional.of(false), Optional.<Boolean>empty())) {
                boolean match = new FishingHookPredicate(condition).matches(this, level, position());
                check(match == (condition.isEmpty() || condition.get() == expected), "predicate");
            }
        }

        @Override
        protected List<ItemStack> getLoot(MinecraftServer server, LootParams params) {
            rolls++;
            check(params.contextMap().getOrThrow(LootContextParams.THIS_ENTITY) == this, "loot owner");
            check(params.contextMap().getOrThrow(LootContextParams.TOOL) == getMaidOwner().getMainHandItem(), "loot tool");
            check(params.getLuck() == 2 + getMaidOwner().getLuck(), "loot luck");
            return super.getLoot(server, params);
        }

        @Override
        protected void afterFishing() {
            awards++;
            super.afterFishing();
        }
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new IllegalStateException(label);
    }

    @Override
    public void onInitializeServer() {
        MaidFishedEvent.CALLBACK.register(event -> {
            if (!(event.getHook() instanceof Hook hook)) return;
            hook.events++;
            check(event.getMaid() == hook.getMaidOwner(), "owner");
            check(event.getDrops().size() == 1 && event.getDrops().getFirst().is(Items.EMERALD), "loot input");
            switch (hook.id) {
                case 2 -> {
                    event.setCanceled(true);
                    event.damageRodBy(0);
                }
                case 3 -> {
                    event.damageRodBy(3);
                    event.getDrops().clear();
                    event.getDrops().add(new ItemStack(Items.GOLD_INGOT, 2));
                }
                case 4 -> event.getDrops().clear();
                case 5 -> {
                    if (hook.events == 1) hook.nested = hook.retrieve(event.getMaid().getMainHandItem());
                }
                case 16 -> event.getDrops().getFirst().shrink(1);
                case 17 -> event.damageRodBy(2);
                case 18 -> {
                    event.setCanceled(true);
                    event.damageRodBy(2);
                }
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_fish").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        for (int id = 1; id <= 18; id++) run(ctx.getSource().getLevel(), id);
                        System.out.println("TLM_FISH done");
                        return 1;
                    } catch (RuntimeException ex) {
                        ex.printStackTrace();
                        System.out.println("TLM_FISH failed");
                        return 0;
                    }
                })));
    }

    private static EntityMaid angler(ServerLevel level, int id) {
        var spot = new Vec3(4.5 + 8 * ((id - 1) % 6), 80, 16.5 + 8 * ((id - 1) / 6));
        var chair = new EntityChair(level, spot.x, spot.y, spot.z, 0);
        var maid = new EntityMaid(level);
        maid.setUUID(new UUID(0, 4700 + id));
        maid.setPos(spot);
        maid.setNoAi(true);
        maid.setPersistenceRequired();
        maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FISHING_ROD));
        check(level.addFreshEntity(chair) && level.addFreshEntity(maid) && maid.startRiding(chair, true, true), "seat " + id);
        maid.setTask(new TaskFishing());
        return maid;
    }

    private static void run(ServerLevel level, int id) {
        var maid = angler(level, id);
        var rod = maid.getMainHandItem();
        var hook = new Hook(maid, level, id);
        check(maid.fishing == hook && !hook.canUsePortal(false), "bound " + id);
        Hook next = null;
        int replay = 0;
        boolean detached = true;
        switch (id) {
            case 1 -> {
                Vec3 pos = hook.position();
                hook.water(level, true);
                hook.setPos(pos);
            }
            case 7, 8 -> next = new Hook(maid, level, 0);
            case 9 -> {
                var other = angler(level, 19);
                hook.setOwner(other);
                detached = maid.fishing == null && other.fishing == hook;
                hook.discard();
                detached &= other.fishing == null;
            }
            case 10 -> maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
            case 11 -> maid.setTask(TaskManager.getIdleTask());
            case 12 -> maid.stopRiding();
            case 13 -> hook.setPos(maid.position().add(16, 0, 0));
            case 14 -> hook.setOnGround(true);
            case 15 -> hook.discard();
            case 17 -> {
                var replacement = new ItemStack(Items.FISHING_ROD);
                replacement.set(DataComponents.CUSTOM_NAME, Component.literal("replacement"));
                maid.setItemInHand(InteractionHand.MAIN_HAND, replacement);
            }
        }
        if (id == 8) hook.discard();
        else if (id != 9) hook.reel(level);
        if (id == 6) replay = hook.retrieve(rod);
        var box = maid.getBoundingBox().inflate(2);
        var drops = level.getEntitiesOfClass(ItemEntity.class, box);
        int emeralds = 0, gold = 0;
        for (ItemEntity drop : drops) {
            if (drop.getItem().is(Items.EMERALD)) emeralds += drop.getItem().getCount();
            if (drop.getItem().is(Items.GOLD_INGOT)) gold += drop.getItem().getCount();
        }
        int orbs = level.getEntitiesOfClass(ExperienceOrb.class, box).size();
        System.out.println("TLM_CAST " + id + " rolls=" + hook.rolls + " events=" + hook.events + " awards=" + hook.awards
                + " drops=" + drops.size() + " emerald=" + emeralds + " gold=" + gold + " xp=" + orbs
                + " damage=" + maid.getMainHandItem().getDamageValue() + " old=" + rod.getDamageValue()
                + " repeat=" + (replay + hook.nested) + " removed=" + hook.isRemoved()
                + " owner=" + (detached && maid.fishing == next));
        if (next != null) next.discard();
    }
}
