package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.mixin.accessor.ExperienceOrbAccessor;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;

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
    }
}
