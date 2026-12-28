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
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.PotBlockEntity;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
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
import net.minecraft.world.phys.AABB;
import vectorwing.farmersdelight.common.block.entity.CookingPotBlockEntity;

import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Kind.*;

public final class PantryProbe implements DedicatedServerModInitializer {
    private static final String F = "farmersdelight:";
    private static final String K = "kaleidoscope_cookery:";
    private static final String C = "kaleidoscope_chinesefood:";
    private static final AABB AREA = new AABB(0, 78, 0, 16, 86, 16);
    private static final BlockPos WOK_POS = new BlockPos(6, 80, 4);
    private static final BlockPos RICE_POS = new BlockPos(8, 80, 4);
    private static boolean overlap;

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var level = server.overworld();
            if (!overlap && level.isLoaded(WOK_POS) && level.getBlockEntity(WOK_POS) instanceof PotBlockEntity pot
                    && pot.getStatus() == 1 && level.getBlockEntity(RICE_POS) instanceof CookingPotBlockEntity rice
                    && rice.getInventory().getStackInSlot(0).is(item(F + "rice"))) {
                overlap = true;
                System.out.println("TLM_PROBE overlap hot wok + heating rice, wok remaining " + pot.getCurrentTick());
            }
        });
        for (var mode : List.of("setup", "inspect", "finish")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_pantry_" + mode).requires(source -> source.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            if (mode.equals("setup")) start(level);
                            else inspect(level, mode.equals("finish"));
                            System.out.println("TLM_PROBE PASS pantry " + mode);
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
        if (!kind.cutting()) level.setBlockAndUpdate(pos.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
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

    private static void start(ServerLevel level) {
        var rice = cook(level, "bundle", 2, 3, pack(Items.BUNDLE, stack(F + "rice", 3), stack("bowl", 3)));
        station(rice, 0, COOKING_POT, F + "cooking/cooked_rice", new BlockPos(2, 80, 2), true);
        var pair = cook(level, "dual", 7, 4, pack(item("blue_shulker_box"), stack("cod", 1), stack(K + "kitchen_shovel", 1),
                stack(K + "oil", 1), stack(F + "rice", 1), stack("bowl", 1)));
        station(pair, 0, WOK, K + "pot/cooked_cod", WOK_POS, true);
        station(pair, 1, COOKING_POT, F + "cooking/cooked_rice", RICE_POS, true);
        var tea = cook(level, "tea", 12, 4, pack(item("red_shulker_box"), stack(K + "dried_tea_leaves", 3),
                stack("water_bucket", 1), stack(K + "empty_cup", 7), stack("diamond", 1)),
                pack(Items.BUNDLE, stack("redstone", 1), stack(K + "empty_cup", 5), stack(K + "dried_tea_leaves", 5)));
        level.setBlockAndUpdate(new BlockPos(13, 80, 4), Blocks.CRAFTING_TABLE.defaultBlockState());
        station(tea, 0, TEAPOT, C + "teapot/dianhong_tea", new BlockPos(12, 80, 3), true);
        var prep = cook(level, "prep", 4, 11, pack(Items.SHULKER_BOX, stack("cod", 1), stack(F + "iron_knife", 1),
                stack(K + "oil", 1), stack(K + "kitchen_shovel", 1)));
        station(prep, 0, WOK, F + "pot/cooked_cod_slice", new BlockPos(5, 80, 11), true);
        station(prep, 1, CUTTING_BOARD, null, new BlockPos(3, 80, 11), false);
        var furnace = cook(level, "fuel", 11, 11, pack(Items.SHULKER_BOX, stack("potato", 2), stack("coal", 1)));
        var baked = Cookbook.get(level).dishes(SMOKER).stream().filter(d -> d.result().is(Items.BAKED_POTATO)).findFirst().orElseThrow();
        station(furnace, 0, SMOKER, baked.id().toString(), new BlockPos(11, 80, 10), false);
    }

    private static void inspect(ServerLevel level, boolean verify) {
        var stocks = new TreeMap<String, List<ItemStack>>();
        for (var maid : level.getEntitiesOfClass(EntityMaid.class, AREA)) {
            var work = maid.getTaskManager().cooking();
            String name = maid.getName().getString();
            var stock = new ArrayList<ItemStack>();
            InventoryAstrolabe.preview(maid, stock);
            System.out.println("TLM_PROBE pantry " + name + " " + work.status(0) + "/" + work.status(1) + " " + stock);
            stocks.put(name, stock);
            if (verify) {
                for (var hand : InteractionHand.values()) check(maid.getItemInHand(hand).getCount() == 64
                        && maid.getItemInHand(hand).is(Items.STONE), "hands " + name);
                for (var s : maid.getMaidInv().copyToList()) check(s.isEmpty() || s.has(DataComponents.BUNDLE_CONTENTS)
                        || s.has(DataComponents.CONTAINER) || s.is(Items.STONE) && s.getCount() == 64, "outside " + s);
            }
        }
        if (!verify) return;
        check(stocks.size() == 5, "cooks " + stocks.keySet());
        expect(stocks.get("bundle"), F + "cooked_rice", 3);
        expect(stocks.get("bundle"), F + "rice", 0);
        expect(stocks.get("dual"), F + "cooked_rice", 1);
        expect(stocks.get("dual"), "cooked_cod", 1);
        expect(stocks.get("dual"), K + "kitchen_shovel", 1);
        expect(stocks.get("tea"), C + "dianhong_tea", 12);
        expect(stocks.get("tea"), K + "empty_cup", 0);
        expect(stocks.get("tea"), "bucket", 1);
        expect(stocks.get("tea"), "diamond", 1);
        expect(stocks.get("prep"), F + "cooked_cod_slice", 1);
        expect(stocks.get("prep"), F + "iron_knife", 1);
        expect(stocks.get("fuel"), "baked_potato", 2);
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "spilled food");
    }

    private static void expect(List<ItemStack> stock, String id, int count) {
        check(stock.stream().filter(s -> s.is(item(id))).mapToInt(ItemStack::getCount).sum() == count, id + " x" + count + " " + stock);
    }
}
