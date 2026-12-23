package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskBowAttack;
import com.github.tartaricacid.touhoulittlemaid.mixin.accessor.ArrowAccessor;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.UUID;

/** Dedicated test server only. Run each shot synchronously, advancing the real projectile to collision. */
public final class BowProbe implements DedicatedServerModInitializer {
    private static final UUID FIRST = new UUID(0, 4101);
    private static final UUID SECOND = new UUID(0, 4102);
    private static EntityMaid observing;
    private static AbstractArrow arrow;
    private static double original;

    public static void generated(AbstractArrow entity) {
        if (observing != null && entity.getOwner() == observing) {
            check(arrow == null, "duplicate projectile");
            arrow = entity;
            original = ((ArrowAccessor) entity).getTlmBaseDamage();
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String mode : new String[]{"hits", "pickup", "reload"}) {
                dispatcher.register(Commands.literal("tlm_bow_" + mode).requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    try {
                        switch (mode) {
                            case "hits" -> hits(level);
                            case "pickup" -> pickup(level);
                            case "reload" -> verifyInventory(level);
                        }
                        System.out.println("TLM_BOW done=" + mode);
                        return 1;
                    } catch (RuntimeException error) {
                        error.printStackTrace();
                        System.out.println("TLM_BOW failed=" + mode + " " + error);
                        return 0;
                    } finally {
                        arrow = null;
                    }
                }));
            }
        });
    }

    private static final class Target extends Cow {
        int expected = -1;
        int observed = -1;
        float bonus;

        Target(ServerLevel level, double x) {
            super(EntityTypes.COW, level);
            setPos(x, 80, 8.5);
            getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
            setHealth(100);
        }

        @Override
        public boolean hurtServer(ServerLevel level, DamageSource source, float damage) {
            check(source.getDirectEntity() == arrow && observed < 0, "unexpected damage source");
            float speed = (float) arrow.getDeltaMovement().length();
            float base = (float) ((ArrowAccessor) arrow).getTlmBaseDamage();
            float modified = EnchantmentHelper.modifyDamage(level, arrow.getWeaponItem(), this, source, base);
            bonus = modified - base;
            expected = (int) Math.ceil((double) speed * modified);
            observed = (int) damage;
            return super.hurtServer(level, source, damage);
        }
    }

    private static EntityMaid maid(ServerLevel level, UUID id) {
        var maid = new EntityMaid(level);
        if (id != null) maid.setUUID(id);
        maid.setPos(3.5, 80, 8.5);
        maid.setNoAi(true);
        maid.setPersistenceRequired();
        check(level.addFreshEntity(maid), "maid spawn");
        return maid;
    }

    private static void fire(ServerLevel level, EntityMaid maid, Target target, float charge, boolean infinity) {
        arrow = null;
        observing = maid;
        try {
            new TaskBowAttack().performRangedAttack(maid, target, charge);
        } finally {
            observing = null;
        }
        check(arrow != null && level.getEntity(arrow.getId()) == arrow, "factory arrow was not launched");
        check(maid.getMainHandItem().getDamageValue() == 1 && maid.getOffhandItem().getCount() == (infinity ? 1 : 0),
                "bow wear or ammo");
        check((arrow.pickup == AbstractArrow.Pickup.ALLOWED) != infinity, "pickup permission");
        check(!maid.pickupArrow(arrow, true), "caught in flight");
    }

    private static void hits(ServerLevel level) {
        var maid = maid(level, null);
        for (int attack : new int[]{1, 2, 4}) {
            maid.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(attack);
            for (String kind : new String[]{"plain", "power", "infinity", "spectral", "partial"}) {
                boolean infinity = kind.equals("infinity");
                boolean power = kind.equals("power");
                float charge = kind.equals("partial") ? 0.5F : 1;
                var bow = new ItemStack(Items.BOW);
                if (power) bow.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.POWER), 3);
                if (infinity) bow.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.INFINITY), 1);
                maid.setItemSlot(EquipmentSlot.MAINHAND, bow);
                maid.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(kind.equals("spectral") ? Items.SPECTRAL_ARROW : Items.ARROW));
                var target = new Target(level, 8.5);
                check(level.addFreshEntity(target), "target spawn");
                fire(level, maid, target, charge, infinity);
                double launch = ((ArrowAccessor) arrow).getTlmBaseDamage();
                double scaled = original * (attack / 2.0F);
                for (int i = 0; i < 10 && arrow.isAlive(); i++) arrow.tick();
                float lost = 100 - target.getHealth();
                System.out.println("TLM_SHOT difficulty=" + level.getDifficulty().getId() + " kind=" + kind
                        + " attack=" + attack + " charge=" + charge + " arrow=" + arrow.getId() + " raw=" + original
                        + " launch=" + launch + " scaled=" + scaled + " bonus=" + target.bonus + " expected="
                        + target.expected + " actual=" + lost + " ammo=" + maid.getOffhandItem().getCount());
                check(arrow.isRemoved() && target.expected > 0 && target.expected == target.observed && lost == target.expected,
                        "projectile collision or hit damage");
                check(Math.abs(target.bonus - (power ? 2 : 0)) < 0.00001F, "unexpected enchantment bonus");
                target.discard();
            }
        }
        arrow = null;
        new TaskBowAttack().performRangedAttack(maid, new Target(level, 8.5), 1);
        check(maid.getOffhandItem().isEmpty() && maid.getMainHandItem().getDamageValue() == 1, "fired without ammo");
        maid.discard();
    }

    private static ItemStack markedArrow() {
        var stack = new ItemStack(Items.SPECTRAL_ARROW);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("recovery"));
        return stack;
    }

    private static long count(EntityMaid maid) {
        var inv = maid.getAvailableInv(true);
        long count = 0;
        for (int i = 0; i < inv.size(); i++) {
            if (inv.getAmountAsLong(i) == 0) continue;
            var stack = inv.getResource(i).toStack();
            if (stack.getItem() == Items.BOW) continue;
            check(ItemStack.isSameItemSameComponents(stack, markedArrow()), "lost item components or wrong item");
            count += inv.getAmountAsLong(i);
        }
        return count;
    }

    private static void pickup(ServerLevel level) {
        var first = maid(level, FIRST);
        first.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        first.setItemSlot(EquipmentSlot.OFFHAND, markedArrow());
        fire(level, first, new Target(level, 13.5), 1, false);
        var state = (ArrowAccessor) arrow;
        for (int i = 0; i < 12 && !state.tlmInGround(); i++) arrow.tick();
        check(state.tlmInGround() && arrow.shakeTime > 0 && !first.pickupArrow(arrow, false), "shaking arrow");
        var second = maid(level, SECOND);
        first.setPos(10.5, 80, 8.25);
        second.setPos(10.5, 80, 8.75);
        for (int i = 0; i < 10 && arrow.shakeTime > 0; i++) arrow.tick();
        check(first.pickupArrow(arrow, true) && second.pickupArrow(arrow, true)
                && count(first) + count(second) == 0 && arrow.isAlive(), "simulation changed inventory");
        check(second.pickupArrow(arrow, false) && !first.pickupArrow(arrow, false) && arrow.isRemoved(), "duplicate pickup");
        verifyInventory(level);
    }

    private static void verifyInventory(ServerLevel level) {
        var first = (EntityMaid) level.getEntity(FIRST);
        var second = (EntityMaid) level.getEntity(SECOND);
        check(count(first) == 0 && count(second) == 1 && first.getMainHandItem().getItem() == Items.BOW
                && first.getMainHandItem().getDamageValue() == 1, "pickup or reload changed totals");
        for (var entity : level.getAllEntities()) check(!(entity instanceof AbstractArrow), "extra projectile");
        System.out.println("TLM_RECOVERY shooter=0 neighbor=1 marked=spectral wear=1 projectiles=0");
    }
}
