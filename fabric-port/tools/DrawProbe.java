package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.*;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.*;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.*;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.ChargedProjectiles;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static net.minecraft.world.InteractionHand.*;

/** Console-only. Run real behavior ticks with a fixed target; observe and remove shots before flight. */
public final class DrawProbe implements DedicatedServerModInitializer {
    private final List<Behavior<? super EntityMaid>> tasks = new ArrayList<>();
    private int start = -1, last = -1;

    private static EntityMaid fixture(ServerLevel level, int i) {
        var m = (EntityMaid) level.getEntity(new UUID(0, 10100 + i));
        if (m == null || !m.isNoAi() || !m.entityTags().contains("draw_test")) throw new IllegalStateException("fixture " + i);
        return m;
    }

    private static Behavior<? super EntityMaid> setup(ServerLevel level, EntityMaid m, int i) {
        int group = (i - 1) / 5, kind = (i - 1) % 5;
        m.setTask(switch (kind) {
            case 1 -> new TaskTridentAttack();
            case 2 -> new TaskDanmakuAttack();
            case 3 -> new TaskCrossBowAttack();
            default -> new TaskBowAttack();
        });
        var weapon = new ItemStack(switch (kind) {
            case 1 -> Items.TRIDENT;
            case 2 -> InitItems.HAKUREI_GOHEI;
            case 3 -> Items.CROSSBOW;
            default -> Items.BOW;
        });
        if (i == 29 || i == 34) weapon.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.of(new ItemStackTemplate(Items.ARROW)));
        m.setItemInHand(MAIN_HAND, weapon);
        if (!ItemsUtil.insertItemStacked(m.getMaidInv(), new ItemStack(Items.ARROW, 4), false, null).isEmpty()) {
            throw new IllegalStateException("ammunition");
        }
        var target = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        target.setPos(m.getX(), m.getY(), m.getZ() + 6);
        m.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        m.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(target));
        if (group == 0 || i == 29) drink(m);
        if (group == 4) {
            m.setItemInHand(OFF_HAND, new ItemStack(Items.SHIELD));
            m.startUsingItem(OFF_HAND);
        }
        if (group == 5 && i != 29) {
            m.setItemInHand(OFF_HAND, weapon);
            m.setItemInHand(MAIN_HAND, new ItemStack(Items.APPLE));
        }
        if (kind == 4) return new MaidShootTargetAnyItemTask(10, 20, stack -> stack.is(Items.BOW));
        var factory = i % 2 == 0 ? m.getTask().createRideBrainTasks(m) : m.getTask().createBrainTasks(m);
        return (Behavior<? super EntityMaid>) factory.stream().map(p -> p.getSecond()).filter(b ->
                b instanceof MaidShootTargetTask || b instanceof MaidTridentTargetTask || b instanceof MaidCrossbowAttack)
                .findFirst().orElseThrow();
    }

    private static void drink(EntityMaid m) {
        m.setItemInHand(OFF_HAND, PotionContents.createItemStack(Items.POTION, Potions.WATER_BREATHING));
        m.startUsingItem(OFF_HAND);
    }

    private static void sample(EntityMaid m, int i, int t, String state, String shot) {
        System.out.printf("TLM_DRAW %d %d %s %s %s %d %s %d %d %b %b %b %s%n", i, t, state,
                m.isUsingItem() ? m.getUsedItemHand() : "-", BuiltInRegistries.ITEM.getKey(m.getUseItem().getItem()),
                m.getTicksUsingItem(), BuiltInRegistries.ITEM.getKey(m.getMainHandItem().getItem()),
                m.getMainHandItem().getDamageValue(), m.getMaidInv().getAmountAsInt(0), m.hasEffect(MobEffects.WATER_BREATHING),
                m.isChargingCrossbow(), CrossbowItem.isCharged(m.getMainHandItem()), shot);
    }

    private void step(ServerLevel level, int t) {
        for (int i = 1; i <= 35; i++) {
            var m = fixture(level, i);
            int group = (i - 1) / 5;
            if (t == 0) {
                var task = setup(level, m, i);
                tasks.add(task);
                task.tryStart(level, m, level.getGameTime());
            }
            var task = tasks.get(i - 1);
            if (t == 5 && (group == 1 || group == 3)) {
                m.stopUsingItem();
                if (group == 1) drink(m);
                else m.startUsingItem(MAIN_HAND);
            }
            if (t == 1 && i == 34) drink(m);
            if (t == 5 && group == 6 && i != 34) m.setItemInHand(MAIN_HAND, m.getMainHandItem().copy());
            if (t == 5 && (group == 1 || group == 3 || group == 5 && i != 29) || t == 31 && group != 2 || t == 75) {
                m.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            }
            if (task.getStatus() == Behavior.Status.RUNNING) task.tickOrStop(level, m, level.getGameTime());
            var shots = level.getEntitiesOfClass(Projectile.class, m.getBoundingBox().inflate(3), p -> p.getOwner() == m);
            String shot = "-";
            for (var p : shots) {
                shot = BuiltInRegistries.ENTITY_TYPE.getKey(p.getType()).toString();
                p.discard();
                m.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            }
            if (shots.size() > 1) throw new IllegalStateException("extra shots " + i);
            if (t <= 6 || t == 19 || t == 20 || t == 25 || t == 30 || t == 31 || t == 45 || t == 76 || !shots.isEmpty()) {
                sample(m, i, t, task.getStatus().name(), shot);
            }
            if (t == 76 && m.isUsingItem()) m.stopUsingItem();
        }
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((d, c, s) -> {
            d.register(Commands.literal("tlm_draw").requires(src -> src.getEntity() == null).executes(ctx -> {
                var level = ctx.getSource().getLevel();
                start = fixture(level, 1).tickCount;
                step(level, last = 0);
                System.out.println("TLM_DRAW_BEGIN");
                return 1;
            }));
            d.register(Commands.literal("tlm_draw_reload").requires(src -> src.getEntity() == null).executes(ctx -> {
                for (int i = 1; i <= 35; i++) sample(fixture(ctx.getSource().getLevel(), i), i, 100, "RELOAD", "-");
                System.out.println("TLM_DRAW_RELOAD");
                return 1;
            }));
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (start < 0 || last >= 76) return;
            var level = server.overworld();
            int t = fixture(level, 1).tickCount - start;
            if (t > last) step(level, last = t);
        });
    }
}
