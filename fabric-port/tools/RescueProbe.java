package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidDeathEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTombstoneEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.init.InitItems.MUTE_BAUBLE;
import static com.github.tartaricacid.touhoulittlemaid.init.InitItems.ULTRAMARINE_ORB_ELIXIR;

/** Console-only damage fixtures. Observe death and grave events without changing either. */
public final class RescueProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        MaidDeathEvent.CALLBACK.register(e -> System.out.println("TLM_DEATH " + e.getMaid().getUUID()));
        MaidTombstoneEvent.CALLBACK.register(e -> System.out.println("TLM_GRAVE " + e.getMaid().getUUID()));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String stage : new String[]{"hit", "reload", "finish"}) {
                dispatcher.register(Commands.literal("tlm_rescue_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    if (stage.equals("hit")) {
                        for (int i = 0; i < 5; i++) test(level, i);
                    } else {
                        for (int i = 0; i < 3; i++) {
                            if (level.getEntity(new UUID(0, 7100 + i)) instanceof EntityMaid maid) {
                                if (stage.equals("finish") && i == 2) hit(level, maid, false);
                                show(maid, stage);
                            }
                        }
                    }
                    System.out.println("TLM_RESCUE_READY " + stage);
                    return 1;
                }));
            }
        });
    }

    private static void test(ServerLevel level, int i) {
        EntityMaid maid = new EntityMaid(level);
        maid.setUUID(new UUID(0, 7100 + i));
        maid.setOwnerReference(EntityReference.of(new UUID(0, 7200 + i)));
        maid.setPos(1.5 + i * 3, 80, 8.5);
        maid.setPersistenceRequired();
        maid.setNoAi(true);
        level.addFreshEntity(maid);
        maid.setFavorability(42);
        var slots = maid.getMaidBauble();
        ItemsUtil.setStackInSlot(slots, 0, new ItemStack(MUTE_BAUBLE));
        if (i == 0 || i == 2 || i == 4) {
            var last = new ItemStack(ULTRAMARINE_ORB_ELIXIR);
            last.setDamageValue(last.getMaxDamage() - 1);
            ItemsUtil.setStackInSlot(slots, 1, last);
        }
        if (i == 1 || i == 2 || i == 4) ItemsUtil.setStackInSlot(slots, 2, new ItemStack(Items.TOTEM_OF_UNDYING));
        show(maid, "before");
        hit(level, maid, i == 4);
        show(maid, "after");
        if (i == 2) {
            hit(level, maid, false);
            show(maid, "second");
        }
    }

    private static void hit(ServerLevel level, EntityMaid maid, boolean bypass) {
        maid.invulnerableTime = 0;
        var sources = level.damageSources();
        maid.hurtServer(level, bypass ? sources.genericKill() : sources.generic(), 100);
    }

    private static void show(EntityMaid maid, String stage) {
        var slots = maid.getMaidBauble();
        System.out.println("TLM_RESCUE " + stage + " " + maid.getUUID().getLeastSignificantBits() + " "
                + maid.getHealth() + " " + maid.getFavorability() + " " + maid.getFavorabilityManager().canAdd("Death")
                + " " + ItemUtil.getStack(slots, 0).getCount() + ItemUtil.getStack(slots, 1).getCount()
                + ItemUtil.getStack(slots, 2).getCount());
    }
}
