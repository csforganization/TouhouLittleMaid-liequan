package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskFishing;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.ysbbbbbb.kaleidoscopecookery.block.kitchen.EnamelBasinBlock;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.KitchenwareRacksBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.OilPotBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.init.ModBlocks;
import com.github.ysbbbbbb.kaleidoscopecookery.init.ModItems;
import com.github.ysbbbbbb.kaleidoscopecookery.item.KitchenShovelItem;
import com.github.ysbbbbbb.kaleidoscopecookery.item.OilPotItem;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

import java.util.*;

public final class UtensilProbe implements DedicatedServerModInitializer {
    private static final String K = "kaleidoscope_cookery:";
    private static final AABB AREA = new AABB(0, 75, 0, 64, 90, 100);
    private static final int COUNT = 20;
    private static final Set<Integer> switched = new HashSet<>();
    private static final Map<Integer, EntityMaid> workers = new TreeMap<>();
    private static final Map<Integer, String> info = new HashMap<>();
    private static final Set<Integer> borrowed = new HashSet<>(), dipped = new HashSet<>(), opened = new HashSet<>();
    private static String error = "";
    private static boolean occupied;
    private static long readyAt, makeRoomAt;
    private static int spareSlot = -1;

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (workers.isEmpty() || !error.isEmpty()) return;
            try {
                for (var entry : workers.entrySet()) observe(server.overworld(), entry.getKey(), entry.getValue());
            } catch (Throwable problem) {
                error = problem.toString();
                problem.printStackTrace();
            }
        });
        for (var mode : List.of("start", "trace", "save", "resume", "finish")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_utensil_" + mode).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            if (mode.equals("start")) setup(level);
                            else inspect(level, mode);
                            System.out.println("TLM_PROBE PASS utensils " + mode);
                        } catch (Throwable problem) {
                            problem.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + problem);
                        }
                        return 1;
                    })));
        }
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static BlockPos home(int i) {
        return new BlockPos(8 + i % 4 * 16, 80, 9 + i / 4 * 20);
    }

    private static Direction facing(int i) {
        return Direction.from2DDataValue(i % 4);
    }

    private static BlockPos rack(int i) {
        return home(i).relative(facing(i).getOpposite(), i == 3 || i == 16 || i == 17 ? 5 : 2).above();
    }

    private static BlockPos oil(int i) {
        return home(i).relative(facing(i).getClockWise(), 2);
    }

    private static boolean left(int i) {
        return (i / 4) % 2 == 0;
    }

    private static boolean basin(int i) {
        return i >= 2 && i <= 4;
    }

    private static boolean board(int i) {
        return i >= 5 && i <= 8 || i == 15;
    }

    private static int startOil(int i) {
        return i == 0 || i == 19 ? 123 : i == 1 ? 1 : i == 13 ? 0 : 11;
    }

    private static Item tool(int i) {
        return board(i) ? BuiltInRegistries.ITEM.getValue(Identifier.parse(K + "iron_kitchen_knife")) : ModItems.KITCHEN_SHOVEL;
    }

    private static ItemStack named(Item item, String name) {
        var stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }

    private static void setup(ServerLevel level) {
        for (int i = 0; i < COUNT; i++) {
            var center = home(i);
            var origin = rack(i);
            var side = facing(i);
            level.setBlockAndUpdate(origin.relative(side.getOpposite()), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(origin, ModBlocks.KITCHENWARE_RACKS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, side));
            var rack = (KitchenwareRacksBlockEntity) level.getBlockEntity(origin);
            var loan = named(tool(i), "loan-" + i);
            loan.setDamageValue(7);
            if (i == 13) KitchenShovelItem.setHasOil(loan, true);
            var other = named(Items.IRON_AXE, "unrelated-" + i);
            rack.setItemLeft(left(i) ? loan : other);
            rack.setItemRight(left(i) ? other : loan);
            rack.setChanged();
            if (basin(i)) {
                level.setBlockAndUpdate(oil(i), ModBlocks.ENAMEL_BASIN.defaultBlockState()
                        .setValue(EnamelBasinBlock.OIL_COUNT, startOil(i)).setValue(EnamelBasinBlock.HAS_LID, i != 3));
            } else if (!board(i)) {
                level.setBlockAndUpdate(oil(i), ModBlocks.OIL_POT.defaultBlockState());
                ((OilPotBlockEntity) level.getBlockEntity(oil(i))).setOilCount(startOil(i));
            }
            var kind = board(i) ? Kitchen.Kind.BOARD : Kitchen.Kind.WOK;
            var station = center.relative(side, 2);
            if (!board(i)) level.setBlockAndUpdate(station.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(station, BuiltInRegistries.BLOCK.getValue(kind.block).defaultBlockState());
            var dish = Cookbook.get(level).find(Identifier.parse(K + (board(i) ? "chopping_board/sashimi" : "pot/cooked_cod")));
            check(dish != null && dish.kind() == kind && kind.matches(level.getBlockEntity(station)), "recipe");
            var chef = new EntityMaid(level);
            chef.snapTo(center.getX() + 0.5, 80, center.getZ() + 0.5, 0, 0);
            chef.setCustomName(Component.literal("chef" + i));
            chef.setOwnerReference(EntityReference.of(new UUID(0, 123)));
            chef.setInvulnerable(true);
            chef.setSchedule(MaidSchedule.ALL);
            chef.getSchedulePos().changeHomeMode(chef, true);
            chef.setTask(new TaskCooking());
            chef.setPickup(false);
            chef.setItemInHand(InteractionHand.MAIN_HAND, named(Items.IRON_SWORD, "sword-" + i));
            var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
            ItemChefHat.select(hat, dish);
            ItemChefHat.bind(hat, level, station);
            var contents = new ArrayList<ItemStack>();
            if (i != 9) contents.add(new ItemStack(board(i) ? Items.TROPICAL_FISH : Items.COD));
            if (i == 12 || i == 13) contents.add(named(tool(i), "dry-" + i));
            if (i == 10) {
                var jug = ModItems.OIL_POT.getDefaultInstance();
                OilPotItem.setOilCount(jug, 17);
                contents.add(jug);
                contents.add(named(tool(i), "own"));
            }
            contents.add(new ItemStack(Items.DIAMOND, i + 1));
            var box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));
            ItemsUtil.setStackInSlot(chef.getMaidInv(), 0, box);
            ItemsUtil.setStackInSlot(chef.getMaidBauble(), 0, hat);
            ItemsUtil.setStackInSlot(chef.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
            check(level.addFreshEntity(chef), "spawn");
            workers.put(i, chef);
        }
    }

    private static void fillBackpack(EntityMaid chef) {
        var inv = chef.getMaidInv();
        var box = ItemUtil.getStack(inv, 0).copy();
        check(box.is(Items.SHULKER_BOX), "missing box");
        var stacks = new ArrayList<ItemStack>();
        box.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).nonEmptyItems()
                .forEach(s -> stacks.add(s.create()));
        while (stacks.size() < 27) stacks.add(new ItemStack(Items.STONE, 64));
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(stacks));
        ItemsUtil.setStackInSlot(inv, 0, box);
        for (int slot = 1; slot < chef.getAvailableBackpackInv().size(); slot++) {
            if (inv.getAmountAsInt(slot) != 0) continue;
            ItemsUtil.setStackInSlot(inv, slot, new ItemStack(Items.STONE, 64));
            spareSlot = slot;
        }
        check(spareSlot > 0 && chef.getOffhandItem().isEmpty(), "cannot simulate filled inventory");
        chef.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
    }

    private static void observe(ServerLevel level, int i, EntityMaid chef) {
        var kitchen = chef.getTaskManager().cooking();
        var rack = (KitchenwareRacksBlockEntity) level.getBlockEntity(rack(i));
        var main = chef.equippedMainHand();
        var other = left(i) ? rack.getItemRight() : rack.getItemLeft();
        var side = left(i) ? rack.getItemLeft() : rack.getItemRight();
        check(main == chef.getMainHandItem(), "hand " + i);
        check(ItemStack.matches(other, named(Items.IRON_AXE, "unrelated-" + i)), "other side " + i);
        if (side.isEmpty()) {
            borrowed.add(i);
            // Switch once while walking away with the utensil and once while holding a real knife in the menu.
            if ((i == 14 || i == 15 && main.is(tool(i))) && chef.getTask() instanceof TaskCooking
                    && switched.add(i)) {
                chef.guiOpening = i == 15;
                // Fishing explicitly reserves raw fish from automatic work meals, so a missing cod really is a failure.
                chef.setTask(i == 14 ? new TaskFishing() : TaskManager.getIdleTask());
                if (chef.guiOpening) {
                    check(chef.equippedMainHand().is(tool(i)), "equipment changed under open menu");
                    chef.guiOpening = false;
                    chef.getItemManager().menuClosed();
                }
                check(count(stock(chef), tool(i)) == 1 && chef.equippedMainHand().is(Items.IRON_SWORD), "switch " + i);
                check(chef.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty), "stashed " + i);
                System.out.println("TLM_PROBE task switch kept real tool " + i);
                if (i == 15) chef.setTask(new TaskCooking());
            }
            // A job switch right as the inventory closes, with the rack in reach and the action ready.
            if (i == 1 && kitchen.status(0).equals("returning") && main.is(tool(i))
                    && rack(i).closerToCenterThan(chef.position(), 3.5)) {
                if (readyAt == 0) {
                    chef.guiOpening = true;
                    readyAt = level.getGameTime() + 10;
                } else if (level.getGameTime() >= readyAt && switched.add(i)) {
                    chef.guiOpening = false;
                    chef.setTask(new TaskFishing());
                    chef.getItemManager().menuClosed();
                    check((left(i) ? rack.getItemLeft() : rack.getItemRight()).is(tool(i))
                            && !kitchen.busy() && chef.equippedMainHand().is(Items.IRON_SWORD), "immediate return");
                    System.out.println("TLM_PROBE ready at rack, returned once on task change");
                }
            }
            if (i == 17 && makeRoomAt > 0) {
                check(main.is(tool(i)) && chef.getItemManager().holdingWorkItem() && !kitchen.busy(), "full bag lost shovel");
                if (level.getGameTime() >= makeRoomAt) {
                    ItemsUtil.setStackInSlot(chef.getMaidInv(), spareSlot, ItemStack.EMPTY);
                    makeRoomAt = -1;
                    System.out.println("TLM_PROBE full bag kept shovel in hand for 20 ticks, freed a slot");
                }
            }
            // Interrupt the return itself, after the cook leaves the stove with the borrowed shovel.
            if ((i == 16 || i == 17 || i == 18) && kitchen.status(0).equals("returning")
                    && main.is(tool(i)) && switched.add(i)) {
                if (i == 16) {
                    var claim = named(Items.DIAMOND_AXE, "placed-by-player");
                    if (left(i)) rack.setItemLeft(claim);
                    else rack.setItemRight(claim);
                    rack.setChanged();
                } else {
                    if (i == 17) fillBackpack(chef);
                    if (i == 18) {
                        check(main.getHoverName().getString().equals("loan-18"), "wrong borrowed tool");
                        chef.guiOpening = true;
                        chef.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    }
                    chef.setTask(new TaskFishing());
                    if (chef.guiOpening) {
                        chef.guiOpening = false;
                        chef.getItemManager().menuClosed();
                    }
                    if (i == 17) {
                        makeRoomAt = level.getGameTime() + 20;
                        check(!kitchen.busy() && chef.equippedMainHand().is(tool(i)), "interrupted with full bag");
                    } else check(!kitchen.busy() && chef.equippedMainHand().is(Items.IRON_SWORD), "interrupted return " + i);
                    check(count(stock(chef), tool(i)) == (i == 18 ? 0 : 1), "tool recreated " + i);
                }
                System.out.println("TLM_PROBE interrupted return " + i);
            }
            if (i == 19 && kitchen.status(0).equals("oiling") && main.is(ModItems.OIL) && switched.add(i)) {
                chef.setTask(new TaskFishing());
                check(count(stock(chef), ModItems.OIL) == 64, "oil lost while changing task");
                System.out.println("TLM_PROBE cancelled refill " + i);
            }
            if (i == 11 && !occupied) {
                var claim = named(Items.DIAMOND_AXE, "placed-by-player");
                if (left(i)) rack.setItemLeft(claim);
                else rack.setItemRight(claim);
                rack.setChanged();
                occupied = true;
            }
        }
        int supply = 0;
        if (basin(i)) {
            var basin = level.getBlockState(oil(i));
            if (!basin.getValue(EnamelBasinBlock.HAS_LID)) opened.add(i);
            supply = basin.getValue(EnamelBasinBlock.OIL_COUNT);
            if (main.is(tool(i)) && KitchenShovelItem.hasOil(main)) dipped.add(i);
        } else if (!board(i)) supply = ((OilPotBlockEntity) level.getBlockEntity(oil(i))).getOilCount();
        String log = kitchen.status(0) + " main=" + main + " rack=" + side + " oil=" + supply;
        if (!log.equals(info.put(i, log))) System.out.println("TLM_PROBE utensil " + i + " " + level.getGameTime() + " " + log);
    }

    private static List<ItemStack> stock(EntityMaid maid) {
        var result = new ArrayList<ItemStack>();
        InventoryAstrolabe.preview(maid, result);
        var inv = maid.getAvailableInv(false);
        for (int slot = 0; slot < inv.size(); slot++) {
            var stack = ItemUtil.getStack(inv, slot);
            if (!stack.isEmpty() && !stack.is(Items.SHULKER_BOX)) result.add(stack);
        }
        return result;
    }

    private static int count(List<ItemStack> stock, Item item) {
        return stock.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static void inspect(ServerLevel level, String mode) {
        if (mode.equals("resume")) {
            for (var maid : level.getEntitiesOfClass(EntityMaid.class, AREA))
                workers.put(Integer.parseInt(maid.getName().getString().substring(4)), maid);
        }
        check(workers.size() == COUNT, "workers " + workers.size());
        for (int i = 0; i < COUNT; i++) {
            var chef = workers.get(i);
            System.out.println("TLM_PROBE supply " + i + " " + chef.getTaskManager().cooking().status(0)
                    + " " + chef.blockPosition().toShortString() + " " + stock(chef));
        }
        check(error.isEmpty(), error);
        check(!borrowed.contains(9) && !borrowed.contains(10) && !borrowed.contains(12), "unexpected loan " + borrowed);
        if (mode.equals("save")) check(borrowed.size() >= 6, "no loans to persist " + borrowed);
        if (!mode.equals("finish")) return;
        for (int i = 0; i < COUNT; i++) {
            var maid = workers.get(i);
            var stock = stock(maid);
            var rack = (KitchenwareRacksBlockEntity) level.getBlockEntity(rack(i));
            var side = left(i) ? rack.getItemLeft() : rack.getItemRight();
            var loanName = "loan-" + i;
            if (i == 1) check(switched.contains(i) && maid.getTask() instanceof TaskFishing, "ready return not exercised");
            if (i == 17) check(makeRoomAt == -1 && maid.getOffhandItem().is(Items.SHIELD)
                    && ItemUtil.getStack(maid.getMaidInv(), spareSlot).is(tool(i)), "retained tool not in freed slot");
            if (i >= 16) {
                check(switched.contains(i) || i == 19 && maid.getTask() instanceof TaskFishing, "interruption missed " + i);
                if (i != 16) check(maid.getTask() instanceof TaskFishing, "old task resumed " + i);
                check(!maid.getItemManager().holdingWorkItem() && !maid.getTaskManager().cooking().busy(),
                        "stale claim " + i);
            }
            if (i == 18) check(side.isEmpty(), "missing tool reappeared");
            else if (i >= 14 && i != 16) check(side.isEmpty() && stock.stream().anyMatch(s -> s.getHoverName().getString().equals(loanName)),
                    "switch lost loan " + i);
            else if (i == 11 || i == 16) check(ItemStack.matches(side, named(Items.DIAMOND_AXE, "placed-by-player")), "occupied rack");
            else check(side.is(tool(i)) && side.getDamageValue() >= 7 && side.getHoverName().getString().equals("loan-" + i), "lost loan " + i + " " + side);
            check(count(stock, tool(i)) == (i >= 10 && i != 18 ? 1 : 0), "tool inventory " + i);
            check(count(stock, Items.DIAMOND) == i + 1 && count(stock, Items.IRON_SWORD) == 1
                    && ItemStack.matches(maid.equippedMainHand(), named(Items.IRON_SWORD, "sword-" + i)), "sword " + i);
            check(maid.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty), "task slot " + i);
            check(count(stock, ModItems.OIL) == (i == 19 ? 64 : 0), "extra oil " + i);
            if (i == 14 || i == 19) {
                check(maid.getTask() instanceof TaskFishing && count(stock, Items.COD) == 1, "continued cooking");
                check(((OilPotBlockEntity) level.getBlockEntity(oil(i))).getOilCount() == startOil(i) - (i == 19 ? 64 : 0), "continued oil");
            } else if (board(i)) {
                int damage = i == 15 ? stock.stream().filter(s -> s.getHoverName().getString().equals(loanName))
                        .findFirst().orElseThrow().getDamageValue() : side.getDamageValue();
                check(count(stock, BuiltInRegistries.ITEM.getValue(Identifier.parse(K + "sashimi"))) == 2
                        && damage >= 7 && damage <= 17, "knife " + i + " damage=" + damage);
            } else {
                check(count(stock, Items.COOKED_COD) == (i == 9 ? 0 : 1), "cooked cod " + i);
                int expected = startOil(i) - (i == 9 || i == 10 || i == 13 ? 0 : 1);
                if (i == 13) check(!KitchenShovelItem.hasOil(side), "borrowed oiled shovel unused");
                if (basin(i)) {
                    var state = level.getBlockState(oil(i));
                    check(state.getValue(EnamelBasinBlock.OIL_COUNT) == expected
                            && state.getValue(EnamelBasinBlock.HAS_LID) == (i != 3), "basin " + i);
                } else {
                    check(((OilPotBlockEntity) level.getBlockEntity(oil(i))).getOilCount() == expected, "oil " + i);
                    if (i == 10) check(stock.stream().anyMatch(s -> s.is(ModItems.OIL_POT) && OilPotItem.getOilCount(s) == 16), "own jug");
                }
            }
        }
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "uncollected drops");
        System.out.println("TLM_PROBE loans " + borrowed + " opened " + opened + " dipped " + dipped);
    }
}
