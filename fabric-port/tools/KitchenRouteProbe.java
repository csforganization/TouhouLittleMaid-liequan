package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.MillstoneBlockEntity;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import vectorwing.farmersdelight.common.block.entity.CookingPotBlockEntity;

import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Kind.*;

public final class KitchenRouteProbe implements DedicatedServerModInitializer {
    private static final String F = "farmersdelight:", K = "kaleidoscope_cookery:";
    private static final String RICE = F + "cooking/cooked_rice";
    private static final Map<String, EntityMaid> cooks = new LinkedHashMap<>();
    private static final Map<String, BlockEntity> stations = new HashMap<>();
    private static boolean parallel;
    private static int direction, turns;
    private static double lastX;

    @Override
    public void onInitializeServer() {
        for (String step : List.of("start", "supply", "trace", "check")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, ctx, env) -> dispatcher.register(
                    Commands.literal("tlm_route_" + step).requires(s -> s.getEntity() == null).executes(source -> {
                        try {
                            var level = source.getSource().getLevel();
                            if (step.equals("start")) setup(level);
                            else trace(level);
                            if (step.equals("supply")) supply(level);
                            if (step.equals("check")) verify(level);
                            System.out.println("TLM_PROBE PASS route " + step);
                        } catch (Throwable error) {
                            error.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + error);
                        }
                        return 1;
                    })));
        }
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!cooks.containsKey("two")) return;
            var maid = cooks.get("two");
            if (maid.tickCount % 10 == 0 && maid.tickCount <= 420) {
                System.out.println("ROUTE tick " + maid.tickCount + " " + maid.getX() + " ground=" + maid.onGround()
                        + " " + maid.getTaskManager().cooking().status(0) + "/" + maid.getTaskManager().cooking().status(1)
                        + " nav=" + maid.getNavigation().getTargetPos() + " " + active("west") + "/" + active("east"));
            }
            double dx = maid.getX() - lastX;
            if (Math.abs(dx) > 0.02 && count(maid, F + "cooked_rice") < 2) {
                int now = dx > 0 ? 1 : -1;
                if (direction != 0 && now != direction) turns++;
                direction = now;
            }
            lastX = maid.getX();
            if (active("west") && active("east")) parallel = true;
        });
    }

    private static boolean active(String which) {
        var pot = (CookingPotBlockEntity) stations.get(which);
        return !pot.getInventory().getStackInSlot(0).isEmpty() || !pot.getMeal().isEmpty();
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static int count(EntityMaid maid, String item) {
        return maid.getMaidInv().copyToList().stream().filter(s -> s.is(BuiltInRegistries.ITEM.getOptional(
                Identifier.parse(item)).orElseThrow())).mapToInt(ItemStack::getCount).sum();
    }

    private static void give(EntityMaid maid, String id) {
        String[] parts = id.split("/");
        var item = BuiltInRegistries.ITEM.getOptional(Identifier.parse(parts[0])).orElseThrow();
        ItemsUtil.giveItemToMaid(maid, new ItemStack(item, parts.length == 1 ? 1 : Integer.parseInt(parts[1])));
    }

    private static EntityMaid cook(ServerLevel level, String name, int x, int z, String... bag) {
        var maid = new EntityMaid(level);
        maid.snapTo(x + 0.5, 80, z + 0.5, 0, 0);
        maid.setInvulnerable(true);
        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.MAID_BACKPACK_BIG)).orElseThrow());
        maid.setCustomName(Component.literal(name));
        maid.setOwnerReference(EntityReference.of(new UUID(0, 56981)));
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(new TaskCooking());
        check(level.addFreshEntity(maid), "spawn");
        for (var id : bag) give(maid, id);
        cooks.put(name, maid);
        return maid;
    }

    private static void assign(EntityMaid maid, int slot, String id, String station) {
        var level = (ServerLevel) maid.level();
        var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
        var recipe = Cookbook.get(level).find(Identifier.parse(id));
        check(recipe != null, id);
        ItemChefHat.select(hat, recipe.id());
        if (station != null) ItemChefHat.bind(hat, level, stations.get(station).getBlockPos());
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), slot, hat);
    }

    private static BlockPos place(ServerLevel level, String name, Kitchen.Kind kind, int x, int z) {
        var pos = new BlockPos(x, 80, z);
        if (kind == COOKING_POT || kind == WOK) level.setBlockAndUpdate(pos.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.getOptional(kind.block).orElseThrow().defaultBlockState());
        var block = level.getBlockEntity(pos);
        check(kind.matches(block), "place " + name);
        stations.put(name, block);
        return pos;
    }

    private static void wall(ServerLevel level, BlockPos center, boolean close) {
        for (var pos : BlockPos.betweenClosed(center.offset(-1, 0, -1), center.offset(1, 2, 1))) {
            if (!pos.equals(center)) level.setBlockAndUpdate(pos, (close ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        }
    }

    private static void setup(ServerLevel level) {
        var table = new BlockPos(29, 80, 51);
        level.setBlockAndUpdate(table, Blocks.CRAFTING_TABLE.defaultBlockState());
        var bowl = cook(level, "bowl", 34, 51, F + "cooked_rice", K + "braised_fish");
        assign(bowl, 0, K + "rice_bowl/braised_fish_rice_bowl", null);
        var named = bowl.getMaidBauble().copyToList().getFirst();
        ItemChefHat.bind(named, level, table);
        ItemsUtil.setStackInSlot(bowl.getMaidBauble(), 0, named);
        var bake = cook(level, "furnace", 34, 39, "potato", "coal");
        place(level, "furnace", FURNACE, 36, 39);
        assign(bake, 0, "minecraft:baked_potato", "furnace");

        var roast = cook(level, "roast", 31, 13, "beef", "chicken", "porkchop");
        place(level, "stove", STOVE, 29, 13);
        place(level, "fire", CAMPFIRE, 31, 15);
        place(level, "smoker", SMOKER, 33, 13);
        assign(roast, 0, "touhou_little_maid:stove/minecraft/cooked_beef_from_campfire_cooking", "stove");
        assign(roast, 1, "minecraft:cooked_chicken_from_campfire_cooking", "fire");
        assign(roast, 2, "minecraft:cooked_porkchop_from_smoking", "smoker");
        var old = new ItemEntity(level, 29.5, 81.1, 13.5, new ItemStack(net.minecraft.world.item.Items.COOKED_BEEF, 2));
        // 保持原版允许合堆的状态，但让场内其他女仆在本次测试期间没有普通拾取机会。
        old.setPickUpDelay(3000);
        level.addFreshEntity(old);

        var two = cook(level, "two", 12, 12, F + "rice/2", "bowl/2");
        lastX = two.getX();
        place(level, "west", COOKING_POT, 3, 12);
        place(level, "east", COOKING_POT, 21, 12);
        assign(two, 0, RICE, "west");
        assign(two, 1, RICE, "east");

        var fallback = cook(level, "fallback", 46, 10, F + "rice", "bowl");
        wall(level, place(level, "sealed", COOKING_POT, 43, 10), true);
        place(level, "open", COOKING_POT, 54, 10);
        assign(fallback, 0, RICE, null);

        var blocked = cook(level, "blocked", 10, 31, F + "rice", "bowl");
        wall(level, place(level, "closed", COOKING_POT, 16, 31), true);
        assign(blocked, 0, RICE, "closed");
        var cold = cook(level, "cold", 30, 30, F + "rice", "bowl");
        var unlit = place(level, "cold", COOKING_POT, 31, 30);
        level.setBlockAndUpdate(unlit.below(), Blocks.STONE.defaultBlockState());
        assign(cold, 0, RICE, "cold");

        var shared = cook(level, "shared", 49, 33, F + "rice/2", "bowl");
        place(level, "left", COOKING_POT, 47, 33);
        place(level, "right", COOKING_POT, 51, 33);
        assign(shared, 0, RICE, "left");
        assign(shared, 1, RICE, "right");

        var chain = cook(level, "chain", 14, 51, "cooked_cod", K + "iron_kitchen_knife", "rotten_flesh",
                "beef", F + "rice", "bowl");
        place(level, "board", BOARD, 6, 51);
        var millPos = place(level, "mill", MILL, 14, 55);
        var mill = (MillstoneBlockEntity) level.getBlockEntity(millPos);
        var state = mill.getBlockState();
        state.getBlock().setPlacedBy(level, millPos, state, null, new ItemStack(state.getBlock()));
        check(level.getBlockState(millPos.north()).is(state.getBlock()), "missing mill rim");
        var donkey = EntityTypes.DONKEY.create(level, EntitySpawnReason.COMMAND);
        donkey.snapTo(16.5, 80, 55.5, 0, 0);
        level.addFreshEntity(donkey);
        check(mill.canBindEntity(donkey), "mill power");
        mill.bindEntity(donkey);
        place(level, "soup", COOKING_POT, 22, 51);
        assign(chain, 0, F + "cooking/dog_food", "soup");

        var missing = cook(level, "missing", 46, 52, "cod", F + "iron_knife", K + "kitchen_shovel");
        place(level, "cut", CUTTING_BOARD, 44, 52);
        place(level, "wok", WOK, 48, 52);
        assign(missing, 0, F + "pot/cooked_cod_slice", "wok");
    }

    private static void supply(ServerLevel level) {
        var shared = cooks.get("shared");
        check(count(shared, F + "rice") == 1 && active("left") != active("right"), "double booked bowl");
        check(count(cooks.get("missing"), "cod") == 1, "cut without oil");
        check(count(cooks.get("blocked"), F + "rice") == 1 && !active("closed"), "cooked through wall");
        check(count(cooks.get("cold"), F + "rice") == 1 && !active("cold"), "cold pot");
        check(!active("sealed"), "fallback cooked through wall");
        var lacking = cooks.get("missing").getTaskManager().cooking().status(0);
        check(lacking.equals("need_base"), "wrong oil hint " + lacking);
        check(cooks.get("cold").getTaskManager().cooking().status(0).equals("no_heat"), "no heat hint");
        check(cooks.get("blocked").getTaskManager().cooking().status(0).equals("unreachable"), "no route hint");
        var roast = cooks.get("roast");
        check(roast.getTaskManager().cooking().status(2).equals("need_fuel"), "no smoker fuel hint");
        check(roast.getTaskManager().cooking().status(0).equals("no_heat"), "unlit stove");
        var stove = stations.get("stove");
        level.setBlockAndUpdate(stove.getBlockPos(), stove.getBlockState().setValue(
                net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, true));
        give(roast, "charcoal");
        give(shared, "bowl");
        give(cooks.get("missing"), K + "oil");
        wall(level, stations.get("closed").getBlockPos(), false);
        level.setBlockAndUpdate(stations.get("cold").getBlockPos().below(), Blocks.MAGMA_BLOCK.defaultBlockState());
    }

    private static void trace(ServerLevel level) {
        cooks.forEach((name, maid) -> System.out.println("ROUTE " + name + " " + maid.blockPosition() + " "
                + maid.getTaskManager().cooking().status(0) + "/" + maid.getTaskManager().cooking().status(1) + "/" + maid.getTaskManager().cooking().status(2) + " "
                + maid.getMaidInv().copyToList().stream().filter(s -> !s.isEmpty()).toList()));
        System.out.println("ROUTE turns=" + turns + " parallel=" + parallel);
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(0, 75, 0, 64, 86, 64)))
            System.out.println("ROUTE loose " + drop.getItem() + " " + drop.blockPosition());
    }

    private static void verify(ServerLevel level) {
        check(parallel && turns <= 6, "alternating route");
        for (var id : List.of("two", "shared", "cold", "fallback", "blocked")) {
            var maid = cooks.get(id);
            int served = id.equals("two") || id.equals("shared") ? 2 : 1;
            check(count(maid, F + "cooked_rice") == served && count(maid, "bowl") == 0
                    && count(maid, F + "rice") == 0, "servings " + id);
        }
        check(count(cooks.get("missing"), F + "cooked_cod_slice") == 1, "missing oil not resumed");
        var chain = cooks.get("chain");
        check(count(chain, F + "dog_food") == 1 && count(chain, "bone") == 2 && count(chain, "bone_meal") == 4,
                "three-stage preparation");
        var roast = cooks.get("roast");
        for (var meat : List.of("beef", "chicken", "porkchop")) {
            check(count(roast, "cooked_" + meat) == 1 && count(roast, meat) == 0, "hearth " + meat);
        }
        check(count(roast, "charcoal") == 0, "smoker fuel");
        var bowl = cooks.get("bowl");
        check(count(bowl, K + "braised_fish_rice_bowl") == 1 && count(bowl, F + "cooked_rice") == 0
                && count(bowl, K + "braised_fish") == 0 && count(bowl, "bowl") >= 1, "table bowl and containers");
        var furnace = cooks.get("furnace");
        check(count(furnace, "baked_potato") == 1 && count(furnace, "coal") == 0, "furnace and fuel");
        var loose = level.getEntitiesOfClass(ItemEntity.class, new AABB(0, 75, 0, 64, 86, 64));
        check(loose.size() == 1 && loose.getFirst().getItem().getCount() == 2
                && loose.getFirst().getItem().is(net.minecraft.world.item.Items.COOKED_BEEF), "lost or stolen items");
    }
}
