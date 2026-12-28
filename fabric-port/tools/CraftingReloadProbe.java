package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class CraftingReloadProbe implements DedicatedServerModInitializer {
    private int phase;
    private EntityMaid worker;
    private CompoundTag saved;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, ctx, env) -> dispatcher.register(
                Commands.literal("tlm_craft_reload").requires(s -> s.getEntity() == null).executes(context -> {
                    try {
                        run(context.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS craft_reload=" + phase + " sticks=" + count(worker, Items.STICK));
                    } catch (Throwable ex) {
                        ex.printStackTrace();
                        System.out.println("TLM_PROBE FAIL phase=" + phase + " " + ex);
                    }
                    return 1;
                })));
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static EntityMaid create(ServerLevel level) {
        var maid = new EntityMaid(level);
        maid.snapTo(6.5, 80, 6.5, 0, 0);
        maid.setSchedule(MaidSchedule.ALL);
        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.CRAFTING_TABLE_BACKPACK)).orElseThrow());
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.ALICE_DOLL));
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND, 6))));
        var pouch = new ItemStack(Items.BUNDLE);
        pouch.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(new ItemStackTemplate(Items.FLINT, 6))));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, pouch);
        for (int slot = 2; slot < maid.getAvailableBackpackInv().size(); slot++) {
            ItemsUtil.setStackInSlot(maid.getMaidInv(), slot, new ItemStack(Items.STONE, 64));
        }
        return maid;
    }

    private static int count(EntityMaid maid, Item item) {
        var stock = new ArrayList<ItemStack>();
        InventoryAstrolabe.preview(maid, stock);
        stock.addAll(maid.getMaidInv().copyToList());
        return stock.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static void verify(ServerLevel level, EntityMaid maid, int crafts, int cycles) {
        var rules = maid.getBackpackManager().automation();
        for (int i = 0; i < cycles * 10; i++) {
            maid.tickCount++;
            rules.tick(level);
        }
        check(count(maid, Items.STICK) == crafts * 3 && count(maid, Items.BLAZE_ROD) == 0, "output changed");
        check(count(maid, Items.DIAMOND) == 6 - crafts && count(maid, Items.FLINT) == 6 - crafts, "incorrect consumption");
        check(count(maid, Items.STONE) == (maid.getAvailableBackpackInv().size() - 2) * 64, "neighbor loss");
    }

    private void run(ServerLevel level) {
        if (++phase == 1) {
            worker = create(level);
            var rules = worker.getBackpackManager().automation();
            var grid = new ArrayList<>(Collections.nCopies(9, ItemStack.EMPTY));
            grid.set(0, new ItemStack(Items.DIAMOND));
            grid.set(8, new ItemStack(Items.FLINT));
            check(rules.remember(level, grid) && rules.recipeId().equals("stock:memory"), "missing template");
            rules.rule(MaidAutomation.Mode.CRAFT).enabled = true;
            rules.pickedUp(grid.getFirst());
            var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            rules.save(out);
            saved = out.buildResult();

            for (String field : List.of("recipe_result", "recipe_slots", "Items", "legacy")) {
                var copy = saved.copy();
                switch (field) {
                    case "recipe_result" -> copy.putString("recipe_result", "vanished:ingredient");
                    case "recipe_slots" -> copy.putInt("recipe_slots", 1);
                    case "Items" -> copy.getListOrEmpty("Items").removeLast();
                    case "legacy" -> {
                        copy.remove("recipe_result");
                        copy.remove("recipe_slots");
                    }
                }
                var restored = create(level);
                restored.getBackpackManager().automation().read(TagValueInput.create(ProblemReporter.DISCARDING,
                        level.registryAccess(), copy));
                verify(level, restored, field.equals("legacy") ? 1 : 0, 1);
            }
            rules.read(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
        } else if (phase <= 6) {
            verify(level, worker, 0, 24);
            var restored = create(level);
            restored.getBackpackManager().automation().read(TagValueInput.create(ProblemReporter.DISCARDING,
                    level.registryAccess(), saved.copy()));
            verify(level, restored, 0, 1);
        } else {
            verify(level, worker, phase - 6, 1);
        }
    }
}
