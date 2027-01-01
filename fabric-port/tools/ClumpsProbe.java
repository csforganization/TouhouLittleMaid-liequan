package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.mixin.accessor.ExperienceOrbAccessor;
import com.blamejared.clumps.helper.IClumpedOrb;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidPickupEvent;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/** Real Clumps distributions, player pickup and dropExperience. Test world only. */
public final class ClumpsProbe implements DedicatedServerModInitializer {
    private static final Vec3 SMALL = new Vec3(3, 80, 3);
    private static final Vec3 LARGE = new Vec3(12, 80, 12);
    private static final int XP = 129 * 2477;
    private boolean cancel;

    @Override
    public void onInitializeServer() {
        MaidPickupEvent.EXPERIENCE_RESULT.register(event -> {
            if (cancel) event.setCanceled(true);
        });
        for (String stage : List.of("start", "restart")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_clumps_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            if (stage.equals("start")) start(level);
                            else restart(level);
                            System.out.println("TLM_PROBE PASS clumps " + stage);
                        } catch (Throwable problem) {
                            problem.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + problem);
                        }
                        return 1;
                    })));
        }
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static List<ExperienceOrb> orbs(ServerLevel level, Vec3 pos) {
        return level.getEntitiesOfClass(ExperienceOrb.class, AABB.ofSize(pos, 7, 8, 7), ExperienceOrb::isAlive);
    }

    private static int total(ExperienceOrb orb) {
        var faces = ((IClumpedOrb) orb).clumps$getClumpedMap();
        return faces.entrySet().stream().mapToInt(entry -> entry.getKey() * entry.getValue()).sum();
    }

    private static ExperienceOrb small(ServerLevel level) {
        var list = orbs(level, SMALL);
        check(list.size() == 1, "expected one merged orb, got " + list.size());
        var orb = list.getFirst();
        orb.tickCount = 5;
        orb.setDeltaMovement(Vec3.ZERO);
        return orb;
    }

    private void start(ServerLevel level) {
        var maid = new EntityMaid(level);
        for (int xp : List.of(22, 6, 22)) {
            maid.setExperience(0);
            if (xp == 6) {
                ExperienceOrb.award(level, SMALL, 3);
                ExperienceOrb.award(level, SMALL, 3);
            } else ExperienceOrb.award(level, SMALL, xp);
            var orb = small(level);
            check(total(orb) == xp, "initial total");
            cancel = true;
            maid.pickupXPOrb(orb);
            cancel = false;
            check(orb.isAlive() && total(orb) == xp && maid.getExperience() == 0, "cancelled pickup");
            int pickups = 0;
            while (orb.isAlive() && pickups++ < 30) maid.pickupXPOrb(orb);
            var tool = maid.getMainHandItem();
            int cost = tool.isEmpty() ? 0 : (20 - tool.getDamageValue()) / 2;
            System.out.println("TLM_CLUMPS xp=" + xp + " pickups=" + pickups + " repairedXP=" + cost
                    + " stored=" + maid.getExperience());
            check(!orb.isAlive() && !tool.isDamaged() && maid.getExperience() + cost == xp, "non-conserving pickup");
            if (xp == 6) {
                var sword = new ItemStack(Items.IRON_SWORD);
                sword.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.MENDING), 1);
                sword.setDamageValue(20);
                maid.setItemSlot(EquipmentSlot.MAINHAND, sword);
            }
        }
        maid.setExperience(0);
        ExperienceOrb.award(level, SMALL, 22);
        var orb = small(level);
        maid.pickupXPOrb(orb);
        check(maid.getExperience() == 1 && orb.isAlive() && total(orb) == 21 && orb.getValue() == 21
                && ((ExperienceOrbAccessor) orb).tlm$count() == 3, "partial pickup");
        class Donor extends EntityMaid {
            Donor(ServerLevel world) { super(world); }
            void reward() { super.dropExperience((ServerLevel) level(), null); }
        }
        var donor = new Donor(level);
        donor.setPos(LARGE);
        donor.setExperience(XP);
        donor.reward();
        var large = orbs(level, LARGE);
        check(large.size() == 40, "large maid drop " + large.size());
        int initial = 0;
        for (var part : large) {
            int count = ((ExperienceOrbAccessor) part).tlm$count();
            check(count == 3 || count == 4, "initial Count " + count);
            initial += count;
            part.setDeltaMovement(Vec3.ZERO);
        }
        check(initial == 129, "missing initial Count " + initial);
        System.out.println("TLM_CLUMPS initial Count=" + initial + " groups=" + large.size());
        // Allow the normal entity merge to be the first consumer of the distribution.
        for (int i = 0; i < 40 && large.size() > 1; i++) {
            for (var part : large) if (part.isAlive()) level.tickNonPassenger(part);
            large = orbs(level, LARGE);
        }
        int after = large.stream().mapToInt(ClumpsProbe::total).sum();
        System.out.println("TLM_CLUMPS highXP=" + XP + " groups=40->" + large.size() + " total=" + after);
        check(large.size() == 1 && after == XP, "large merge");
    }

    private static void restart(ServerLevel level) {
        var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "OrbCollector"));
        var remaining = small(level);
        var large = orbs(level, LARGE);
        check(total(remaining) == 21 && large.size() == 1 && total(large.getFirst()) == XP, "restart");
        int before = player.totalExperience;
        remaining.playerTouch(player);
        check(!remaining.isAlive() && player.totalExperience - before == 21, "player pickup after maid");
        large.getFirst().playerTouch(player);
        check(!large.getFirst().isAlive() && player.totalExperience - before == XP + 21, "player pickup after merge");
        System.out.println("TLM_CLUMPS player after restart=21+" + XP);
    }
}
