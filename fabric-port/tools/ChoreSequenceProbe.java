package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFeedAnimal;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskHoney;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskMilk;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskShears;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Shearable;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Observe full, autonomous runs instead of calling the task or moving a maid into range. */
public final class ChoreSequenceProbe implements DedicatedServerModInitializer {
    private static final int N = 4;
    private static final int INTERVAL_SECONDS = 3;
    private static boolean handoff;
    private final List<Worker> crew = new ArrayList<>();
    private int chunks;

    private static final class Worker extends EntityMaid {
        private final List<Integer> times = new ArrayList<>();
        private final List<Integer> rolls = new ArrayList<>();
        private final List<Animal> herd = new ArrayList<>();
        private final HashSet<Animal> fed = new HashSet<>();
        private final int kind;
        private final BlockPos center;
        private final Item supply;
        private boolean wrongTool;
        private int prepared;
        private int interrupted;
        private final List<Integer> durations = new ArrayList<>();

        @Override
        public void tick() {
            super.tick();
            wrongTool |= getFavorability() != rolls.size();
            if (equippedMainHand().is(supply)) {
                prepared++;
                wrongTool |= getMainHandItem() != equippedMainHand() || equippedMainHand().getCount() != 1
                        || getTaskInv().copyToList().stream().filter(s -> s.is(Items.CLOCK)).count() != 1;
                if (handoff && prepared == 2 && interrupted == 0) {
                    interrupted = tickCount;
                    guiOpening = kind == 1 || kind == 2;
                    setTask(TaskManager.getIdleTask());
                    if (guiOpening) {
                        wrongTool |= !equippedMainHand().is(supply);
                        guiOpening = false;
                        getItemManager().menuClosed();
                    }
                    System.out.println("TLM_PROBE stopped before using " + supply + " t=" + interrupted);
                }
            } else prepared = 0;
            if (interrupted > 0 && tickCount > interrupted && tickCount <= interrupted + 40) {
                wrongTool |= getFavorability() != 0 || !times.isEmpty() || !equippedMainHand().is(Items.CLOCK)
                        || getItemManager().holdingWorkItem() || getTask() != TaskManager.getIdleTask()
                        || getMaidInv().copyToList().stream().filter(s -> s.is(supply)).mapToInt(ItemStack::getCount).sum()
                        != (kind == 2 ? 1 : N) || getTaskInv().copyToList().stream().anyMatch(s -> !s.isEmpty());
                if (tickCount == interrupted + 40) selectJob();
            }
        }

        Worker(ServerLevel level, int kind) {
            super(level);
            this.kind = kind;
            this.center = new BlockPos(16 + 32 * (kind & 1), 80, 16 + 32 * (kind / 2));
            this.supply = List.of(Items.BUCKET, Items.WHEAT, Items.SHEARS, Items.GLASS_BOTTLE).get(kind);
        }

        @Override
        public void swing(InteractionHand arm) {
            var item = getItemInHand(arm);
            wrongTool |= arm != InteractionHand.MAIN_HAND || !item.is(supply) || item.getCount() != 1
                    || !getOffhandItem().is(Items.SHIELD) || equippedMainHand() != item || prepared < 4 || prepared > 7;
            durations.add(prepared);
            if (kind == 1) {
                for (var cow : herd) if (cow.isInLove() && !fed.contains(cow)) {
                    wrongTool |= !cow.closerThan(this, 2) || !hasLineOfSight(cow);
                    fed.add(cow);
                }
                wrongTool |= fed.size() != times.size() + 1;
            }
            times.add(tickCount);
            if (rolls.isEmpty() || tickCount - rolls.getLast() >= INTERVAL_SECONDS * 20) rolls.add(tickCount);
            System.out.println("TLM_PROBE chore " + kind + " t=" + tickCount + " holding=" + item + " at=" + position());
            super.swing(arm);
        }

        private void selectJob() {
            setTask(switch (kind) {
                case 0 -> new TaskMilk();
                case 1 -> new TaskFeedAnimal();
                case 2 -> new TaskShears();
                case 3 -> new TaskHoney();
                default -> throw new AssertionError(kind);
            });
        }

