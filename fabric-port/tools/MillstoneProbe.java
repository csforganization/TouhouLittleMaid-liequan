package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.MillstoneBlockEntity;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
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
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.world.InteractionHand.MAIN_HAND;

public final class MillstoneProbe implements DedicatedServerModInitializer {
    private static final String MILL = "kaleidoscope_cookery:millstone/";
    private static final List<Trial> trials = new ArrayList<>();
    private static final Map<MillstoneBlockEntity, LivingEntity> drivers = new HashMap<>();
    private static final Map<MillstoneBlockEntity, ItemStack> lastInput = new HashMap<>();
    private static int bindings;
    private static boolean replaced;
    private static Trial waiting;
    private static WalkTarget previous;
    private static final List<Integer> strolls = new ArrayList<>();
    private static int resumed = -1;

    private record Trial(String name, EntityMaid maid, MillstoneBlockEntity mill, Kitchen.Dish recipe, int amount,
                         List<Integer> feeds) {
        List<ItemStack> stock() {
            var result = new ArrayList<>(maid.getMaidInv().copyToList());
            result.removeIf(s -> s.isEmpty() || s.is(Items.SHULKER_BOX) || s.is(Items.BUNDLE));
            InventoryAstrolabe.preview(maid, result);
            return result;
        }

        String status() {
            return maid.getTaskManager().cooking().status(name.equals("auto") ? -1 : 0);
        }

        int count(Item item) {
            int count = stock().stream().filter(stack -> stack.is(item)).mapToInt(ItemStack::getCount).sum();
            for (var hand : InteractionHand.values()) {
                if (maid.getItemInHand(hand).is(item)) count += maid.getItemInHand(hand).getCount();
            }
            return count;
        }

        void observe() {
            var input = mill.getInput();
            if (input.isEmpty() || name.equals("occupied") && input.is(Items.BONE) || replaced && name.equals("replace")) return;
            if (lastInput.put(mill, input) == input) return;
            feeds.add(input.getCount());
            System.out.println("MILL_TEST feed " + name + " tick=" + maid.tickCount + " " + input
                    + " named=" + input.has(DataComponents.CUSTOM_NAME));
        }
    }

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (waiting != null && resumed < 0) observeRefill();
            for (var t : trials) {
                t.observe();
                if (t.mill.hasEntity()) continue;
                var driver = drivers.remove(t.mill);
                if (driver != null) {
                    System.out.println("MILL_TEST detached " + t.name + " at tick " + driver.tickCount
                            + " pos=" + driver.position() + " health=" + driver.getHealth() + " removed=" + driver.getRemovalReason()
                            + " enclosed=" + driver.isInWall() + " box=" + driver.getBoundingBox() + " cook=" + t.maid.position());
                }
            }
        });
        for (var stage : List.of("start", "running", "supply", "check", "orders", "switch", "replace", "space", "finish",
                "wait", "refilled", "watch", "work", "done")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_mill_" + stage).requires(source -> source.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            switch (stage) {
                                case "start" -> setup(level);
                                case "orders" -> orders(level);
                                case "switch" -> change();
                                case "replace" -> replace(level);
                                case "space" -> space();
                                case "finish" -> finish(level);
                                case "wait" -> waitForStock(level);
                                case "refilled" -> {
                                    if (resumed < 0 || waiting.count(waiting.recipe.result().getItem()) < 8
                                            || trial("large").count(waiting.recipe.result().getItem()) < 64) {
                                        System.out.println("TLM_PROBE WAIT mill refilled " + strolls + " resumed=" + resumed);
                                        return 1;
                                    }
                                    checkRefill();
                                }
                                case "watch" -> watch(level);
                                case "work" -> trial("witness").maid.setNoAi(false);
                                case "done" -> {
                                    var t = trial("witness");
                                    check(t.feeds.equals(List.of(8)) && t.count(Items.WHEAT) == 0
                                            && t.count(t.recipe.result().getItem()) == 8 && t.maid.getMainHandItem().is(Items.IRON_SWORD),
                                            "observed harvest " + t.stock());
                                }
                                case "running" -> {
                                    long running = trials.stream().filter(t -> !t.name.equals("occupied")
                                            && t.mill.hasEntity() && !t.mill.getInput().isEmpty()).count();
                                    check(running >= 3, "mills in use before reload " + running);
                                    System.out.println("MILL_TEST active before reload " + running);
                                }
                                default -> inspect(level, stage.equals("check"));
                            }
                            System.out.println("TLM_PROBE PASS mill " + stage);
                        } catch (Throwable problem) {
                            problem.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + problem);
                        }
                        return 1;
                    })));
        }
    }

    private static void hat(EntityMaid maid, int slot, String id, BlockPos pos) {
        var level = (ServerLevel) maid.level();
        var dish = Cookbook.get(level).find(Identifier.parse(id));
        check(dish != null, "missing " + id);
        var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
        ItemChefHat.select(hat, dish);
        ItemChefHat.bind(hat, level, pos);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), slot, hat);
    }

    private static void waitForStock(ServerLevel level) {
        var mill = trial("bread").mill;
        var other = trial("partial").mill;
        for (var t : trials) t.maid.discard();
        trials.clear();
        order(level, other, "large", MILL + "flour_from_wheat", new ItemStack(Items.WHEAT, 64));
        waiting = order(level, mill, "waiting", MILL + "flour_from_wheat");
        ItemsUtil.setStackInSlot(waiting.maid.getMaidBauble(), 3, new ItemStack(InitItems.INVENTORY_ASTROLABE));
    }

    private static void observeRefill() {
        var maid = waiting.maid;
        if (strolls.size() == 3) {
            if (maid.getTaskManager().isCookingBusy()) resumed = maid.tickCount - strolls.getLast();
            return;
        }
        var walk = maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        if (walk != null && walk != previous && walk.getSpeedModifier() == 0.3f) {
            strolls.add(maid.tickCount);
            if (strolls.size() == 3) {
                var box = new ItemStack(Items.SHULKER_BOX);
                box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.WHEAT, 8))));
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
            }
        }
        previous = walk;
    }

    private static void checkRefill() {
        var large = trial("large");
        check(large.feeds.equals(java.util.Collections.nCopies(8, 8)) && large.count(Items.WHEAT) == 0
                && large.count(large.recipe.result().getItem()) == 64, "whole stack " + large.feeds + " " + large.stock());
        System.out.println("MILL_TEST idle strolls " + strolls + " resumed=" + resumed + " feeds=" + waiting.feeds);
        check(strolls.size() == 3 && strolls.get(1) - strolls.get(0) >= 160 && strolls.get(2) - strolls.get(1) >= 160,
                "unexpected idle walks " + strolls);
        check(resumed > 0 && resumed <= 5 && waiting.feeds.equals(List.of(8)) && waiting.count(Items.WHEAT) == 0
                && waiting.count(waiting.recipe.result().getItem()) == 8, "late or missing refill " + resumed + " " + waiting.stock());
    }

    private static void watch(ServerLevel level) {
        var mill = waiting.mill;
        for (var t : trials) t.maid.discard();
        waiting = null;
        trials.clear();
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.WHEAT, 6))));
        var t = order(level, mill, "witness", MILL + "flour_from_wheat", box, new ItemStack(Items.WHEAT, 2));
        var maid = t.maid;
        maid.setNoAi(true);
        maid.setOwnerReference(EntityReference.of(level.getServer().getPlayerList().getPlayerByName("TlmTest").getUUID()));
        maid.setYHeadRot(180);
        maid.setYBodyRot(180);
        maid.setItemInHand(MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 3, new ItemStack(InitItems.INVENTORY_ASTROLABE));
    }

    private static Trial order(ServerLevel level, MillstoneBlockEntity mill, String name, String id, ItemStack... stock) {
        var pos = mill.getBlockPos();
        var maid = new EntityMaid(level);
        maid.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + (name.equals("other") ? -2.5 : 3.5), 180, 0);
        maid.setCustomName(Component.literal(name));
        maid.setOwnerReference(EntityReference.of(UUID.randomUUID()));
        maid.setInvulnerable(true);
        maid.setPickup(false);
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(new TaskCooking());
        var target = pos;
        if (id.equals("tlm_mill:bread")) {
            target = pos.south(5);
            level.setBlockAndUpdate(target, Blocks.CRAFTING_TABLE.defaultBlockState());
        }
        hat(maid, 0, id, target);
        if (name.equals("shared")) hat(maid, 1, "tlm_mill:cookie", target);
        int i = 0;
        for (var stack : stock) ItemsUtil.setStackInSlot(maid.getMaidInv(), i++, stack);
        if (name.equals("partial") || name.equals("full") || name.equals("vacate")) {
            while (i < maid.getAvailableBackpackInv().size()) {
                ItemsUtil.setStackInSlot(maid.getMaidInv(), i++, new ItemStack(Items.STONE, 64));
            }
            for (var hand : InteractionHand.values()) maid.setItemInHand(hand, new ItemStack(Items.STONE, 64));
        }
        check(level.addFreshEntity(maid), "spawn " + name);
        var trial = new Trial(name, maid, mill, Cookbook.get(level).find(Identifier.parse(id)), 0, new ArrayList<>());
        trials.add(trial);
        return trial;
    }

    // Use the same powered stations, but fresh independent orders and a small runtime data pack.
    private static void orders(ServerLevel level) {
        var mills = trials.stream().map(Trial::mill).toList();
        for (var trial : trials) trial.maid.discard();
        trials.clear();
        lastInput.clear();
        var flour = BuiltInRegistries.ITEM.getOptional(Identifier.parse("kaleidoscope_cookery:flour")).orElseThrow();
        order(level, mills.get(0), "bread", "tlm_mill:bread", new ItemStack(Items.WHEAT, 12),
                new ItemStack(Items.APPLE), new ItemStack(flour));
        order(level, mills.get(1), "shared", "tlm_mill:bread", new ItemStack(Items.WHEAT, 6),
                new ItemStack(Items.APPLE), new ItemStack(Items.CARROT, 2));
        order(level, mills.get(2), "partial", MILL + "bone_meal_from_bone", new ItemStack(Items.BONE, 13),
                new ItemStack(Items.BONE_MEAL, 54));
        order(level, mills.get(3), "full", MILL + "flour_from_wheat", new ItemStack(Items.WHEAT, 13));
        order(level, mills.get(4), "vacate", MILL + "flour_from_wheat", new ItemStack(Items.WHEAT, 8));
        order(level, mills.get(5), "multi", "tlm_mill:double", new ItemStack(Items.OBSIDIAN, 8));
        order(level, mills.get(6), "change", MILL + "flour_from_wheat", new ItemStack(Items.WHEAT, 15), new ItemStack(Items.BONE, 4));
        order(level, mills.get(7), "first", MILL + "flour_from_wheat", new ItemStack(Items.WHEAT, 8));
        order(level, mills.get(7), "other", MILL + "bone_meal_from_bone", new ItemStack(Items.BONE, 6));
        order(level, mills.get(8), "replace", MILL + "flour_from_wheat", new ItemStack(Items.WHEAT, 8));
    }

    private static Trial trial(String name) {
        return trials.stream().filter(t -> t.name.equals(name)).findFirst().orElseThrow();
    }

    private static void change() {
        var t = trial("change");
        check(t.mill.getInput().is(Items.WHEAT) && t.mill.getInput().getCount() == 8, "switch before feed");
        hat(t.maid, 0, MILL + "bone_meal_from_bone", t.mill.getBlockPos());
        var shared = trial("shared");
        check(shared.mill.getInput().getCount() == 3 && shared.count(Items.COOKIE) == 1
                && shared.count(Items.WHEAT) == 1, "reserved ingredient or parallel cookie " + shared.stock());
        System.out.println("MILL_TEST while grinding three wheat, other hat completed one cookie, one raw wheat reserved");
    }

    private static void replace(ServerLevel level) throws IllegalAccessException {
        try {
            // Resolve only this signature. Enumerating the mill's methods also loads ClientLevel on dedicated servers.
            MethodHandles.publicLookup().findVirtual(MillstoneBlockEntity.class, "onTakeOut",
                    MethodType.methodType(boolean.class, Level.class, LivingEntity.class));
        } catch (NoSuchMethodException unavailable) {
            System.out.println("MILL_TEST no player takeout on this mill");
            return;
        }
        var t = trial("replace");
        var user = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "MillPlayer"));
        var pos = t.mill.getBlockPos();
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        user.snapTo(pos.getX() + 0.5, 80, pos.getZ() + 3.5, 180, 0);
        check(t.mill.getInput().getCount() == 8, "not started");
        check(user.gameMode.useItemOn(user, level, ItemStack.EMPTY, MAIN_HAND, hit).consumesAction()
                && t.mill.getInput().isEmpty() && user.getInventory().countItem(Items.WHEAT) == 8, "player takeout");
        check(t.status().equals("interrupted"), "original order survived a player taking out its input");
        user.setItemInHand(MAIN_HAND, new ItemStack(Items.WHEAT, 8));
        check(user.gameMode.useItemOn(user, level, user.getMainHandItem(), MAIN_HAND, hit).consumesAction()
                && t.mill.getInput().getCount() == 8, "player replacement");
        replaced = true;
        System.out.println("MILL_TEST player took and refilled the same eight wheat in one tick");
    }

    private static void space() {
        var partial = trial("partial");
        var full = trial("full");
        check(partial.feeds.equals(List.of(2)) && partial.count(Items.BONE) == 11 && partial.count(Items.BONE_MEAL) == 64,
                "partial fit " + partial.stock());
        check(full.feeds.isEmpty() && full.count(Items.WHEAT) == 13 && full.status().equals("full"),
                "full inventory " + full.status() + " " + full.stock());
        for (var t : List.of(partial, full)) ItemsUtil.setStackInSlot(t.maid.getMaidInv(), 1, ItemStack.EMPTY);
        System.out.println("MILL_TEST 10 spots for bone meal: 2 bones, full bag: 0 wheat, then freed one slot each");
    }

    private static void finish(ServerLevel level) {
        var flour = BuiltInRegistries.ITEM.getOptional(Identifier.parse("kaleidoscope_cookery:flour")).orElseThrow();
        for (var t : trials) {
            System.out.println("MILL_TEST order " + t.name + " " + t.status() + " feeds=" + t.feeds + " " + t.stock()
                    + " hands=" + t.maid.getMainHandItem() + "/" + t.maid.getOffhandItem());
        }
        for (var t : trials) {
            check(t.mill.hasEntity() && t.mill.getInput().isEmpty() && t.mill.isOutputEmpty(), "mill " + t.name);
            check(switch (t.name) {
                case "bread" -> t.feeds.equals(List.of(2)) && t.count(Items.BREAD) == 1 && t.count(Items.WHEAT) == 9
                        && t.count(flour) == 0 && t.count(Items.APPLE) == 0;
                case "shared" -> t.feeds.equals(List.of(3)) && t.count(Items.BREAD) == 1 && t.count(Items.COOKIE) == 1
                        && t.count(Items.WHEAT) == 0 && t.count(flour) == 0 && t.count(Items.CARROT) == 1;
                case "partial" -> t.feeds.equals(List.of(2, 8, 3)) && t.count(Items.BONE_MEAL) == 55 && t.count(Items.BONE) == 0;
                case "full" -> t.feeds.equals(List.of(8, 5)) && t.count(flour) == 13 && t.count(Items.WHEAT) == 0;
                case "vacate" -> t.feeds.equals(List.of(8)) && t.count(flour) == 8 && t.count(Items.WHEAT) == 0;
                case "multi" -> t.feeds.equals(List.of(4, 4)) && t.count(Items.SUGAR) == 256
                        && t.count(Items.IRON_NUGGET) == 160 && t.count(Items.OBSIDIAN) == 0;
                case "change" -> t.feeds.equals(List.of(8, 4)) && t.count(flour) == 8 && t.count(Items.WHEAT) == 7
                        && t.count(Items.BONE_MEAL) == 20 && t.count(Items.BONE) == 0;
                case "first" -> t.count(flour) == 8 && t.count(Items.BONE_MEAL) == 0 && t.count(Items.WHEAT) == 0;
                case "other" -> t.count(Items.BONE_MEAL) == 30 && t.count(flour) == 0 && t.count(Items.BONE) == 0;
                case "replace" -> t.feeds.equals(List.of(8)) && t.count(flour) == (replaced ? 0 : 8) && t.count(Items.WHEAT) == 0;
                default -> false;
            }, "order " + t.name);
        }
        var loose = level.getEntitiesOfClass(ItemEntity.class, new AABB(0, 76, 0, 64, 88, 64));
        check(loose.size() == (replaced ? 2 : 1)
                && loose.stream().anyMatch(e -> e.getItem().is(Items.BONE_MEAL) && e.getItem().getCount() == 40)
                && (!replaced || loose.stream().anyMatch(e -> e.getItem().is(flour) && e.getItem().getCount() == 8)),
                "player drops or missing products " + loose);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void power(ServerLevel level, MillstoneBlockEntity mill) {
        var donkey = EntityTypes.DONKEY.create(level, EntitySpawnReason.COMMAND);
        var pos = mill.getBlockPos();
        donkey.snapTo(pos.getX() + 2.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        check(level.addFreshEntity(donkey) && mill.canBindEntity(donkey), "donkey");
        mill.bindEntity(donkey);
        drivers.put(mill, donkey);
        check(mill.hasEntity(), "unpowered mill");
    }

    private static void wall(ServerLevel level, BlockPos center, boolean close) {
        for (var p : BlockPos.betweenClosed(center.offset(-5, 0, -5), center.offset(5, 3, 5))) {
            if (Math.max(Math.abs(p.getX() - center.getX()), Math.abs(p.getZ() - center.getZ())) == 5) {
                level.setBlockAndUpdate(p, (close ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            }
        }
    }

    private static void setup(ServerLevel level) {
        var user = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "MillOwner"));
        var block = BuiltInRegistries.BLOCK.getOptional(Kitchen.Kind.MILL.block).orElseThrow();
        for (var name : List.of("boxed", "recipe", "auto", "edge", "raised", "wall", "late", "occupied", "variants")) {
            int i = trials.size();
            var side = Direction.from2DDataValue(i % 4);
            var center = new BlockPos(10 + i % 3 * 21, name.equals("raised") ? 81 : 80, 10 + i / 3 * 21);
            if (name.equals("raised")) {
                // 给绕圈的驴也留出落脚面。
                for (var p : BlockPos.betweenClosed(center.offset(-3, -1, -3), center.offset(3, -1, 3))) {
                    level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
                }
            }
            user.snapTo(center.getX() + 0.5, 80, center.getZ() + 3.5, side.toYRot(), 0);
            user.setItemInHand(MAIN_HAND, new ItemStack(block));
            var floor = new BlockHitResult(Vec3.atBottomCenterOf(center), Direction.UP, center.below(), false);
            check(user.getMainHandItem().useOn(new UseOnContext(user, MAIN_HAND, floor)).consumesAction(), "place " + name);
            var mill = (MillstoneBlockEntity) level.getBlockEntity(center);
            check(mill != null, "missing center " + name);
            var id = switch (name) {
                case "recipe" -> "rice_from_rice_panicle";
                case "auto", "raised" -> "bone_meal_from_bone";
                case "edge" -> "oil_from_seeds";
                default -> "flour_from_wheat";
            };
            var recipe = Cookbook.get(level).find(Identifier.parse(MILL + id));
            check(recipe != null && recipe.kind() == Kitchen.Kind.MILL, id);
            var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
            ItemChefHat.select(hat, recipe);
            for (var p : BlockPos.betweenClosed(center.offset(-1, 0, -1), center.offset(1, 0, 1))) {
                check(level.getBlockState(p).is(block), "missing part " + p);
                if (!name.equals("edge")) continue;
                var click = new BlockHitResult(Vec3.atCenterOf(p), Direction.UP, p.immutable(), false);
                user.setItemInHand(MAIN_HAND, hat.copy());
                var held = user.getMainHandItem();
                if (user.gameMode.useItemOn(user, level, held, MAIN_HAND, click).consumesAction()
                        && center.equals(ItemChefHat.position(held, level)) && recipe.id().equals(ItemChefHat.recipe(held))) {
                    bindings++;
                }
            }
            if (name.equals("edge")) {
                hat = user.getMainHandItem().copy();
                System.out.println("MILL_TEST successful hat bindings " + bindings + "/9");
            } else if (!name.equals("recipe")) ItemChefHat.bind(hat, level, center);
            user.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
            if (!name.equals("late")) power(level, mill);
            if (name.equals("wall")) wall(level, center, true);
            if (name.equals("occupied")) {
                user.setItemInHand(MAIN_HAND, new ItemStack(Items.BONE, 13));
                var hit = new BlockHitResult(Vec3.atCenterOf(center), Direction.UP, center, false);
                check(user.gameMode.useItemOn(user, level, user.getMainHandItem(), MAIN_HAND, hit).consumesAction()
                        && mill.getInput().is(Items.BONE) && mill.getInput().getCount() == 8
                        && user.getMainHandItem().getCount() == 5, "player input");
                System.out.println("MILL_TEST player held 13, mill took 8, remaining 5");
                user.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
            }

            var maid = new EntityMaid(level);
            var spawn = center.relative(side, name.equals("edge") ? 3 : 7);
            maid.snapTo(spawn.getX() + 0.5, 80, spawn.getZ() + 0.5, 0, 0);
            maid.setOwnerReference(EntityReference.of(user.getUUID()));
            maid.setCustomName(Component.literal(name));
            maid.setInvulnerable(true);
            maid.setPickup(false);
            maid.setSchedule(MaidSchedule.ALL);
            maid.getSchedulePos().changeHomeMode(maid, true);
            maid.setTask(new TaskCooking());
            if (!name.equals("auto")) ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, hat);
            int amount = switch (name) {
                case "boxed" -> 17;
                case "recipe" -> 11;
                case "auto" -> 8;
                case "edge" -> 5;
                case "variants" -> 9;
                default -> 1;
            };
            var input = new ItemStack(name.equals("edge") ? Items.WHEAT_SEEDS :
                    recipe.ingredients().getFirst().items().findFirst().orElseThrow().value(), amount);
            check(recipe.ingredients().getFirst().test(input), "ingredient " + name);
            if (name.equals("boxed")) {
                ItemsUtil.setStackInSlot(maid.getMaidBauble(), 3, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                var box = new ItemStack(Items.SHULKER_BOX);
                box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(input.split(3), input.split(2))));
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
                var bundle = new ItemStack(Items.BUNDLE);
                var contents = new BundleContents.Mutable(BundleContents.EMPTY);
                check(contents.tryInsert(input.split(10)) == 10, "bundle");
                bundle.set(DataComponents.BUNDLE_CONTENTS, contents.toImmutable());
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, bundle);
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 2, input);
                maid.setItemInHand(MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            } else if (name.equals("variants")) {
                var named = input.split(2);
                named.set(DataComponents.CUSTOM_NAME, Component.literal("A"));
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, named);
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, input);
            } else ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, input);
            check(level.addFreshEntity(maid), "spawn " + name);
            trials.add(new Trial(name, maid, mill, recipe, amount, new ArrayList<>()));
            var eye = Vec3.atBottomCenterOf(center.relative(side, 3)).add(0, maid.getEyeHeight(), 0);
            var hit = MaidInteraction.clip(maid, eye, center, Vec3.atCenterOf(center));
            System.out.println("MILL_TEST " + name + " center=" + center + " first hit=" + hit.getBlockPos());
        }
    }

    private static void inspect(ServerLevel level, boolean done) {
        for (var t : trials) {
            System.out.println("MILL_TEST " + t.name + " " + t.status() + " " + t.maid.blockPosition() +
                    " powered=" + t.mill.hasEntity() + " input=" + t.mill.getInput() + " stock=" + t.stock()
                    + " feeds=" + t.feeds);
        }
        for (var t : trials) {
            if (!done) {
                if (t.name.equals("wall") || t.name.equals("late")) {
                    check(t.stock().size() == 1 && t.stock().getFirst().is(Items.WHEAT)
                            && t.mill.getInput().isEmpty(), "invalid feed " + t.name);
                    if (t.name.equals("late")) {
                        check(t.status().equals("no_power"), "missing power status");
                        power(level, t.mill);
                    } else {
                        check(t.status().equals("unreachable"), "wall " + t.status());
                        wall(level, t.mill.getBlockPos(), false);
                    }
                }
                continue;
            }
            var stock = t.stock();
            var expected = t.recipe.result().copyWithCount(t.recipe.result().getCount() * t.amount);
            check(stock.stream().allMatch(s -> ItemStack.isSameItemSameComponents(s, expected))
                    && stock.stream().mapToInt(ItemStack::getCount).sum() == expected.getCount(), "yield " + t.name + " expected " + expected);
            if (t.name.equals("boxed")) {
                var inventory = t.maid.getMaidInv().copyToList();
                check(inventory.get(0).is(Items.SHULKER_BOX) && inventory.get(1).is(Items.BUNDLE)
                        && t.maid.getMainHandItem().is(Items.IRON_SWORD), "changed equipment");
            }
            check(drivers.containsKey(t.mill) && t.mill.isBoundTo(drivers.get(t.mill))
                    && t.mill.getInput().isEmpty() && t.mill.isOutputEmpty(), "mill " + t.name);
        }
        if (done) {
            check(bindings == 9, "bound parts " + bindings);
            var loose = level.getEntitiesOfClass(ItemEntity.class, new AABB(0, 76, 0, 64, 88, 64));
            check(loose.size() == 1 && loose.getFirst().getItem().is(Items.BONE_MEAL)
                    && loose.getFirst().getItem().getCount() == 40, "lost product or took player's bone meal");
            for (var t : trials) {
                var expected = switch (t.name) {
                    case "boxed" -> List.of(8, 8, 1);
                    case "recipe" -> List.of(8, 3);
                    case "variants" -> List.of(7, 2);
                    default -> List.of(t.amount);
                };
                check(t.feeds.equals(expected), t.name + " feeds " + t.feeds + " expected " + expected);
            }
        }
    }
}
