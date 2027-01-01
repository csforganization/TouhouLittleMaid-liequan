package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.mixin.accessor.ExperienceOrbAccessor;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkGrip;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.Arrays;
import java.util.UUID;

public final class InventoryRecoveryProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_repair").requires(source -> source.getEntity() == null).executes(ctx -> {
                    verify(ctx.getSource().getLevel());
                    System.out.println("TLM_REPAIR passed");
                    return 1;
                })));
    }

    private static ItemStack worn(ServerLevel level, Item item, int damage) {
        var stack = new ItemStack(item);
        stack.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.MENDING), 1);
        stack.setDamageValue(damage);
        return stack;
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException("TLM_REPAIR failed: " + detail);
    }

    private static void verify(ServerLevel level) {
        EntityMaid maid = new EntityMaid(level);
        maid.setExperience(0);
        var gear = maid.getMaidBauble();
        var inventory = maid.getMaidInv();
        maid.setItemSlot(EquipmentSlot.MAINHAND, worn(level, Items.IRON_SWORD, 4));
        maid.setItemSlot(EquipmentSlot.OFFHAND, worn(level, Items.SHIELD, 2));
        maid.setItemSlot(EquipmentSlot.HEAD, worn(level, Items.IRON_HELMET, 4));
        ItemsUtil.setStackInSlot(gear, 29, worn(level, InitItems.FIRE_PROTECT_BAUBLE, 6));
        ItemsUtil.setStackInSlot(gear, 0, worn(level, InitItems.ULTRAMARINE_ORB_ELIXIR, 3));
        ItemsUtil.setStackInSlot(inventory, 1, worn(level, Items.IRON_PICKAXE, 10));
        ExperienceOrb orb = new ExperienceOrb(level, 0, 80, 0, 9);
        orb.tickCount = 5;
        ((ExperienceOrbAccessor) orb).tlm$setCount(2);
        maid.pickupXPOrb(orb);
        check(orb.isAlive() && orb.getValue() == 9 && ((ExperienceOrbAccessor) orb).tlm$count() == 1, "merged XP");
        check(!maid.getMainHandItem().isDamaged() && !maid.getOffhandItem().isDamaged()
                && !maid.getItemBySlot(EquipmentSlot.HEAD).isDamaged(), "armor and hands");
        check(ItemUtil.getStack(gear, 29).is(InitItems.FIRE_PROTECT_BAUBLE)
                && !ItemUtil.getStack(gear, 29).isDamaged(), "bauble writeback");
        check(ItemUtil.getStack(gear, 0).getDamageValue() == 3 && ItemUtil.getStack(inventory, 1).getDamageValue() == 10
                && maid.getExperience() == 1, "remaining XP or blocklist");
        maid.pickupXPOrb(orb);
        maid.pickupXPOrb(orb);
        check(!orb.isAlive() && maid.getExperience() == 10, "orb spent twice");
        maid.pickupPowerPoint(new EntityPowerPoint(level, 0, 80, 0, 12));
        check(ItemUtil.getStack(inventory, 1).getDamageValue() == 4 && maid.getExperience() == 10, "P repair");
        gear.fireEvent((bauble, stack) -> {
            if (stack.is(InitItems.FIRE_PROTECT_BAUBLE)) stack.shrink(1);
            return false;
        });
        check(gear.getBaubleInSlot(29) == null && ItemUtil.getStack(gear, 29).isEmpty(), "broken bauble cache");
        storedExperience(level, maid);
    }

    private static void advance(ServerLevel level, EntityMaid maid) {
        for (int i = 0; i < 20; ++i) level.tickNonPassenger(maid);
    }

    private static int[] wear(EntityMaid maid) {
        return new int[]{maid.getMainHandItem().getDamageValue(), maid.getOffhandItem().getDamageValue(),
                maid.getItemBySlot(EquipmentSlot.CHEST).getDamageValue(), ItemUtil.getStack(maid.getMaidBauble(), 29).getDamageValue()};
    }

    private static void storedExperience(ServerLevel level, EntityMaid maid) {
        boolean enabled = ServerConfig.MEND_WITH_STORED_XP.get();
        int interval = ServerConfig.MEND_INTERVAL.get();
        int min = ServerConfig.MEND_MIN.get();
        int max = ServerConfig.MEND_MAX.get();
        try {
            check(enabled && interval == 20 && min == 2 && max == 4, "unexpected mending defaults");
            defaultMending(level);
            ServerConfig.MEND_INTERVAL.set(1);
            ServerConfig.MEND_MAX.set(6);
            exerciseMending(level, maid);
        } finally {
            ServerConfig.MEND_WITH_STORED_XP.set(enabled);
            ServerConfig.MEND_INTERVAL.set(interval);
            ServerConfig.MEND_MIN.set(min);
            ServerConfig.MEND_MAX.set(max);
            maid.discard();
        }
    }

    private static void defaultMending(ServerLevel level) {
        var maid = new EntityMaid(level);
        maid.setNoAi(true);
        maid.setTame(true, false);
        maid.setOwnerReference(EntityReference.of(new UUID(0, 1822)));
        maid.setPickup(false);
        maid.snapTo(8.5, 80, 8.5, 0, 0);
        maid.setNoGravity(true);
        var sword = worn(level, Items.DIAMOND_SWORD, 1000);
        maid.setItemSlot(EquipmentSlot.MAINHAND, sword);
        maid.setExperience(500);
        check(level.addFreshEntity(maid), "spawn for default mending");
        maid.getRandom().setSeed(1822);
        int[] repairs = new int[3];
        int last = -1;
        for (int tick = 0; tick < 72000; tick++) {
            int xp = maid.getExperience();
            int damage = sword.getDamageValue();
            level.tickNonPassenger(maid);
            int delta = damage - sword.getDamageValue();
            check(xp - maid.getExperience() == (delta + 1) / 2, "wrong XP cost at tick " + tick);
            if (delta == 0) continue;
            check(delta >= 2 && delta <= 4 && (last < 0 || tick - last == 400), "default repair at tick " + tick);
            last = tick;
            repairs[delta - 2]++;
        }
        check(Arrays.stream(repairs).sum() == 180 && Arrays.stream(repairs).allMatch(n -> n > 0), "default repair count");
        System.out.println("TLM_MEND default ticks=72000 rounds=180 amounts2to4=" + Arrays.toString(repairs)
                + " restored=" + (1000 - sword.getDamageValue()) + " spentXP=" + (500 - maid.getExperience()));
        maid.discard();
    }

    private static void exerciseMending(ServerLevel level, EntityMaid maid) {
        maid.setNoAi(true);
        maid.setTame(true, false);
        maid.setOwnerReference(EntityReference.of(new UUID(0, 1821)));
        maid.setPickup(false);
        maid.snapTo(8.5, 80, 8.5, 0, 0);
        maid.setNoGravity(true);
        check(level.addFreshEntity(maid), "spawn");
        var gear = maid.getMaidBauble();
        maid.setExperience(100);
        maid.setItemSlot(EquipmentSlot.MAINHAND, worn(level, Items.IRON_SWORD, 100));
        maid.setItemSlot(EquipmentSlot.OFFHAND, worn(level, Items.SHIELD, 100));
        maid.setItemSlot(EquipmentSlot.CHEST, worn(level, Items.IRON_CHESTPLATE, 100));
        var plain = new ItemStack(Items.IRON_BOOTS);
        plain.setDamageValue(5);
        maid.setItemSlot(EquipmentSlot.FEET, plain);
        ItemsUtil.setStackInSlot(gear, 29, worn(level, InitItems.FIRE_PROTECT_BAUBLE, 100));
        maid.getRandom().setSeed(1821);
        int[] chosen = new int[4];
        int[] amounts = new int[5];
        for (int round = 0; round < 24; round++) {
            int xp = maid.getExperience();
            int[] before = wear(maid);
            advance(level, maid);
            int[] after = wear(maid);
            int changed = 0;
            for (int slot = 0; slot < after.length; slot++) {
                int repair = before[slot] - after[slot];
                if (repair == 0) continue;
                check(2 <= repair && repair <= 6, "random repair " + repair);
                check(xp - maid.getExperience() == (repair + 1) / 2, "XP spent on " + repair);
                amounts[repair - 2]++;
                chosen[slot]++;
                changed++;
            }
            check(changed == 1, "changed " + changed + " items in round " + round);
        }
        System.out.println("TLM_MEND slots=" + Arrays.toString(chosen) + " amounts2to6=" + Arrays.toString(amounts)
                + " xp=" + maid.getExperience());
        check(Arrays.stream(chosen).allMatch(n -> n > 0) && Arrays.stream(amounts).filter(n -> n > 0).count() > 1,
                "slot or amount did not vary");
        maid.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        maid.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        ItemsUtil.setStackInSlot(gear, 29, ItemStack.EMPTY);
        ServerConfig.MEND_MIN.set(6);
        maid.getMainHandItem().setDamageValue(7);
        maid.setExperience(2);
        ServerConfig.MEND_WITH_STORED_XP.set(false);
        advance(level, maid);
        check(maid.getExperience() == 2 && maid.getMainHandItem().getDamageValue() == 7, "switch ignored");
        ServerConfig.MEND_WITH_STORED_XP.set(true);
        advance(level, maid);
        check(maid.getExperience() == 0 && maid.getMainHandItem().getDamageValue() == 3, "XP budget");
        advance(level, maid);
        check(maid.getExperience() == 0 && maid.getMainHandItem().getDamageValue() == 3, "free repair");
        maid.setExperience(5);
        advance(level, maid);
        check(maid.getExperience() == 3 && !maid.getMainHandItem().isDamaged(), "odd damage cost");
        maid.getMainHandItem().setDamageValue(1);
        advance(level, maid);
        check(maid.getExperience() == 2 && !maid.getMainHandItem().isDamaged(), "single wear cannot be free");
        var grip = WorkGrip.prepare(maid, ItemUtil.getStack(maid.getMaidInv(), 1));
        check(grip != null && grip.active(maid), "draw tool");
        advance(level, maid);
        check(grip.active(maid) && maid.equippedMainHand().getDamageValue() == 4, "borrowed tool");
        grip.finish(maid, null);
        check(maid.getExperience() == 2 && maid.getMainHandItem().is(Items.IRON_SWORD)
                && ItemUtil.getStack(gear, 0).getDamageValue() == 3 && ItemUtil.getStack(maid.getMaidInv(), 1).getDamageValue() == 4
                && maid.getItemBySlot(EquipmentSlot.FEET).getDamageValue() == 5, "blocklist, backpack or plain gear");
        ServerConfig.MEND_INTERVAL.set(3);
        for (var hand : InteractionHand.values()) {
            var using = worn(level, hand == InteractionHand.MAIN_HAND ? Items.BOW : Items.SHIELD, 10);
            maid.setItemInHand(hand, using);
            maid.setExperience(Integer.MAX_VALUE);
            maid.startUsingItem(hand);
            for (int i = 0; i < 3; ++i) advance(level, maid);
            check(maid.getUseItem() == using && using.getDamageValue() == 4 && maid.getExperience() == Integer.MAX_VALUE - 3,
                    "active " + hand + ", wear " + using.getDamageValue() + ", XP " + maid.getExperience());
            maid.stopUsingItem();
            maid.setItemInHand(hand, ItemStack.EMPTY);
        }
    }
}
