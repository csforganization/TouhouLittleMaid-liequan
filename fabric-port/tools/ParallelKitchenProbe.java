package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.PotBlockEntity;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidConstants;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;

import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Kind.*;

public final class ParallelKitchenProbe implements DedicatedServerModInitializer {
    private static final String K = "kaleidoscope_cookery:";
    private static final AABB AREA = new AABB(0, 78, 0, 64, 88, 64);
    private static final Set<String> parallel = new HashSet<>();
    private static boolean active;
    private static final List<String> names = List.of("two", "single", "free", "swap");

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!active || parallel.size() == names.size()) return;
            var world = server.overworld();
            for (int i = 0; i < names.size(); i++) {
                var name = names.get(i);
                if (parallel.contains(name)) continue;
                if (world.getBlockEntity(origin(i).west()) instanceof PotBlockEntity a && a.getStatus() == 1
                        && world.getBlockEntity(origin(i).east()) instanceof PotBlockEntity b && b.getStatus() == 1) {
                    parallel.add(name);
                    System.out.println("TLM_PROBE double wok " + name + " left=" + a.getCurrentTick() + " right=" + b.getCurrentTick());
                }
            }
        });
        for (var mode : List.of("start", "pause", "resume", "finish", "addons", "backpacks", "brewing", "serve")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_parallel_" + mode).requires(source -> source.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            if (mode.equals("start")) start(level);
                            else if (mode.equals("addons") || mode.equals("backpacks")) {
                                tanks = mode.equals("backpacks");
                                if (tanks) ServerConfig.TANK_INTERVAL.set(1);
                                addons(level);
                            }
                            else if (mode.equals("brewing") || mode.equals("serve")) inspectAddons(level, mode.equals("serve"));
                            else inspect(level, mode);
                            System.out.println("TLM_PROBE PASS parallel " + mode);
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

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).orElseThrow();
    }

    private static ItemStack stack(String id, int n) {
        return new ItemStack(item(id), n);
    }

    private static ItemStack pack(Item kind, ItemStack... stacks) {
        var carrier = new ItemStack(kind);
        if (kind instanceof BundleItem) {
            var bundle = new BundleContents.Mutable(BundleContents.EMPTY);
            for (var stack : stacks) check(bundle.tryInsert(stack) > 0 && stack.isEmpty(), "bundle capacity");
            carrier.set(DataComponents.BUNDLE_CONTENTS, bundle.toImmutable());
        } else carrier.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(Arrays.asList(stacks)));
        return carrier;
    }

    private static EntityMaid cook(ServerLevel level, String name, int x, int z, ItemStack... boxes) {
        var maid = new EntityMaid(level);
        maid.snapTo(x + 0.5, 80, z + 0.5, 0, 0);
        maid.setCustomName(Component.literal(name));
        maid.setOwnerReference(EntityReference.of(new UUID(0, 7272)));
        maid.setInvulnerable(true);
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(new TaskCooking());
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 3, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        if (tanks && (name.equals("mill") || name.equals("brew"))) {
            maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 2, new ItemStack(InitItems.IBUKI_GOURD));
            var rule = maid.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK);
            rule.enabled = true;
            rule.filter.add("minecraft:water_bucket");
            // One charge is enough to wet the stone mill twice. Nothing should take the spare bucket of water.
            maid.getBackpackManager().getTankData().loadFluidTag(
                    TankBackpackData.fluidTag(maid.registryAccess(), FluidVariant.of(Fluids.WATER), FluidConstants.BUCKET * 2));
        }
        int i = 0;
        for (var box : boxes) ItemsUtil.setStackInSlot(maid.getMaidInv(), i++, box);
        // No room for a temporary stack, including the two hands. Nothing may consume the fillers.
        while (i < maid.getAvailableBackpackInv().size()) ItemsUtil.setStackInSlot(maid.getMaidInv(), i++, new ItemStack(Items.STONE, 64));
        for (var hand : InteractionHand.values()) maid.setItemInHand(hand, new ItemStack(Items.STONE, 64));
        check(level.addFreshEntity(maid), "spawn");
        return maid;
    }

    private static void station(EntityMaid maid, int slot, Kitchen.Kind kind, String id, BlockPos pos, boolean bind) {
        var level = (ServerLevel) maid.level();
        if (kind == WOK) level.setBlockAndUpdate(pos.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.getValue(kind.block).defaultBlockState());
        check(kind.matches(level.getBlockEntity(pos)), "station " + kind);
        if (id == null) return;
        var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
        var recipe = Cookbook.get(level).find(Identifier.parse(id));
        check(recipe != null && recipe.kind() == kind, id);
        ItemChefHat.select(hat, recipe);
        if (bind) ItemChefHat.bind(hat, level, pos);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), slot, hat);
    }

    private static BlockPos origin(int index) {
        return new BlockPos(14 + 32 * (index % 2), 80, 14 + 32 * (index / 2));
    }

    private static final String H = "orients_hotpot_chronicles:";
    private static final String B = "drinkbeer:";
    private static boolean tanks;

    private static void addons(ServerLevel level) {
        for (var kind : List.of(POUNDING, STONE_MILL, BEER_BARREL)) {
            var recipes = Cookbook.get(level).dishes(kind);
            System.out.println("TLM_PROBE recipes " + kind + " " + recipes.size());
            check(!recipes.isEmpty(), kind.name());
        }
        var a = origin(0);
        var brewer = cook(level, "brew", a.getX(), a.getZ(), pack(Items.SHULKER_BOX,
                stack("wheat", 1), stack(tanks ? "bucket" : "water_bucket", 1), stack(B + "empty_beer_mug", 2),
                stack(H + "rolling_pin", 1)), pack(Items.BUNDLE, stack("wheat", 2),
                stack(B + "empty_beer_mug", 2), stack("beef", 1)));
        brewer.setPickup(false);
        station(brewer, 0, BEER_BARREL, B + "beer_mug", a.west(), true);
        station(brewer, 1, POUNDING, H + "pounding/beef", a.east(), true);

        var b = origin(1);
        var miller = cook(level, "mill", b.getX(), b.getZ(), pack(Items.SHULKER_BOX,
                stack(H + "soybean", 1), stack(tanks ? "bucket" : "water_bucket", 1), stack("bucket", 1)), pack(Items.BUNDLE,
                stack(H + "soybean", 3), stack(H + "garlic", 1)));
        miller.setPickup(false);
        station(miller, 0, STONE_MILL, H + "stone_mill/soymilk", b.west(), true);
        station(miller, 1, STONE_MILL, H + "stone_mill/garlic_paste", b.east(), true);
        var c = origin(2);
        var interfered = cook(level, "occupied", c.getX(), c.getZ(), pack(Items.SHULKER_BOX,
                stack("wheat", 3), stack("water_bucket", 1), stack(B + "empty_beer_mug", 4)));
        station(interfered, 0, BEER_BARREL, B + "beer_mug", c.east(), true);
        barrel(level, c.east()).getBrewingInventory().setItem(0, new ItemStack(Items.APPLE));

        var d = origin(3);
        var named = stack(H + "soybean", 1);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Keep separate"));
        var interrupted = cook(level, "interrupted", d.getX(), d.getZ(), pack(Items.SHULKER_BOX,
                stack("wheat", 3), stack("water_bucket", 1), stack("water_bucket", 1),
                stack(B + "empty_beer_mug", 8), named, stack(H + "soybean", 1)));
        interrupted.setPickup(false);
        station(interrupted, 0, BEER_BARREL, B + "beer_mug", d.east(), true);
        station(interrupted, 1, STONE_MILL, H + "stone_mill/soymilk", d.west(), true);
    }

    private static lekavar.lma.drinkbeer.blockentities.BeerBarrelBlockEntity barrel(ServerLevel level, BlockPos pos) {
        return (lekavar.lma.drinkbeer.blockentities.BeerBarrelBlockEntity) level.getBlockEntity(pos);
    }

    private static void inspectAddons(ServerLevel level, boolean finished) {
        var workers = level.getEntitiesOfClass(EntityMaid.class, AREA);
        check(workers.size() == 4, "workers");
        for (var worker : workers) {
            var stock = new ArrayList<ItemStack>();
            InventoryAstrolabe.preview(worker, stock);
            var work = worker.getTaskManager().cooking();
            var name = worker.getName().getString();
            if (worker.getMaidBackpackType().getItem() == InitItems.TANK_BACKPACK) {
                int mb = worker.getBackpackManager().getTankData().getDataAccess().get(0);
                System.out.println("TLM_PROBE reserved " + name + " " + mb + " mB");
                check(mb == 1000, name + " fluid balance");
            }
            System.out.println("TLM_PROBE addon " + name + " " + work.status(0) + "/" + work.status(1) + " " + stock);
            switch (name) {
                case "brew" -> {
                    var keg = barrel(level, origin(0).west());
                    check(finished ? keg.getBrewingInventory().isEmpty() : !keg.canModifyInputs(), "brewing");
                    expect(stock, H + "beef_meatball", 3);
                    expect(stock, H + "rolling_pin", 1);
                    expect(stock, B + "beer_mug", finished ? 4 : 0);
                    expect(stock, B + "empty_beer_mug", 0);
                    expect(stock, "bucket", finished ? 1 : 0);
                    expect(stock, "water_bucket", 0);
                    expect(stock, "wheat", 0);
                }
                case "mill" -> {
                    expect(stock, H + "garlic_paste", 2);
                    expect(stock, H + "soymilk_bucket", 2);
                    expect(stock, H + "soybean", 0);
                    expect(stock, "water_bucket", 0);
                    expect(stock, "bucket", 0);
                }
                case "interrupted" -> {
                    var keg = barrel(level, origin(3).east());
                    var inv = keg.getBrewingInventory();
                    expect(stock, H + "soybean", 2);
                    expect(stock, H + "soymilk_bucket", 0);
                    expect(stock, "water_bucket", 1);
                    expect(stock, B + "empty_beer_mug", 4);
                    expect(stock, B + "beer_mug", 0);
                    if (!finished) {
                        check(!keg.canModifyInputs(), "brew before interrupted");
                        check(inv.removeItem(4, 4).getCount() == 4, "intercept cups");
                        keg.setChanged();
                    } else {
                        check(!work.busy() && keg.canModifyInputs() && inv.getItem(4).isEmpty()
                                && inv.getItem(5).isEmpty(), "interrupted job should release without refilling");
                    }
                }
                case "occupied" -> {
                    expect(stock, "wheat", 3);
                    expect(stock, "water_bucket", 1);
                    expect(stock, B + "empty_beer_mug", 4);
                    check(barrel(level, origin(2).east()).getBrewingInventory().getItem(0).is(Items.APPLE), "player input");
                }
                default -> throw new AssertionError(name);
            }
        }
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "lost items");
    }

    private static void start(ServerLevel level) {
        for (int i = 0; i < names.size(); i++) {
            var name = names.get(i);
            var p = origin(i);
            var pair = cook(level, name, p.getX(), p.getZ(), pack(Items.SHULKER_BOX, stack("cod", i == 1 ? 2 : 1),
                    stack(K + "kitchen_shovel", 1), stack(K + "oil", 2), stack("chicken", i == 1 ? 0 : 1)));
            station(pair, 0, WOK, i == 2 ? null : K + "pot/cooked_cod", p.west(), i == 0 || i == 3);
            station(pair, 1, WOK, i == 0 || i == 3 ? K + "pot/cooked_chicken" : null, p.east(), true);
            pair.setPickup(false);
            pair.getRandom().setSeed(171000 + i);
        }
        active = true;
    }

    private static void inspect(ServerLevel level, String mode) {
        var list = level.getEntitiesOfClass(EntityMaid.class, AREA);
        check(list.size() == names.size(), "worker count");
        var failures = new ArrayList<String>();
        for (var worker : list) {
            var name = worker.getName().getString();
            var p = origin(names.indexOf(name));
            var a = (PotBlockEntity) level.getBlockEntity(p.west());
            var b = (PotBlockEntity) level.getBlockEntity(p.east());
            var work = worker.getTaskManager().cooking();
            var stock = new ArrayList<ItemStack>();
            InventoryAstrolabe.preview(worker, stock);
            System.out.println("TLM_PROBE parallel " + mode + " " + name + " " + work.status(0) + "/" + work.status(1)
                    + "/" + work.status(-1) + "/" + work.status(-2) + " wok=" + a.getStatus() + "," + b.getStatus() + " " + stock);
            if (mode.equals("pause")) {
                if (!parallel.contains(name)) failures.add(name);
                if (name.equals("swap")) {
                    ItemsUtil.setStackInSlot(worker.getMaidBauble(), 1, ItemStack.EMPTY);
                    worker.setTask(new com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid());
                }
                if (name.equals("single")) ItemsUtil.setStackInSlot(worker.getMaidBauble(), 2, new ItemStack(InitItems.SCARLET_CHEF_HAT));
            } else if (mode.equals("resume")) {
                if (name.equals("swap")) {
                    check(worker.getTask() instanceof com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid, "paused task");
                    worker.setTask(new TaskCooking());
                }
            } else {
                int cod = name.equals("single") ? 2 : 1;
                if (a.getStatus() != 0 || b.getStatus() != 0 || !a.isEmpty() || !b.isEmpty()) failures.add(name + " dirty pot");
                expect(stock, "cooked_cod", cod);
                expect(stock, "cooked_chicken", 2 - cod);
                expect(stock, K + "kitchen_shovel", 1);
                expect(stock, K + "oil", 0);
            }
        }
        check(failures.isEmpty(), "wok " + failures);
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "dropped meal");
    }

    private static void expect(List<ItemStack> stock, String id, int count) {
        check(stock.stream().filter(s -> s.is(item(id))).mapToInt(ItemStack::getCount).sum() == count, id + " x" + count + " " + stock);
    }
}
