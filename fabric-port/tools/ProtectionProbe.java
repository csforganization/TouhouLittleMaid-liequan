package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.item.bauble.BaubleManager;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.init.InitItems.*;

/** Compare actual slots with both public bauble queries before the next tick can prune stale entries. */
public final class ProtectionProbe implements DedicatedServerModInitializer {
    private static final Item[] ITEMS = {FIRE_PROTECT_BAUBLE, FALL_PROTECT_BAUBLE, MAGIC_PROTECT_BAUBLE,
            DROWN_PROTECT_BAUBLE, EXPLOSION_PROTECT_BAUBLE, PROJECTILE_PROTECT_BAUBLE,
            ULTRAMARINE_ORB_ELIXIR, Items.TOTEM_OF_UNDYING, PROJECTILE_PROTECT_BAUBLE};

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String stage : new String[]{"hit", "tick", "reload"}) {
                dispatcher.register(Commands.literal("tlm_protect_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    if (stage.equals("hit")) {
                        for (int i = 0; i < ITEMS.length; i++) exercise(level, i);
                        continuation(level);
                    } else {
                        for (var entity : level.getAllEntities()) {
                            if (entity instanceof EntityMaid maid) report(maid, (int) maid.getUUID().getLeastSignificantBits() - 6800, stage);
                        }
                    }
                    System.out.println("TLM_PROTECT " + stage);
                    return 1;
                }));
            }
        });
    }

    private static void equip(EntityMaid maid, int slot, Item item, int remaining) {
        ItemStack stack = new ItemStack(item);
        if (stack.isDamageableItem()) stack.setDamageValue(stack.getMaxDamage() - remaining);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), slot, stack);
    }

    private static void exercise(ServerLevel level, int i) {
        var maid = new EntityMaid(level);
        maid.setUUID(new UUID(0, 6800 + i));
        maid.setPos(3.5 + 4 * (i % 3), 80, 3.5 + 4 * (i / 3));
        maid.setNoAi(true);
        maid.setPersistenceRequired();
        level.addFreshEntity(maid);
        equip(maid, 0, MUTE_BAUBLE, 1);
        equip(maid, 1, ITEMS[i], 1);
        if (i == 8) equip(maid, 2, ITEMS[i], 2);
        var sources = level.damageSources();
        var source = switch (i) {
            case 0 -> sources.inFire();
            case 1 -> sources.fall();
            case 2 -> sources.magic();
            case 3 -> sources.drown();
            case 4 -> sources.explosion(null, null);
            case 5, 8 -> sources.arrow(new Arrow(EntityTypes.ARROW, level), null);
            default -> sources.generic();
        };
        report(maid, i, "before");
        maid.hurtServer(level, source, i == 6 || i == 7 ? 100 : 4);
        report(maid, i, "after");
        if (i == 8) {
            for (String phase : new String[]{"wear", "broken", "damage"}) {
                maid.invulnerableTime = 0;
                maid.hurtServer(level, source, 4);
                report(maid, i, phase);
            }
        }
    }

    private static void report(EntityMaid maid, int i, String stage) {
        var h = maid.getMaidBauble();
        var second = ItemUtil.getStack(h, 2);
        System.out.println("TLM_WEAR " + stage + " " + i + " " + maid.getHealth() + " "
                + ItemUtil.getStack(h, 1).getCount() + " " + (second.isEmpty() ? 0 : second.getMaxDamage() - second.getDamageValue())
                + " " + ItemsUtil.getBaubleSlotInMaid(maid, BaubleManager.getBauble(ITEMS[i]))
                + " " + ItemsUtil.hasBaubleItemInMaid(maid, ITEMS[i]) + " "
                + (h.containsItem(MUTE_BAUBLE) && ItemUtil.getStack(h, 0).is(MUTE_BAUBLE) && h.getBaubleInSlot(0) != null));
    }

    private static void continuation(ServerLevel level) {
        var maid = new EntityMaid(level);
        equip(maid, 0, MUTE_BAUBLE, 1);
        equip(maid, 1, FIRE_PROTECT_BAUBLE, 1);
        var h = maid.getMaidBauble();
        var visited = new StringBuilder();
        boolean canceled = h.fireEvent((bauble, stack) -> {
            if (stack.is(MUTE_BAUBLE)) {
                visited.append('A');
                stack.shrink(1);
                return false;
            }
            visited.append('B');
            stack.shrink(1);
            equip(maid, 1, FALL_PROTECT_BAUBLE, 1);
            return true;
        });
        System.out.println("TLM_CONTINUE " + visited + " " + canceled + " " + h.containsItem(MUTE_BAUBLE) + " "
                + h.containsItem(FIRE_PROTECT_BAUBLE) + " " + h.containsItem(FALL_PROTECT_BAUBLE) + " "
                + h.getBaubleSlot(BaubleManager.getBauble(FALL_PROTECT_BAUBLE)) + " " + h.getBaubleSlot(BaubleManager.getBauble(MUTE_BAUBLE)));
    }
}
