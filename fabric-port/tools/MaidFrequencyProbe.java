package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.TouhouLittleMaidFabric;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTickEvent;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidBehaviorPlan;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidBehavior;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidRunOne;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskDanmakuAttack;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.mojang.datafixers.util.Pair;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Inject only test behaviors into one live brain. Other maids rely on normal sensing and proximity pickup. */
public final class MaidFrequencyProbe implements DedicatedServerModInitializer {
    private final EntityMaid[] pickers = new EntityMaid[4];
    private final ItemEntity[] drops = new ItemEntity[4];
    private final int[] delays = new int[4];
    private EntityMaid guard, subject;
    private Mob enemy;
    private ItemEntity afterMove;
    private int ticks, chunks, aim, calls, second;
    private Throwable failure;
    private static final BlockPos WALL = new BlockPos(16, 80, 30);

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, selection) -> {
            for (boolean start : List.of(true, false)) {
                dispatcher.register(Commands.literal(start ? "tlm_frequency_start" : "tlm_frequency_check")
                        .requires(s -> s.getEntity() == null).executes(ctx -> {
                            try {
                                var level = ctx.getSource().getLevel();
                                if (start) setup(level);
                                else finish(level);
                                System.out.println("TLM_PROBE PASS " + (start ? "setup" : "frequency"));
                            } catch (Throwable error) {
                                error.printStackTrace();
                                System.out.println("TLM_PROBE FAIL " + error);
                            }
                            return 1;
                        }));
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (subject == null || failure != null || ticks >= 200) return;
            try {
                step(server.overworld());
            } catch (Throwable error) {
                failure = error;
            }
        });
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static EntityMaid spawn(ServerLevel level, int x, int z, boolean armed) {
        EntityMaid maid = new EntityMaid(level);
        maid.snapTo(x + 0.5, 80, z + 0.5, 0, 0);
        maid.setTame(true, false);
        maid.setOwnerReference(EntityReference.of(new UUID(171, 21)));
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setInSittingPose(true);
        maid.setPickup(!armed);
        maid.setTask(armed ? new TaskDanmakuAttack() : new TaskCollectLiquid());
        if (armed) maid.setItemSlot(EquipmentSlot.MAINHAND, InitItems.HAKUREI_GOHEI.getDefaultInstance());
        check(level.addFreshEntity(maid), "spawn");
        return maid;
    }

    private static final class Action extends Behavior<EntityMaid> {
        private final Runnable onStart;
        private int updates;
        private boolean keep = true;
        private Runnable duringTick = () -> {};

        Action(Runnable onStart) {
            super(Map.of());
            this.onStart = onStart;
        }

        @Override
        protected void start(ServerLevel level, EntityMaid maid, long time) {
            onStart.run();
        }

        @Override
        protected boolean canStillUse(ServerLevel level, EntityMaid maid, long time) {
            return keep;
        }

        @Override
        protected void tick(ServerLevel level, EntityMaid maid, long time) {
            updates++;
            duringTick.run();
        }
    }

    private static void checkPlan(ServerLevel level) {
        var maid = new EntityMaid(level);
        long now = level.getGameTime();
        var active = new HashSet<>(Set.of(Activity.CORE));
        var first = new Action(() -> active.add(Activity.IDLE));
        var second = new Action(() -> {});
        var a = new Action(() -> {});
        var b = new Action(() -> {});
        var gate = new MaidRunOne(List.of(Pair.of(a, 1), Pair.of(b, 1)));
        var groups = new LinkedHashMap<Activity, Set<BehaviorControl<? super EntityMaid>>>();
        groups.put(Activity.CORE, Set.of(first));
        groups.put(Activity.IDLE, Set.of(second));
        var plan = new MaidBehaviorPlan<EntityMaid>(Map.of(1, groups));
        plan.start(level, maid, active);
        check(second.getStatus() == Behavior.Status.RUNNING, "activity changed during start");
        first.duringTick = () -> {
            check(!plan.tickRunning(level, maid), "reentered same snapshot");
            second.doStop(level, maid, now);
        };
        check(plan.tickRunning(level, maid) && first.updates == 1 && second.updates == 1, "changed running snapshot");
        // The one runner selected by vanilla shuffle and a sibling started by a third party.
        var choices = new MaidBehaviorPlan<EntityMaid>(Map.of(1, Map.of(Activity.CORE, Set.of(gate))));
        choices.start(level, maid, active);
        check((a.getStatus() == Behavior.Status.RUNNING) != (b.getStatus() == Behavior.Status.RUNNING), "run one");
        var selected = a.getStatus() == Behavior.Status.RUNNING ? a : b;
        var sibling = selected == a ? b : a;
        check(sibling.tryStart(level, maid, now), "concurrent start");
        choices.tickRunning(level, maid);
        check(a.updates == 1 && b.updates == 1, "two running children");
        selected.keep = false;
        choices.tickRunning(level, maid);
        check(gate.getStatus() == Behavior.Status.RUNNING && sibling.updates == 2, "early gate stop");
        sibling.keep = false;
        choices.tickRunning(level, maid);
        check(gate.getStatus() == Behavior.Status.STOPPED, "late gate stop");
        var fixed = new MaidBehavior(ImmutableMap.of(MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_PRESENT)) {};
        check(!fixed.tryStart(level, maid, now), "missing memory");
        maid.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, maid);
        check(fixed.tryStart(level, maid, now), "late memory");
        fixed.doStop(level, maid, now);
        maid.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
        check(!fixed.tryStart(level, maid, now), "erased memory");
        if (!FabricLoader.getInstance().isModLoaded("lithium")) {
            var requires = new HashMap<MemoryModuleType<?>, MemoryStatus>();
            var external = new MaidBehavior(requires) {};
            requires.put(MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_PRESENT);
            check(!external.tryStart(level, maid, now), "external requirements were frozen");
        }
        System.out.println("TLM_PROBE dynamic activities, nested tick, running snapshot, gate and memory passed");
    }

    private void setup(ServerLevel level) {
        checkPlan(level);
        chunks = level.getChunkSource().getLoadedChunksCount();
        for (int i = 0; i < 4; i++) pickers[i] = spawn(level, i * 10 - 24, 5, false);
        guard = spawn(level, 11, 30, true);
        enemy = EntityTypes.CREEPER.create(level, EntitySpawnReason.COMMAND);
        enemy.setNoAi(true);
        enemy.setPersistenceRequired();
        enemy.snapTo(21.5, 80, 30.5, 0, 0);
        check(level.addFreshEntity(enemy), "creeper");
        for (int i = 0; i < 3; i++) level.setBlockAndUpdate(WALL.above(i), Blocks.STONE.defaultBlockState());
        subject = spawn(level, 44, 5, false);
    }

    private static ItemEntity drop(ServerLevel level, EntityMaid maid) {
        var item = new ItemEntity(level, maid.getX(), maid.getY() + 0.2, maid.getZ(), new ItemStack(Items.DIAMOND));
        item.setDeltaMovement(Vec3.ZERO);
        item.setNoGravity(true);
        item.setNoPickUpDelay();
        check(level.addFreshEntity(item), "drop");
        return item;
    }

    private void add(boolean late) {
        var behavior = new Behavior<EntityMaid>(Map.of()) {
            @Override
            protected void start(ServerLevel level, EntityMaid maid, long time) {
                if (ticks >= 200) return;
                if (late) second++;
                else calls++;
            }
        };
        subject.getBrain().addActivity(Activity.CORE, ImmutableList.of(Pair.of(101, behavior)), Set.of(), Set.of());
    }

    private void step(ServerLevel level) {
        ticks++;
        if (ticks == 24) add(false);
        if (ticks == 36) add(true);
        if (ticks == 48) {
            check(calls == 24 && second == 12, "late add " + calls + "/" + second);
            subject.getBrain().stopAll(level, subject);
            subject.getBrain().removeAllBehaviors();
        }
        if (ticks == 60) {
            check(calls == 24 && second == 12, "stale removed behavior");
            subject.refreshBrain(level);
            add(true);
        }
        if (ticks == 80) {
            check(calls == 24 && second == 32, "refresh");
            check(guard.getBrain().getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES).orElseThrow().contains(enemy), "missing sensor");
            check(!guard.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET), "shot through wall");
            for (int i = 0; i < 3; i++) level.setBlockAndUpdate(WALL.above(i), Blocks.AIR.defaultBlockState());
            for (int i = 0; i < 4; i++) drops[i] = drop(level, pickers[i]);
        }
        if (ticks > 80) {
            if (aim == 0 && guard.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null) == enemy) aim = ticks - 80;
            for (int i = 0; i < 4; i++) if (delays[i] == 0 && !drops[i].isAlive()) delays[i] = ticks - 80;
        }
        if (ticks == 120) {
            var first = pickers[0];
            first.snapTo(first.getX() + 2, first.getY(), first.getZ(), 0, 0);
            afterMove = drop(level, first);
        }
        if (ticks == 121) check(!afterMove.isAlive(), "moved pickup delayed");
    }

    private void finish(ServerLevel level) throws Throwable {
        if (failure != null) throw failure;
        System.out.printf("TLM_PROBE lithium=%s ticks=%d dynamic=%d/%d aim=%d pickup=%s moved=1 chunks=%d%n",
                FabricLoader.getInstance().isModLoaded("lithium"), ticks, calls, second, aim, java.util.Arrays.toString(delays),
                level.getChunkSource().getLoadedChunksCount() - chunks);
        check(ticks == 200 && calls == 24 && second == 152, "missed active behavior");
        check(aim > 0 && aim <= 4, "aim delay");
        for (int i = 0; i < 4; i++) {
            check(delays[i] > 0 && delays[i] <= 4, "idle pickup");
            int diamonds = pickers[i].getMaidInv().copyToList().stream().filter(s -> s.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum();
            check(diamonds == (i == 0 ? 2 : 1), "inventory " + i + " has " + diamonds);
        }
        check(chunks == level.getChunkSource().getLoadedChunksCount(), "new chunks");
        checkListeners(level);
    }

    private static void checkListeners(ServerLevel level) {
        class ObservedMaid extends EntityMaid {
            boolean ticked;
            ObservedMaid(ServerLevel world) { super(world); }
            @Override
            public void baseTick() {
                ticked = true;
                super.baseTick();
            }
        }
        var maid = new ObservedMaid(level);
        maid.setTask(new TaskCollectLiquid());
        check(!MaidTickEvent.isTickCanceled(maid), "event with no listeners");
        var events = new StringBuilder();
        MaidTickEvent.CALLBACK.register(TouhouLittleMaidFabric.LOWEST, event -> {
            if (event.getMaid() == maid) events.append(event.isCanceled() ? 'C' : 'L');
        });
        MaidTickEvent.CALLBACK.register(TouhouLittleMaidFabric.HIGHEST, event -> {
            if (event.getMaid() == maid) {
                events.append('H');
                event.setCanceled(true);
            }
        });
        var before = ServerConfig.DISABLED_TASKS.get();
        try {
            ServerConfig.DISABLED_TASKS.set(List.of(maid.getTask().getUid().toString()));
            maid.tick();
            ServerConfig.DISABLED_TASKS.set(before);
            check(!(maid.getTask() instanceof TaskCollectLiquid), "disabled task still stored");
            check(events.toString().equals("HC") && !maid.ticked, "late listeners and cancellation " + events);
            System.out.println("TLM_PROBE event cancellation, ordering and immediate task disable passed");
        } finally {
            ServerConfig.DISABLED_TASKS.set(before);
        }
    }
}
