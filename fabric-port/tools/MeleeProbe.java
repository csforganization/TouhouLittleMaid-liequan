package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidHurtTarget;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Weapon;

/** One direct hit per case: no AI timing, experience or item pickups between samples. */
public final class MeleeProbe implements DedicatedServerModInitializer {
    private enum Mode { HIT, IMMUNE, CANCEL, SWAP }

    private static final class Target extends Cow {
        private final Mode mode;

        Target(ServerLevel level, Mode mode) {
            super(EntityTypes.COW, level);
            this.mode = mode;
            setInvulnerable(mode == Mode.IMMUNE);
        }

        @Override
        public boolean hurtServer(ServerLevel level, DamageSource source, float damage) {
            boolean hit = super.hurtServer(level, source, damage);
            if (hit && mode == Mode.SWAP && source.getEntity() instanceof EntityMaid maid) {
                maid.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
            }
            return hit;
        }
    }

    @Override
    public void onInitializeServer() {
        MaidHurtTarget.PRE.register(event -> {
            if (event.getTarget() instanceof Target target && target.mode == Mode.CANCEL) event.setCanceled(true);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_melee").requires(source -> source.getEntity() == null).executes(ctx -> {
                    boolean ok = run(ctx.getSource().getLevel());
                    System.out.println("TLM_MELEE result=" + ok);
                    return ok ? 1 : 0;
                })));
    }

    private static boolean run(ServerLevel level) {
        boolean ok = check(level, new ItemStack(Items.IRON_SWORD), Mode.HIT, 1);
        ok &= check(level, new ItemStack(Items.IRON_AXE), Mode.HIT, 2);
        ok &= check(level, new ItemStack(Items.TRIDENT), Mode.HIT, 1);
        ok &= check(level, new ItemStack(InitItems.HAKUREI_GOHEI), Mode.HIT, 2);
        ok &= check(level, new ItemStack(InitItems.SANAE_GOHEI), Mode.HIT, 2);
        var custom = new ItemStack(Items.IRON_SWORD);
        custom.set(DataComponents.WEAPON, new Weapon(3));
        custom.setDamageValue(4);
        ok &= check(level, custom, Mode.HIT, 3);
        var unbreakable = new ItemStack(Items.IRON_SWORD);
        unbreakable.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
        ok &= check(level, unbreakable, Mode.HIT, 0);
        var worn = new ItemStack(Items.IRON_SWORD);
        worn.setDamageValue(worn.getMaxDamage() - 1);
        ok &= check(level, worn, Mode.HIT, 1);
        ok &= check(level, new ItemStack(Items.IRON_SWORD), Mode.SWAP, 1);
        ok &= check(level, new ItemStack(Items.IRON_SWORD), Mode.IMMUNE, 0);
        ok &= check(level, new ItemStack(InitItems.HAKUREI_GOHEI), Mode.CANCEL, 0);
        return ok;
    }

    private static boolean check(ServerLevel level, ItemStack weapon, Mode mode, int wear) {
        var maid = new EntityMaid(level);
        maid.setItemSlot(EquipmentSlot.MAINHAND, weapon);
        maid.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TRIDENT));
        var target = new Target(level, mode);
        var item = weapon.getItem();
        int start = weapon.getDamageValue();
        int end = start + wear;
        boolean breaks = end >= weapon.getMaxDamage();
        float hp = target.getHealth();
        boolean result = maid.doHurtTarget(level, target);
        var hand = maid.getMainHandItem();
        boolean hit = mode == Mode.HIT || mode == Mode.SWAP;
        boolean ok = result == (mode != Mode.IMMUNE) && (hit ? target.getHealth() < hp : target.getHealth() == hp)
                && (breaks ? weapon.isEmpty() : weapon.getItem() == item && weapon.getDamageValue() == end)
                && (mode == Mode.SWAP ? hand.getItem() == Items.IRON_AXE && hand.getDamageValue() == 0
                                      : breaks ? hand.isEmpty() : hand == weapon)
                && maid.getOffhandItem().getItem() == Items.TRIDENT && maid.getOffhandItem().getDamageValue() == 0;
        System.out.println("TLM_MELEE " + item + " " + mode + " hp=" + hp + "->" + target.getHealth()
                + " damage=" + start + "->" + (weapon.isEmpty() ? "broken" : weapon.getDamageValue())
                + " expected=" + (breaks ? "broken" : end) + " hand=" + hand + ":" + hand.getDamageValue() + " ok=" + ok);
        return ok;
    }
}
