package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidAttackEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidDamageEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidHurtEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.commands.Commands;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.UUID;

/** Test-only console fixture. Intercept only the active maid and only during the synchronous hit. */
public final class HurtOrderProbe implements DedicatedServerModInitializer {
    private enum Case {
        FULL, FOUR, EDIT, CANCEL, ZERO, NEGATIVE, GUARD, ABSORB_GUARD, RESIST,
        LATE_CANCEL, LATE_EDIT, ATTACK_CANCEL, PLAYER, LIGHT, PARTIAL
    }

    private static final class Attacker extends ServerPlayer {
        int absorbed;

        Attacker(ServerLevel level) {
            super(level.getServer(), level, new GameProfile(new UUID(0, 6999), "TlmStats"), ClientInformation.createDefault());
        }

        @Override
        public void awardStat(Identifier key, int amount) {
            if (key.equals(Stats.DAMAGE_DEALT_ABSORBED)) absorbed += amount;
        }
    }

    private EntityMaid current;
    private Case test;
    private JsonObject row;
    private String order;

    @Override
    public void onInitializeServer() {
        MaidAttackEvent.CALLBACK.register(e -> {
            if (e.getMaid() != current) return;
            order += "A";
            row.addProperty("attack", e.getAmount());
            if (test == Case.ATTACK_CANCEL) e.setCanceled(true);
        });
        MaidHurtEvent.CALLBACK.register(e -> {
            if (e.getMaid() != current) return;
            order += "H";
            row.addProperty("hurt", e.getAmount());
            row.addProperty("wearAtHurt", wear(current));
            switch (test) {
                case EDIT -> e.setAmount(4);
                case CANCEL -> e.setCanceled(true);
                case ZERO -> e.setAmount(0);
                case NEGATIVE -> e.setAmount(-1);
            }
        });
        MaidDamageEvent.CALLBACK.register(e -> {
            if (e.getMaid() != current) return;
            order += "D";
            row.addProperty("damage", e.getAmount());
            if (test == Case.LATE_CANCEL) e.setCanceled(true);
            if (test == Case.LATE_EDIT) e.setAmount(1);
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, original, amount, blocked) -> {
            if (entity != current) return;
            order += "F";
            row.addProperty("original", original);
            row.addProperty("amount", amount);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String stage : new String[]{"prepare", "hit", "reload"}) {
                dispatcher.register(Commands.literal("tlm_hurt_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    if (stage.equals("prepare")) {
                        for (Case c : Case.values()) prepare(level, c);
                    } else {
                        Attacker attacker = new Attacker(level);
                        for (var e : level.getAllEntities()) {
                            if (e instanceof EntityMaid maid) inspect(level, maid, attacker, stage.equals("hit"));
                        }
                    }
                    System.out.println("TLM_HURT_READY " + stage);
                    return 1;
                }));
            }
        });
    }

    private static void prepare(ServerLevel level, Case c) {
        int i = c.ordinal();
        EntityMaid maid = new EntityMaid(level);
        maid.setUUID(new UUID(0, 6900 + i));
        maid.setPos(2.5 + (i % 4) * 3, 80, 2.5 + (i / 4) * 3);
        maid.setPersistenceRequired();
        maid.setNoAi(true);
        level.addFreshEntity(maid);
        if (c != Case.RESIST && c != Case.PLAYER && c != Case.LIGHT && c != Case.ABSORB_GUARD) {
            maid.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        }
        if (c != Case.PLAYER && c != Case.LIGHT && c != Case.ABSORB_GUARD) {
            maid.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 1200));
        }
        switch (c) {
            case CANCEL, ZERO, NEGATIVE, ATTACK_CANCEL, ABSORB_GUARD, PLAYER, LIGHT, PARTIAL ->
                    maid.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 1200));
        }
        switch (c) {
            case CANCEL, ZERO, NEGATIVE, ATTACK_CANCEL, GUARD, ABSORB_GUARD -> {
                ItemStack stack = new ItemStack(InitItems.PROJECTILE_PROTECT_BAUBLE);
                stack.setDamageValue(stack.getMaxDamage() - 1);
                ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, stack);
            }
        }
    }

    private static int wear(EntityMaid maid) {
        return maid.getItemBySlot(EquipmentSlot.CHEST).getDamageValue();
    }

    private void inspect(ServerLevel level, EntityMaid maid, Attacker player, boolean hit) {
        test = Case.values()[(int) maid.getUUID().getLeastSignificantBits() - 6900];
        row = new JsonObject();
        row.addProperty("case", test.name());
        row.addProperty("id", maid.getUUID().getLeastSignificantBits());
        row.addProperty("armor", maid.getArmorValue());
        if (hit) {
            row.addProperty("start", maid.getAbsorptionAmount());
            float amount = switch (test) {
                case FOUR -> 4;
                case ABSORB_GUARD, LIGHT -> 2;
                default -> 12;
            };
            var source = test == Case.PLAYER || test == Case.LIGHT ? level.damageSources().playerAttack(player)
                    : level.damageSources().arrow(new Arrow(EntityTypes.ARROW, level), null);
            order = "";
            player.absorbed = 0;
            current = maid;
            try {
                maid.hurtServer(level, source, amount);
            } finally {
                current = null;
            }
            row.addProperty("order", order);
            row.addProperty("stat", player.absorbed);
        }
        row.addProperty("wear", wear(maid));
        row.addProperty("hp", maid.getHealth());
        row.addProperty("absorb", maid.getAbsorptionAmount());
        row.addProperty("guard", ItemUtil.getStack(maid.getMaidBauble(), 0).getCount());
        System.out.println("TLM_HURT " + row);
    }
}
