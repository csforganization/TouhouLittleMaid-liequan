package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.UUID;

/** Same flat stone course compiled against the original server and the candidate. */
public final class MaidPaceProbe implements DedicatedServerModInitializer {
    private FakePlayer owner;
    private EntityMaid follower, worker;
    private ItemEntity pickup;
    private Vec3 last, lastWork;
    private int tick, steps, jobs;
    private double followPeak, workPeak, total;
    private float followSpeed, workSpeed;

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (follower == null || level != follower.level() || tick >= 100) return;
            tick++;
            var goal = follower.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
            if (goal != null && goal.getTarget() instanceof EntityTracker target && target.getEntity() == owner) {
                followSpeed = goal.getSpeedModifier();
            }
            var job = worker.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
            if (job != null && pickup.isAlive() && job.getTarget().currentPosition().distanceToSqr(pickup.position()) < 3) {
                workSpeed = job.getSpeedModifier();
                jobs++;
            }
            double step = follower.position().subtract(last).horizontalDistance();
            if (pickup.isAlive()) workPeak = Math.max(workPeak, worker.position().subtract(lastWork).horizontalDistance());
            last = follower.position();
            lastWork = worker.position();
            if (tick >= 12 && tick < 36) {
                total += step;
                followPeak = Math.max(followPeak, step);
                steps++;
            }
            // Keep the owner eight blocks ahead, within normal walking range, for the steady-state sample.
            if (tick < 36) owner.snapTo(last.x + 8, 80, 4.5, -90, 0);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            dispatcher.register(Commands.literal("tlm_pace_start").executes(ctx -> {
                ServerLevel level = ctx.getSource().getLevel();
                owner = FakePlayer.get(level, new GameProfile(new UUID(0, 314159), "PaceOwner"));
                owner.snapTo(10.5, 80, 4.5, -90, 0);
                level.addNewPlayer(owner);
                follower = spawn(level, 4.5, false);
                worker = spawn(level, 12.5, true);
                last = follower.position();
                lastWork = worker.position();
                pickup = new ItemEntity(level, 9.5, 80, 12.5, new ItemStack(Items.DIAMOND), 0, 0, 0);
                if (!level.addFreshEntity(pickup)) throw new AssertionError("drop");
                System.out.println("TLM_PROBE PASS pace start, radius=" + follower.getHomeRadius());
                return 1;
            }));
            dispatcher.register(Commands.literal("tlm_pace_result").executes(ctx -> {
                double base = follower.getAttributeBaseValue(Attributes.MOVEMENT_SPEED);
                double attribute = follower.getAttributeValue(Attributes.MOVEMENT_SPEED);
                System.out.printf(Locale.ROOT, "TLM_PROBE pace base=%.5f value=%.5f follow=%.2f mean=%.7f followPeak=%.7f"
                                + " pickup=%.2f pickupPeak=%.7f picked=%s jobTicks=%d followEnd=%.3f%n",
                        base, attribute, followSpeed, total / steps, followPeak, workSpeed, workPeak,
                        !pickup.isAlive(), jobs, follower.distanceTo(owner));
                boolean valid = steps == 24 && followSpeed > 0 && total > 3 && followPeak < 1 && workPeak > 0.1
                        && !pickup.isAlive() && jobs > 0 && base == attribute;
                ctx.getSource().getLevel().removePlayerImmediately(owner, Entity.RemovalReason.DISCARDED);
                System.out.println("TLM_PROBE " + (valid ? "PASS" : "FAIL") + " daily movement");
                return valid ? 1 : 0;
            }));
        });
    }

    private EntityMaid spawn(ServerLevel level, double z, boolean home) {
        var maid = new EntityMaid(level);
        maid.snapTo(2.5, 80, z, -90, 0);
        maid.setTame(true, false);
        maid.setOwner(owner);
        maid.setSchedule(MaidSchedule.ALL);
        maid.setHomeModeEnable(home);
        if (home) {
            maid.getSchedulePos().setWorkPos(maid.blockPosition());
            maid.getSchedulePos().setConfigured(true);
            maid.setHomeTo(maid.blockPosition(), 12);
        }
        maid.setPickup(home);
        if (!level.addFreshEntity(maid)) throw new AssertionError("maid");
        maid.getRandom().setSeed(401);
        return maid;
    }
}