        void prepare(ServerLevel world) {
            var from = center.west(6);
            snapTo(from.getX() + .5, from.getY(), from.getZ() + .5, -90, 0);
            setOwnerReference(EntityReference.of(new UUID(175, 901)));
            setTame(true, false);
            setFavorability(0);
            setInvulnerable(true);
            setSchedule(MaidSchedule.ALL);
            getSchedulePos().changeHomeMode(this, true);
            selectJob();
            setPickup(false);
            setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CLOCK));
            setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            getSchedulePos().setWorkPos(center);
            setHomeTo(center, 12);
            ItemsUtil.setStackInSlot(getMaidInv(), 0, new ItemStack(supply, kind == 2 ? 1 : N));
            for (int i = 0; i < N; i++) {
                var pos = center.offset(2, 0, i * 2 - 3);
                if (kind == 3) {
                    world.setBlockAndUpdate(pos, Blocks.BEEHIVE.defaultBlockState().setValue(BeehiveBlock.HONEY_LEVEL, 5));
                } else if (kind == 1 || kind == 2 || i == 0) {
                    var entity = (Animal) (kind == 2 ? EntityTypes.SHEEP : EntityTypes.COW)
                            .create(world, EntitySpawnReason.COMMAND);
                    entity.snapTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0);
                    entity.setNoAi(true);
                    entity.setPersistenceRequired();
                    entity.setInvulnerable(true);
                    if (!world.addFreshEntity(entity)) throw new AssertionError("spawn animal");
                    herd.add(entity);
                }
            }
            if (!world.addFreshEntity(this)) throw new AssertionError("spawn worker");
            getRandom().setSeed(17050 + kind);
        }

        boolean verify(ServerLevel level) {
            var gaps = new ArrayList<Integer>();
            for (int i = 1; i < times.size(); i++) gaps.add(times.get(i) - times.get(i - 1));
            var bag = getMaidInv().copyToList().stream().filter(s -> !s.isEmpty()).toList();
            var ok = switch (kind) {
                case 0 -> bag.size() == N && bag.stream().allMatch(s -> s.is(Items.MILK_BUCKET) && s.getCount() == 1);
                case 1 -> bag.isEmpty() && fed.size() == N;
                case 2 -> bag.size() == 1 && bag.getFirst().is(Items.SHEARS) && bag.getFirst().getDamageValue() == N
                        && herd.stream().noneMatch(a -> ((Shearable) a).readyForShearing());
                case 3 -> bag.size() == 1 && bag.getFirst().is(Items.HONEY_BOTTLE) && bag.getFirst().getCount() == N;
                default -> false;
            };
            if (kind == 3) {
                for (int i = 0; i < N; i++) ok &= level.getBlockState(center.offset(2, 0, i * 2 - 3))
                        .getValue(BeehiveBlock.HONEY_LEVEL) == 0;
            }
            System.out.println("TLM_PROBE sequence " + kind + " times=" + times + " gaps=" + gaps + " wrong=" + wrongTool
                    + " prep=" + durations + " result=" + bag + " valid=" + ok + " rolls=" + rolls + " favor=" + getFavorability());
            return ok && !wrongTool && getFavorability() == rolls.size() && (interrupted > 0) == handoff
                    && getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty) && times.size() == N && getMainHandItem().is(Items.CLOCK)
                    && getOffhandItem().is(Items.SHIELD) && gaps.stream().allMatch(g -> g >= 5 && g <= 100)
                    && new HashSet<>(gaps).size() >= 2;
        }
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (var stage : List.of("start", "switch", "finish")) {
                dispatcher.register(Commands.literal("tlm_chores_" + stage).requires(src -> src.getEntity() == null).executes(ctx -> {
                    try {
                        var level = ctx.getSource().getLevel();
                        if (!stage.equals("finish")) {
                            ServerConfig.ACTIVITY_POWER_CHANCE.set(0);
                            ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
                            ServerConfig.ACTIVITY_INTERVAL.set(INTERVAL_SECONDS);
                            handoff = stage.equals("switch");
                            chunks = level.getChunkSource().getLoadedChunksCount();
                            for (int k = 0; k < 4; k++) {
                                var worker = new Worker(level, k);
                                worker.prepare(level);
                                crew.add(worker);
                            }
                        } else {
                            var failed = new ArrayList<Integer>();
                            for (var worker : crew) if (!worker.verify(level)) failed.add(worker.kind);
                            if (crew.size() != 4 || chunks != level.getChunkSource().getLoadedChunksCount() || !failed.isEmpty())
                                throw new AssertionError("sequence " + failed);
                        }
                        System.out.println("TLM_PROBE PASS chores " + stage);
                    } catch (Throwable problem) {
                        problem.printStackTrace();
                        System.out.println("TLM_PROBE FAIL chores " + problem);
                    }
                    return 1;
                }));
            }
        });
    }
}
