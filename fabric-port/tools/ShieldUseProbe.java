package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidUseShieldTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskAttack;
import com.github.tartaricacid.touhoulittlemaid.init.InitAttribute;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

import java.util.UUID;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/** Drive the two real attack task factories on a frozen server, then let normal use/AI ticks finish. */
public final class ShieldUseProbe implements DedicatedServerModInitializer {
    private static void sample(EntityMaid m, String stage, int id, boolean started) {
        System.out.println("TLM_SHIELD " + stage + " " + id + " " + m.tickCount + " " + started + " "
                + (m.isUsingItem() ? m.getUsedItemHand().name() : "-") + " " + m.getUseItem().getItem() + " "
                + m.getUseItemRemainingTicks() + " " + m.getMainHandItem().getItem() + " " + m.getOffhandItem().getItem()
                + " " + m.getHideInv().getAmountAsInt(0) + " " + m.hasEffect(MobEffects.WATER_BREATHING) + " " + m.getHealth());
    }

    private static void hit(ServerLevel level, EntityMaid m) {
        Arrow arrow = new Arrow(EntityTypes.ARROW, level);
        arrow.setPos(m.position().add(m.getLookAngle().scale(2)));
        m.hurtServer(level, level.damageSources().arrow(arrow, null), 1);
    }

    private static void drink(EntityMaid m, boolean off) {
        if (m.isUsingItem()) m.stopUsingItem();
        if (off && !ItemsUtil.insertItemStacked(m.getHideInv(), m.getOffhandItem(), false, null).isEmpty()) {
            throw new IllegalStateException("occupied hidden slot");
        }
        var hand = off ? OFF_HAND : MAIN_HAND;
        m.setItemInHand(hand, PotionContents.createItemStack(Items.POTION, Potions.WATER_BREATHING));
        m.startUsingItem(hand);
    }

    private static void begin(ServerLevel level, EntityMaid m, int id) {
        m.setItemInHand(OFF_HAND, new ItemStack(Items.SHIELD));
        if (id != 9) m.getAttribute(InitAttribute.MAID_PASSIVE_USE_SHIELD_TICK).setBaseValue(id == 11 ? 0 : id == 12 ? 1 : 12);
        if (id == 1 || id == 2) drink(m, false);
        if (id == 8) {
            m.setItemInHand(MAIN_HAND, new ItemStack(Items.BOW));
            m.startUsingItem(MAIN_HAND);
        }
        if (id == 13) m.startUsingItem(OFF_HAND);
        if (id >= 7 && id <= 12 || id == 15) hit(level, m);
        boolean started = false;
        sample(m, "before", id, false);
        if (id <= 6 || id == 10 || id == 13 || id == 14 || id >= 17) {
            var target = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
            target.setPos(m.getX(), m.getY(), m.getZ() + (id == 17 ? 8 : 3));
            m.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
            TaskAttack attack = new TaskAttack();
            var tasks = id % 2 == 0 ? attack.createRideBrainTasks(m) : attack.createBrainTasks(m);
            var task = tasks.stream().map(pair -> pair.getSecond()).filter(MaidUseShieldTask.class::isInstance)
                    .map(MaidUseShieldTask.class::cast).findFirst().orElseThrow();
            long time = level.getGameTime();
            started = task.tryStart(level, m, time);
            if (started) task.tickOrStop(level, m, time);
            sample(m, "near", id, started);
            if (id == 5 || id == 6) drink(m, id == 6);
            if (id == 14) {
                m.stopUsingItem();
                hit(level, m);
            }
            if (id == 18) {
                m.stopUsingItem();
                task.tickOrStop(level, m, time + 1);
                System.out.println("TLM_DISARM " + task.getStatus());
            }
            sample(m, "handoff", id, started);
            m.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            if (started && task.getStatus().name().equals("RUNNING")) task.tickOrStop(level, m, time + 2);
        }
        if (id == 7 || id == 8 || id == 16) drink(m, true);
        if (id == 15) {
            m.stopUsingItem();
            m.startUsingItem(OFF_HAND);
        }
        sample(m, "exit", id, started);
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((d, c, s) -> {
            for (String step : new String[]{"begin", "early", "elapsed", "consumed", "expired", "reload"}) {
                d.register(Commands.literal("tlm_shield_" + step).requires(src -> src.getEntity() == null).executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    for (int id = 1; id <= 18; id++) {
                        if (!(level.getEntity(new UUID(0, 9900 + id)) instanceof EntityMaid m)
                                || !m.entityTags().contains("shield_fixture")) throw new IllegalStateException("fixture " + id);
                        if (step.equals("begin")) {
                            try {
                                begin(level, m, id);
                            } catch (RuntimeException error) {
                                error.printStackTrace(System.out);
                                throw error;
                            }
                        } else {
                            sample(m, step, id, false);
                            if (step.equals("expired") && m.isUsingItem()) m.stopUsingItem();
                        }
                    }
                    System.out.println("TLM_SHIELD_DONE " + step);
                    return 1;
                }));
            }
        });
    }
}
