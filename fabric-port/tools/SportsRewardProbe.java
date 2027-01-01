package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import io.github.hiroaaaa.ballsports.core.match.MaidPlayEvents;
import io.github.hiroaaaa.ballsports.core.registry.ModBlocks;
import io.github.hiroaaaa.ballsports.sport.baseball.core.BaseballPitchType;
import io.github.hiroaaaa.ballsports.sport.baseball.entity.BaseballEntity;
import io.github.hiroaaaa.ballsports.sport.billiards.block.BilliardsTableBlockEntity;
import io.github.hiroaaaa.ballsports.sport.billiards.core.model.ShotInput;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.phys.AABB;

import java.util.UUID;

/** Runs with the optional sports jar on the dedicated server. Never registers a replacement listener. */
public final class SportsRewardProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_sports_reward").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        exercise(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS sports");
                    } catch (Throwable problem) {
                        problem.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + problem);
                    }
                    return 1;
                })));
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static EntityMaid maid(ServerLevel level, int x) {
        var maid = new EntityMaid(level);
        maid.setNoAi(true);
        maid.setTame(true, false);
        maid.setOwnerReference(EntityReference.of(new UUID(0, 377)));
        maid.setPickup(false);
        maid.setFavorability(0);
        maid.snapTo(x + 0.5, 80, 8.5, 0, 0);
        check(level.addFreshEntity(maid), "spawn");
        return maid;
    }

    private static void reward(ServerLevel level, EntityMaid maid, int expected) {
        var points = level.getEntitiesOfClass(EntityPowerPoint.class, maid.getBoundingBox().inflate(1));
        check(maid.getFavorability() == expected && points.size() == expected
                && points.stream().allMatch(p -> p.getValue() == 5), "reward " + maid.getFavorability() + "/" + points.size());
    }

    private static void exercise(ServerLevel level) {
        ServerConfig.ACTIVITY_POWER_CHANCE.set(100);
        ServerConfig.ACTIVITY_POWER_MIN.set(0.05);
        ServerConfig.ACTIVITY_POWER_MAX.set(0.05);
        ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
        var pitcher = maid(level, 3);
        var shooter = maid(level, 8);
        var waiting = maid(level, 12);
        var start = pitcher.getEyePosition();
        var target = start.add(9, 0, 0);
        check(BaseballEntity.fire(level, start, target, BaseballPitchType.FASTBALL, 35, pitcher), "pitch");
        reward(level, pitcher, 1);
        check(BaseballEntity.fire(level, start, target, BaseballPitchType.FASTBALL, 35, pitcher), "second pitch");
        reward(level, pitcher, 1);
        MaidActivityRewards.onWork(pitcher);
        reward(level, pitcher, 1);
        MaidPlayEvents.played(level, pitcher.getUUID());
        reward(level, pitcher, 1);
        // Advance the maid only. Old P drops remain in place so both reward totals can be checked.
        for (int tick = 0; tick < 1199; tick++) level.tickNonPassenger(pitcher);
        MaidPlayEvents.played(level, pitcher.getUUID());
        reward(level, pitcher, 1);
        level.tickNonPassenger(pitcher);
        reward(level, pitcher, 1);
        MaidPlayEvents.played(level, pitcher.getUUID());
        reward(level, pitcher, 2);
        MaidActivityRewards.onWork(pitcher);
        reward(level, pitcher, 2);
        var table = new BilliardsTableBlockEntity(shooter.blockPosition().north(), ModBlocks.BILLIARDS_TABLE.defaultBlockState());
        table.setLevel(level);
        var shot = ShotInput.standard(0, 0.8, 0, 0);
        check(!table.submitShot(null, shooter), "invalid shot");
        reward(level, shooter, 0);
        check(table.submitShot(shot, shooter), "break shot");
        reward(level, shooter, 1);
        check(!table.submitShot(shot, waiting), "shot while busy");
        reward(level, waiting, 0);
        ServerConfig.ACTIVITY_PLAY_ENABLED.set(false);
        check(BaseballEntity.fire(level, target, start, BaseballPitchType.FASTBALL, 35, waiting), "pitch while disabled");
        reward(level, waiting, 0);
        ServerConfig.ACTIVITY_PLAY_ENABLED.set(true);
        MaidPlayEvents.played(level, waiting.getUUID());
        reward(level, waiting, 1);
        check(level.getEntitiesOfClass(EntityPowerPoint.class, new AABB(0, 77, 0, 16, 84, 16)).size() == 4, "extra drops");
        System.out.println("TLM_SPORTS two pitches + work + UUID = 1 roll, UUID at 1199 blocked, UUID at 1200 accepted,"
                + " billiards, rejected actions, OP toggle, 4 P drops passed");
    }
}
