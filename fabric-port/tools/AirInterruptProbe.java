package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

import java.util.UUID;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/** Isolated server only. Let the registered brain decide whether to drink or seek air. */
public final class AirInterruptProbe implements DedicatedServerModInitializer {
    // Begin a water route with no old path to transfer, then let the pool drain before walking.
    private static void idleTransition(ServerLevel level, String step) {
        if (!(level.getEntity(new UUID(0, 9807)) instanceof EntityMaid maid) || !maid.entityTags().contains("air_fixture")) {
            throw new IllegalStateException("Missing idle swimmer");
        }
        var manager = maid.getNavigationManager();
        if (step.equals("low")) {
            manager.resetNavigation();
            if (!maid.isUnderWater() || !manager.prepareAirPath(maid.blockPosition().atY(80).offset(0, 0, 5))) {
                System.out.println("TLM_IDLE_NAV cannot reach air");
                return;
            }
        }
        System.out.println("TLM_IDLE_NAV " + step + " inWater=" + maid.isInWater() + " ground=" + maid.onGround()
                + " groundNav=" + (maid.getRawNavigation() == manager.getBasicNavigation())
                + " idle=" + maid.getRawNavigation().isDone());
    }

    private static void sample(ServerLevel level, String step, int id) {
        if (!(level.getEntity(new UUID(0, 9800 + id)) instanceof EntityMaid maid) || !maid.entityTags().contains("air_fixture")) {
            throw new IllegalStateException("Missing air fixture " + id);
        }
        if (step.equals("resume")) {
            if (id >= 4) {
                System.out.println("TLM_AIR_RESUME " + id + " seeking=" + maid.getSwimManager().isGoingToBreath()
                        + " safe=" + (maid.getAirSupply() >= 290) + " groundNav="
                        + (maid.getRawNavigation() == maid.getNavigationManager().getBasicNavigation()));
            }
            return;
        }
        if (step.equals("low")) {
            maid.setAirSupply(98);
            var potion = PotionContents.createItemStack(Items.POTION, Potions.WATER_BREATHING);
            maid.setItemInHand(OFF_HAND, new ItemStack(Items.EMERALD, 3));
            if (id == 1 || id == 3) {
                maid.setItemInHand(MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                if (!ItemsUtil.insertItemStacked(maid.getAvailableBackpackInv(), potion, false, null).isEmpty()) {
                    throw new IllegalStateException("Full backpack");
                }
            } else if (id != 5) {
                maid.setItemInHand(MAIN_HAND, potion);
            }
        } else if (step.equals("interrupt")) {
            switch (id) {
                case 1 -> maid.stopUsingItem();
                case 2 -> maid.releaseUsingItem();
                case 4 -> maid.setItemInHand(MAIN_HAND, new ItemStack(Items.STICK));
                case 6 -> maid.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
            }
        }
        var swim = maid.getSwimManager();
        if (id >= 4 && (step.equals("retry") || step.equals("safe"))) {
            boolean ground = maid.getRawNavigation() == maid.getNavigationManager().getBasicNavigation();
            System.out.println("TLM_AIR_NAV " + step + " " + id + " inWater=" + maid.isInWater()
                    + " groundNav=" + ground + " swimming=" + swim.wantToSwim());
        }
        var walk = maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET)
                .map(t -> t.getTarget().currentBlockPosition().getZ()).orElse(-1);
        System.out.println("TLM_AIR " + step + " " + id + " " + maid.tickCount + " " + maid.getAirSupply()
                + " " + maid.isUnderWater() + " " + maid.isUsingItem() + " " + swim.isEatBreatheItem()
                + " " + maid.getUseItemRemainingTicks() + " " + maid.hasEffect(MobEffects.WATER_BREATHING)
                + " " + swim.isGoingToBreath() + " " + walk + " " + maid.blockPosition().getZ()
                + " " + maid.getMainHandItem().getItem() + " " + maid.getOffhandItem().getItem()
                + " " + maid.getHideInv().getAmountAsInt(0) + " " + maid.getHealth());
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String step : new String[]{"low", "start", "interrupt", "retry", "finish", "safe", "resume", "reload"}) {
                dispatcher.register(Commands.literal("tlm_air_" + step).requires(src -> src.getEntity() == null).executes(ctx -> {
                    for (int id = 1; id <= 6; id++) sample(ctx.getSource().getLevel(), step, id);
                    if (step.equals("low") || step.equals("start")) idleTransition(ctx.getSource().getLevel(), step);
                    System.out.println("TLM_AIR_DONE " + step);
                    return 1;
                }));
            }
        });
    }
}
