package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.FurnaceBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskMilk;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeMap;

import java.util.ArrayList;
import java.util.List;

/** Change an empty recipe set, a tagged ingredient, a running recipe and a Fabric component filter in place. */
public final class FurnaceReloadProbe implements DedicatedServerModInitializer {
    private EntityMaid maid;
    private int phase;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, selection) -> dispatcher.register(
                Commands.literal("tlm_furnace_reload").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS furnace_reload=" + phase);
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                })));
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private void stock() {
        var glint = new ItemStack(Items.EMERALD);
        glint.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                new ItemStack(Items.DIAMOND), new ItemStack(Items.EMERALD), glint, new ItemStack(Items.COAL, 4))));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
    }

    private int count(Item item) {
        var stock = new ArrayList<ItemStack>();
        InventoryAstrolabe.preview(maid, stock);
        stock.addAll(maid.getMaidInv().copyToList());
        return stock.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private void advance(ServerLevel level, int ticks) {
        for (int i = 0; i < ticks; i++) {
            maid.tickCount++;
            maid.getBackpackManager().automation().tick(level);
            maid.getBackpackManager().getFurnaceData().serverTick(level, maid);
        }
    }

    private void swapTable(ServerLevel level, FurnaceBackpackData furnace) throws ReflectiveOperationException {
        var field = RecipeManager.class.getDeclaredField("recipes");
        field.setAccessible(true);
        var manager = level.recipeAccess();
        var before = field.get(manager);
        var menu = Cookbook.get(level);
        // Test-only replacement under an unchanged manager, without a Fabric lifecycle event.
        var smaller = RecipeMap.create(manager.getRecipes().stream()
                .filter(recipe -> !recipe.id().identifier().toString().equals("test:probe")).toList());
        try {
            field.set(manager, smaller);
            check(menu != Cookbook.get(level), "cookbook retained a replaced recipe map");
            furnace.serverTick(level, maid);
            check(furnace.getDataAccess().get(FurnaceBackpackData.PROGRESS) == 0
                    && furnace.getItem(0).is(Items.DIAMOND) && furnace.getItem(2).isEmpty(), "stale preview");
            var held = furnace.removeItem(0, 1);
            check(WorkInventory.store(maid, maid.getAvailableBackpackInv(), held, false, null).isEmpty(), "hold diamond");
            advance(level, 30);
            check(furnace.isEmpty() && count(Items.DIAMOND) == 1, "reused removed ingredient map");
        } finally {
            field.set(manager, before);
        }
        advance(level, 40);
        check(menu == Cookbook.get(level) && furnace.getDataAccess().get(FurnaceBackpackData.PROGRESS) > 0,
                "failed to restore original map");
        System.out.println("TLM_PROBE same manager, recipe map replaced and restored");
    }

    private void run(ServerLevel level) throws ReflectiveOperationException {
        if (maid == null) {
            maid = new EntityMaid(level);
            maid.snapTo(6.5, 80, 6.5, 0, 0);
            maid.setSchedule(MaidSchedule.ALL);
            maid.setTask(new TaskMilk());
            maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.FURNACE_BACKPACK)).orElseThrow());
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.MINI_HAKKERO));
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
            maid.getBackpackManager().automation().rule(MaidAutomation.Mode.FURNACE).enabled = true;
            stock();
        }
        check(WorkInventory.active(maid), "star disabled");
        var furnace = maid.getBackpackManager().getFurnaceData();
        switch (++phase) {
            case 1 -> {
                advance(level, 40);
                check(furnace.isEmpty() && count(Items.DIAMOND) == 1 && count(Items.EMERALD) == 2 && count(Items.COAL) == 4,
                        "unexpected recipe in base pack");
            }
            case 2 -> {
                advance(level, 50);
                check(furnace.getItem(0).is(Items.DIAMOND) && count(Items.DIAMOND) == 0 && count(Items.COAL) == 3,
                        "missed tagged ingredient");
                check(furnace.getDataAccess().get(FurnaceBackpackData.PROGRESS) > 0, "not running");
                swapTable(level, furnace);
            }
            case 3 -> {
                furnace.setItem(2, new ItemStack(Items.COPPER_INGOT));
                furnace.serverTick(level, maid);
                check(furnace.getItem(0).is(Items.DIAMOND) && furnace.getDataAccess().get(FurnaceBackpackData.PROGRESS) == 0,
                        "old output allowed wrong result");
                check(furnace.removeItem(2, 1).is(Items.COPPER_INGOT), "existing output lost");
                advance(level, 120);
                check(furnace.isEmpty() && count(Items.GOLD_INGOT) == 1 && count(Items.COPPER_INGOT) == 0,
                        "old result after changing running recipe");
            }
            case 4 -> {
                advance(level, 10);
                var input = furnace.getItem(0);
                check(input.is(Items.EMERALD) && input.getOrDefault(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, false),
                        "component filter accepted a plain emerald or skipped the custom one");
                input.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
                advance(level, 90);
                check(furnace.getItem(0) == input && count(Items.COPPER_INGOT) == 0
                        && furnace.getDataAccess().get(FurnaceBackpackData.PROGRESS) == 0, "cached component condition");
                input.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                advance(level, 110);
                check(furnace.isEmpty() && count(Items.COPPER_INGOT) == 1 && count(Items.EMERALD) == 1 && count(Items.COAL) == 3,
                        "custom recipe or fuel count");
            }
            case 5 -> {
                var glint = new ItemStack(Items.EMERALD);
                glint.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                for (var extra : List.of(new ItemStack(Items.DIAMOND), glint)) {
                    check(WorkInventory.store(maid, maid.getAvailableBackpackInv(), extra, false, null).isEmpty(), "refill");
                }
                advance(level, 150);
                check(furnace.isEmpty() && count(Items.GOLD_INGOT) == 1 && count(Items.COPPER_INGOT) == 1
                        && count(Items.DIAMOND) == 1 && count(Items.EMERALD) == 2 && count(Items.COAL) == 3,
                        "stale custom input after disabling pack");
            }
            default -> throw new AssertionError(phase);
        }
    }
}
