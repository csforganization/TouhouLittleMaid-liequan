package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskIdle;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidAnimationPackage;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Real idle brains on eight parallel routes, then an isolated interruption between aiming and throwing. */
public final class SnowFollowProbe implements DedicatedServerModInitializer {
    private static final int DEPART = 40, ARRIVE = DEPART + 320, FINISH = ARRIVE + 180;
    private final List<Lane> lanes = new ArrayList<>();
    private int tick;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_snow_follow").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        var level = ctx.getSource().getLevel();
                        for (String name : List.of("plain", "cold", "warm_snow", "walk", "sprint", "four", "eight", "mixed")) {
                            lanes.add(new Lane(level, name, lanes.size()));
                        }
                        System.out.println("TLM_FOLLOW start");
                    } catch (RuntimeException | AssertionError error) {
                        error.printStackTrace();
                        System.out.println("TLM_FOLLOW fail " + error);
                    }
                    return 1;
                })));
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Snowball ball) {
                for (var lane : lanes) if (ball.getOwner() == lane.maid) lane.shot();
            }
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (lanes.isEmpty() || tick >= FINISH || !server.tickRateManager().runsNormally()) return;
            tick++;
            for (var lane : lanes) lane.moveOwner();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (lanes.isEmpty() || !server.tickRateManager().runsNormally()) return;
            for (var lane : lanes) lane.sample();
            if (tick == FINISH) {
                for (var lane : lanes) lane.report();
                try {
                    checkInterruption(lanes.get(3).owner);
                    System.out.println("TLM_INTERRUPT pass");
                } catch (RuntimeException | AssertionError error) {
                    error.printStackTrace();
                    System.out.println("TLM_INTERRUPT fail " + error);
                }
                lanes.clear();
                System.out.println("TLM_FOLLOW end");
            }
        });
    }

    private static void checkInterruption(FakePlayer owner) {
        ServerLevel level = owner.level();
        var maid = new EntityMaid(level);
        maid.snapTo(owner.getX() + 5, 80, owner.getZ(), 90, 0);
        maid.setTame(true, false);
        maid.setOwner(owner);
        maid.setOnGround(true);
        if (!level.addFreshEntity(maid)) throw new AssertionError("interrupt fixture");
        var brain = maid.getBrain();
        brain.setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                new NearestVisibleLivingEntities(level, maid, List.of(owner)));
        var tasks = new TaskIdle().createBrainTasks(maid);
        var select = tasks.getFirst().getSecond();
        var fight = tasks.getLast().getSecond();
        owner.setLastClientInput(new Input(true, false, false, false, false, false, false));
        if (select.tryStart(level, maid, 0)) throw new AssertionError("movement input before the first step");
        owner.setLastClientInput(Input.EMPTY);
        if (!select.tryStart(level, maid, 1) || !fight.tryStart(level, maid, 1)) throw new AssertionError("idle");
        maid.getRandom().setSeed(42);
        fight.tickOrStop(level, maid, 2);
        if (maid.getTarget() != owner || maid.getAnimationManager().animationId != MaidAnimationPackage.NONE) {
            throw new AssertionError("no aim or server animation lock");
        }
        // A walk target exists one tick before navigation starts. Interrupt the pending shot in that gap.
        var walk = new WalkTarget(owner, 0.6F, 2);
        brain.setMemory(MemoryModuleType.WALK_TARGET, walk);
        fight.tickOrStop(level, maid, 3);
        if (maid.getTarget() != null || maid.getFavorability() != 0 || brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null) != walk) {
            throw new AssertionError("throw, reward or lost route after interruption");
        }
        select.doStop(level, maid, 3);
        if (select.tryStart(level, maid, 4)) throw new AssertionError("selected on pending route");
        brain.eraseMemory(MemoryModuleType.WALK_TARGET);
        if (!maid.getNavigation().moveTo(owner, 0.6) || select.tryStart(level, maid, 5)) {
            throw new AssertionError("active navigation");
        }
        maid.getNavigation().stop();
        if (!select.tryStart(level, maid, 6)) throw new AssertionError("did not resume");
        maid.discard();
    }

    private final class Lane {
        final String name;
        final FakePlayer owner;
        final EntityMaid maid;
        final double z;
        double peak, arrival, lastX = 5.5;
        int warps, stalled, longest, ownRoute, conflicts, before, during, after, stoppedPickup;

        Lane(ServerLevel level, String name, int index) {
            this.name = name;
            z = index * 16 + 8.5;
            owner = FakePlayer.get(level, new GameProfile(new UUID(0, 42100 + index), "SnowOwner" + index));
            moveOwner();
            level.addNewPlayer(owner);
            maid = new EntityMaid(level);
            maid.snapTo(lastX, height(lastX), z, -90, 0);
            maid.setTame(true, false);
            maid.setOwner(owner);
            maid.setPickup(false);
            maid.getSchedulePos().changeHomeMode(maid, false);
            if (!level.addFreshEntity(maid) || maid.getOwner() != owner || maid.getHomeRadius() != 8) {
                throw new AssertionError("spawn or radius " + name);
            }
            maid.getRandom().setSeed(814);
        }

        double height(double x) {
            return 80 + switch (name) {
                case "four" -> 0.375;
                case "eight" -> 0.875;
                case "mixed" -> ((int) x / 8) % 2 == 0 ? 0 : 0.375;
                default -> 0;
            };
        }

        void moveOwner() {
            double speed = name.equals("sprint") ? 0.2806 : 0.216;
            double x = 8.5 + speed * (Math.clamp(tick, DEPART, ARRIVE) - DEPART);
            owner.snapTo(x, height(x), z, -90, 0);
            // FakePlayer has no connection to update its last movement packet.
            owner.setKnownMovement(tick > DEPART && tick <= ARRIVE ? new Vec3(speed, 0, 0) : Vec3.ZERO);
        }

        void shot() {
            if (tick <= DEPART) before++;
            else if (tick <= ARRIVE) during++;
            else after++;
        }

        void sample() {
            double dx = maid.getX() - lastX;
            lastX = maid.getX();
            double gap = maid.distanceTo(owner);
            if (tick == ARRIVE) arrival = gap;
            if (tick <= DEPART || tick > ARRIVE) return;
            boolean following = maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).map(target ->
                    target.getTarget() instanceof EntityTracker tracker && tracker.getEntity() == owner).orElse(false);
            boolean play = maid.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET);
            boolean pickup = maid.getAnimationManager().animationId == MaidAnimationPackage.PICK_UP_SNOWBALL;
            boolean stopped = maid.getNavigation().isDone();
            if (following) ownRoute++;
            if (following && play) conflicts++;
            if (following && stopped && pickup) stoppedPickup++;
            peak = Math.max(peak, gap);
            if (Math.abs(dx) > 3) warps++;
            stalled = gap >= 6 && Math.abs(dx) < 0.02 ? stalled + 1 : 0;
            longest = Math.max(longest, stalled);
            if ((name.equals("walk") && tick <= DEPART + 50) || Math.abs(dx) > 3) {
                System.out.printf("TLM_STEP %s %d x=%.3f dx=%.3f gap=%.3f owner=%b nav=%b play=%b pickup=%b%n",
                        name, tick, lastX, dx, gap, following, !stopped, play, pickup);
            }
        }

        void report() {
            System.out.printf("TLM_LANE name=%s warps=%d stall=%d peak=%.2f arrival=%.2f route=%d conflict=%d stoppedPickup=%d before=%d during=%d after=%d favor=%d%n",
                    name, warps, longest, peak, arrival, ownRoute, conflicts, stoppedPickup, before, during, after, maid.getFavorability());
        }
    }
}
