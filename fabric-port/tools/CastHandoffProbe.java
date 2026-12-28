package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidFishedEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.ride.MaidRideFindWaterTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.fishing.DefaultFishingType;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.fishing.FishingTypeManager;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityChair;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.MaidFishingHook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFishing;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** Test-only: fail one admission, then replace and cancel hooks from inside a real catch callback. */
public final class CastHandoffProbe implements DedicatedServerModInitializer {
    private static final class Cast extends MaidRideFindWaterTask {
        Cast() {
            super(6, 3);
        }

        void startNow(ServerLevel level, EntityMaid maid) {
            start(level, maid, level.getGameTime());
        }
    }

    private static final class Hook extends MaidFishingHook {
        final int attempt;

        Hook(EntityMaid maid, Level level, Vec3 pos, int attempt) {
            super(maid, level, 0, 0, pos);
            this.attempt = attempt;
            if (attempt == 1) setUUID(maid.getUUID());
        }

        void reel(ServerLevel level) {
            nibble = 2;
            onNibble(level);
        }
    }

    private static final class Rod extends DefaultFishingType {
        int casts;
        Hook last;

        @Override
        public MaidFishingHook getFishingHook(EntityMaid maid, Level level, ItemStack stack, Vec3 pos) {
            last = new Hook(maid, level, pos, ++casts);
            return last;
        }
    }

    private static void require(boolean passed, String label) {
        if (!passed) throw new IllegalStateException(label);
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_cast_handoff").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                        System.out.println("TLM_HANDOFF done");
                        return 1;
                    } catch (RuntimeException ex) {
                        ex.printStackTrace();
                        System.out.println("TLM_HANDOFF failed");
                        return 0;
                    }
                })));
    }

    private static void run(ServerLevel level) {
        var maid = new EntityMaid(level);
        var chair = new EntityChair(level, 4.5, 80, 8.5, 0);
        maid.setUUID(new UUID(0, 4801));
        maid.setPos(chair.position());
        maid.setNoAi(true);
        maid.setPersistenceRequired();
        maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FISHING_ROD));
        require(level.addFreshEntity(chair) && level.addFreshEntity(maid) && maid.startRiding(chair, true, true), "seat");
        maid.setTask(new TaskFishing());
        var rod = new Rod();
        new FishingTypeManager().addFishingType(rod);
        var cast = new Cast();
        cast.startNow(level, maid);
        cast.startNow(level, maid);
        require(rod.casts == 1 && rod.last.isRemoved() && !maid.hasFishingHook()
                && level.getEntity(maid.getUUID()) == maid, "failed admission stuck");
        System.out.println("TLM_HANDOFF failed admission released");
        cast.startNow(level, maid);
        Hook second = rod.last;
        require(rod.casts == 2 && !second.isRemoved() && maid.fishing == second, "retry");
        int[] calls = {0};
        MaidFishedEvent.CALLBACK.register(e -> {
            if (!(e.getHook() instanceof Hook hook)) return;
            calls[0]++;
            if (hook.attempt == 2) cast.startNow(level, maid);
            if (hook.attempt == 3) maid.stopRiding();
        });
        // This fixture runs inside a single frozen server command. Advance only the maid's action clock.
        second.reel(level);
        require(calls[0] == 0 && !second.isRemoved() && maid.fishing == second, "same-tick reel");
        maid.tickCount += 4;
        second.reel(level);
        require(calls[0] == 0 && !second.isRemoved() && maid.fishing == second, "overlapping swing");
        maid.tickCount++;
        second.reel(level);
        Hook third = rod.last;
        require(rod.casts == 3 && second.isRemoved() && maid.fishing == third && !third.isRemoved(), "handoff");
        second.onClientRemoval();
        require(maid.fishing == third, "late cleanup");
        third.reel(level);
        require(calls[0] == 1 && !third.isRemoved() && maid.fishing == third, "recast swing");
        maid.tickCount += 5;
        third.reel(level);
        var area = maid.getBoundingBox().inflate(6);
        require(calls[0] == 2 && third.isRemoved() && !maid.hasFishingHook() && !maid.isPassenger()
                && maid.getMainHandItem().getDamageValue() == 0 && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty()
                && level.getEntitiesOfClass(ExperienceOrb.class, area).isEmpty(), "replaced/dismounted reward");
        System.out.println("TLM_HANDOFF retry, no early reel, callback recast, old cleanup, dismount: 0 damage 0 loot 0 XP");
    }
}
