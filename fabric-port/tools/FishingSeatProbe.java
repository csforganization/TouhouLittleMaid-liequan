package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.fishing.DefaultFishingType;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.fishing.FishingTypeManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityChair;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFishing;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Keep six independent angling stations in loaded chunks. Track real casts even if a hook is later retrieved. */
public final class FishingSeatProbe implements DedicatedServerModInitializer {
    private final EntityMaid[] workers = new EntityMaid[6];
    private final Entity[] seats = new Entity[6];
    private final BlockPos[] water = new BlockPos[6];
    private final int[] seated = new int[6], cast = new int[6], consecutive = new int[6], longest = new int[6];
    private Entity occupied, rider;
    private EntityChair pickupChair;
    private EntityMaid pet;
    private int pickedUp;
    private int chunks, ticks;
    private boolean wrongSeat, wrongWater, missingPassenger, premature, lostHook;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, selection) -> {
            for (boolean start : List.of(true, false)) {
                dispatcher.register(Commands.literal(start ? "tlm_angling_start" : "tlm_angling_check")
                        .requires(s -> s.getEntity() == null).executes(ctx -> {
                            try {
                                if (start) setup(ctx.getSource().getLevel());
                                else verify(ctx.getSource().getLevel());
                                System.out.println("TLM_PROBE PASS angling");
                            } catch (Throwable error) {
                                error.printStackTrace();
                                System.out.println("TLM_PROBE FAIL " + error);
                            }
                            return 1;
                        }));
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (workers[5] != null && ticks < 300) observe(server.overworld());
        });
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    private static Entity place(ServerLevel level, Entity entity, int x, int z) {
        entity.snapTo(x + 0.5, 80, z + 0.5, 0, 0);
        check(level.addFreshEntity(entity), "seat spawn");
        return entity;
    }

    private void setup(ServerLevel level) {
        MaidConfig.MAID_WORK_RANGE.set(14);
        new FishingTypeManager().addFishingType(new DefaultFishingType() {
            @Override
            public boolean isFishingRod(ItemStack stack) {
                return stack.is(Items.CARROT_ON_A_STICK);
            }
        });
        chunks = level.getChunkSource().getLoadedChunksCount();
        pickupChair = new EntityChair(level);
        pickupChair.setTameableCanRide(false);
        place(level, pickupChair, 56, 12);
        pet = new EntityMaid(level);
        pet.setNoAi(true);
        pet.setTame(true, false);
        place(level, pet, 56, 12);
        for (int i = 0; i < workers.length; i++) {
            int x = -37 + i % 3 * 34, z = i < 3 ? -4 : 30;
            var worker = new EntityMaid(level);
            worker.snapTo(x + 0.5, 80, z + 0.5, 0, 0);
            worker.setOwnerReference(EntityReference.of(new UUID(172, i + 70)));
            worker.setTame(true, false);
            worker.setSchedule(MaidSchedule.ALL);
            worker.getSchedulePos().changeHomeMode(worker, true);
            worker.setTask(new TaskFishing());
            worker.setPickup(false);
            if (i == 5) {
                ItemsUtil.setStackInSlot(worker.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                var box = new ItemStack(Items.SHULKER_BOX);
                box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                        new ItemStack(Items.CARROT_ON_A_STICK), new ItemStack(Items.DIAMOND, 4))));
                ItemsUtil.setStackInSlot(worker.getMaidInv(), 0, box);
            } else {
                worker.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(i == 3 ? Items.STICK : Items.FISHING_ROD));
            }
            if (i == 0) {
                var decoration = new EntityChair(level);
                decoration.setTameableCanRide(false);
                place(level, decoration, x - 1, z);
            } else if (i == 1) {
                occupied = place(level, EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND), x - 3, z);
                var passenger = EntityTypes.COW.create(level, EntitySpawnReason.COMMAND);
                passenger.setNoAi(true);
                rider = place(level, passenger, x - 3, z);
                check(rider.startRiding(occupied, true, true), "occupied boat");
            }
            // Avoid vanilla boat collision pickup. The worker must actually seek out the distant boat.
            int chair = x + (i == 2 ? 9 : i <= 1 ? 4 : 1);
            Entity seat = switch (i) {
                case 0 -> EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
                case 1 -> EntityTypes.BAMBOO_RAFT.create(level, EntitySpawnReason.COMMAND);
                // Isolate the worker's active seat search from the chair's own collision pickup.
                case 3 -> new EntityChair(level) {
                    @Override
                    protected void pushEntities() {}
                };
                default -> new EntityChair(level);
            };
            seats[i] = place(level, seat, chair, z);
            water[i] = new BlockPos(chair + 3, 79, z);
            level.setBlockAndUpdate(water[i], Blocks.WATER.defaultBlockState());
            if (i == 2) level.setBlockAndUpdate(new BlockPos(x, 79, z), Blocks.WATER.defaultBlockState());
            if (i == 4) for (int h = 1; h <= 4; h++) level.setBlockAndUpdate(water[i].west(2).above(h), Blocks.STONE.defaultBlockState());
            if (i == 2) worker.snapTo(chair - 0.5, 80, z + 0.5, 0, 0);
            check(level.addFreshEntity(worker), "angler");
            if (i == 2 || i >= 4) check(worker.startRiding(seat, true, true), "manual seat");
            worker.getRandom().setSeed(17290 + i);
            workers[i] = worker;
        }
    }

    private void observe(ServerLevel level) {
        ticks++;
        if (pickedUp == 0 && pet.getVehicle() == pickupChair) pickedUp = ticks;
        missingPassenger |= rider.getVehicle() != occupied;
        for (int i = 0; i < workers.length; i++) {
            var maid = workers[i];
            if (maid.getVehicle() != null) {
                wrongSeat |= maid.getVehicle() != seats[i];
                if (seated[i] == 0) seated[i] = ticks;
            }
            var bobber = maid.fishing;
            if (bobber == null || bobber.isRemoved()) {
                consecutive[i] = 0;
            } else {
                if (cast[i] == 0) {
                    cast[i] = ticks;
                    wrongWater |= !water[i].equals(bobber.blockPosition());
                }
                longest[i] = Math.max(longest[i], ++consecutive[i]);
                premature |= i == 4 && ticks <= 80;
                lostHook |= bobber.getMaidOwner() != maid;
            }
        }
        if (ticks == 80) {
            pickupChair.setTameableCanRide(true);
            for (int h = 1; h <= 4; h++) level.setBlockAndUpdate(water[4].west(2).above(h), Blocks.AIR.defaultBlockState());
            workers[3].setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.FISHING_ROD));
        }
    }

    private void verify(ServerLevel level) {
        int delta = level.getChunkSource().getLoadedChunksCount() - chunks;
        System.out.println("TLM_PROBE angling seated=" + Arrays.toString(seated) + " cast=" + Arrays.toString(cast)
                + " alive=" + Arrays.toString(longest) + " wrongSeat=" + wrongSeat + " occupiedLost=" + missingPassenger
                + " wrongWater=" + wrongWater + " throughWall=" + premature + " pickup=" + pickedUp + " chunkDelta=" + delta);
        check(ticks == 300 && delta == 0, "ticks or loaded chunks");
        check(!wrongSeat && !missingPassenger && !premature && !wrongWater && !lostHook, "seat, hook or water source");
        for (int i = 0; i < workers.length; i++) {
            check(seated[i] > 0 && cast[i] > 0 && longest[i] >= 12, "missing seat or cast " + i);
        }
        check(seated[3] > 80, "occupied a chair without a fishing rod");
        check(pickedUp > 80 && pickedUp <= 83 && pickupChair.getPassengers().equals(List.of(pet)), "collision seat");
        check(cast[4] > 80 && cast[4] <= 160, "did not react to removal");
        var extras = new ArrayList<ItemStack>();
        InventoryAstrolabe.preview(workers[5], extras);
        check(workers[5].getMainHandItem().is(Items.CARROT_ON_A_STICK)
                && workers[5].getTask().getConditionDescription(workers[5]).getFirst().getSecond().test(workers[5])
                && extras.stream().noneMatch(s -> s.is(Items.CARROT_ON_A_STICK))
                && extras.stream().filter(s -> s.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum() == 4,
                "extension rod or other stored items");
    }
}
