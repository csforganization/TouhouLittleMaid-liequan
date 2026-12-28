package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidLiquidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskMilk;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitRecipes;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskBowAttack;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.TaskEquipUtil;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import java.util.Arrays;
import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation.Mode.*;

public final class AutomationProbe implements DedicatedServerModInitializer {
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_auto").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        ServerLevel level = ctx.getSource().getLevel();
                        liquids(level);
                        intervals(level);
                        smelt(level);
                        craft(level);
                        storage(level);
                        supplies(level);
                        recipes(level);
                        System.out.println("TLM_PROBE PASS automation");
                    } catch (Throwable err) {
                        err.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + err);
                    }
                    return 1;
                })));
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static EntityMaid maid(ServerLevel level, Item pack, Item gear) {
        var maid = new EntityMaid(level);
        maid.snapTo(6.5, 80, 6.5, 0, 0);
        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(pack)).orElseThrow());
        maid.setSchedule(MaidSchedule.ALL);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(gear));
        return maid;
    }

    private static MaidAutomation rules(EntityMaid maid) {
        return maid.getBackpackManager().automation();
    }

    private static int count(EntityMaid maid, Item item) {
        return maid.getMaidInv().copyToList().stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static void set(EntityMaid maid, int slot, Item item, int count) {
        ItemsUtil.setStackInSlot(maid.getMaidInv(), slot, new ItemStack(item, count));
    }

    private static void advance(ServerLevel level, EntityMaid maid, int ticks) {
        for (int i = 0; i < ticks; i++) {
            maid.tickCount++;
            rules(maid).tick(level);
        }
    }

    private static void intervals(ServerLevel level) {
        int original = ServerConfig.TANK_INTERVAL.get();
        try {
            for (int period : List.of(1, 10, 13)) {
                ServerConfig.TANK_INTERVAL.set(period);
                int[] buckets = new int[period];
                for (int i = 0; i < 2 * period; i++) {
                    var worker = maid(level, InitItems.TANK_BACKPACK, InitItems.IBUKI_GOURD);
                    set(worker, 0, Items.WATER_BUCKET, 1);
                    set(worker, 1, Items.WATER_BUCKET, 1);
                    rules(worker).rule(TANK).enabled = true;
                    var data = worker.getBackpackManager().getTankData().getDataAccess();
                    worker.guiOpening = true;
                    advance(level, worker, period);
                    check(data.get(0) == 0, "automation while GUI open");
                    worker.guiOpening = false;
                    int first = 0;
                    for (int tick = 1; tick <= 2 * period; tick++) {
                        advance(level, worker, 1);
                        if (first == 0 && data.get(0) != 0) first = tick;
                        int expected = first == 0 ? 0 : tick < first + period ? 1000 : 2000;
                        check(data.get(0) == expected, "unexpected transfer at " + period + "/" + tick);
                    }
                    check(first > 0 && first <= period && count(worker, Items.BUCKET) == 2, "first or second transfer");
                    buckets[first - 1]++;
                }
                int peak = Arrays.stream(buckets).max().orElseThrow();
                check(peak == 2, "burst transfers " + Arrays.toString(buckets));
                System.out.println("TLM_METRIC tank period=" + period + " workers=" + (2 * period) + " peak=" + peak);
            }
        } finally {
            ServerConfig.TANK_INTERVAL.set(original);
        }
    }

    private static void liquids(ServerLevel level) {
        var maid = maid(level, InitItems.TANK_BACKPACK, InitItems.IBUKI_GOURD);
        var pos = new BlockPos(7, 80, 6);
        set(maid, 0, Items.BUCKET, 2);
        level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 3));
        check(!MaidLiquidTask.collect(level, maid, pos), "flowing water");
        level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState());
        rules(maid).rule(COLLECT).filter.add("minecraft:lava_bucket");
        check(!MaidLiquidTask.collect(level, maid, pos), "ignored filter");
        rules(maid).rule(COLLECT).filter.clear();
        check(MaidLiquidTask.collect(level, maid, pos) && level.getFluidState(pos).isEmpty(), "source pickup");
        var tank = maid.getBackpackManager().getTankData();
        rules(maid).tick(level);
        check(count(maid, Items.WATER_BUCKET) == 1 && tank.getDataAccess().get(0) == 0, "default off");
        rules(maid).rule(TANK).enabled = true;
        advance(level, maid, 10);
        check(tank.getDataAccess().get(0) == 1000 && count(maid, Items.BUCKET) == 2, "tank");
        set(maid, 3, Items.LAVA_BUCKET, 1);
        advance(level, maid, 10);
        check(tank.getDataAccess().get(0) == 1000 && count(maid, Items.LAVA_BUCKET) == 1, "fluid rollback");
        level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState());
        for (int i = 1; i < maid.getAvailableBackpackInv().size(); i++) set(maid, i, Items.STONE, 64);
        maid.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 64));
        maid.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new ItemStack(Items.STONE, 64));
        check(!MaidLiquidTask.collect(level, maid, pos) && level.getFluidState(pos).isSource()
                && count(maid, Items.BUCKET) == 2, "full inventory drained source");
    }

    private static void smelt(ServerLevel level) {
        var maid = maid(level, InitItems.FURNACE_BACKPACK, InitItems.MINI_HAKKERO);
        var furnace = maid.getBackpackManager().getFurnaceData();
        var rule = rules(maid).rule(FURNACE);
        rule.enabled = true;
        rule.reserve = 1;
        rule.filter.add("minecraft:raw_iron");
        set(maid, 0, Items.RAW_GOLD, 3);
        set(maid, 1, Items.RAW_IRON, 2);
        set(maid, 2, Items.COAL, 2);
        for (maid.tickCount = 1; maid.tickCount <= 240; maid.tickCount++) {
            rules(maid).tick(level);
            furnace.serverTick(level, maid);
        }
        check(count(maid, Items.IRON_INGOT) == 1 && count(maid, Items.RAW_GOLD) == 3
                && count(maid, Items.RAW_IRON) == 1 && count(maid, Items.COAL) == 1, "smelt filter/reserve");
    }

    private static void craft(ServerLevel level) {
        var maid = maid(level, InitItems.CRAFTING_TABLE_BACKPACK, InitItems.ALICE_DOLL);
        var grid = List.of(Items.MILK_BUCKET, Items.MILK_BUCKET, Items.MILK_BUCKET, Items.SUGAR,
                Items.EGG, Items.SUGAR, Items.WHEAT, Items.WHEAT, Items.WHEAT);
        check(rules(maid).remember(level, grid.stream().map(ItemStack::new).toList()), "cake template");
        rules(maid).rule(CRAFT).enabled = true;
        for (int i = 0; i < 8; i++) set(maid, i, grid.get(i), 1);
        var drop = new ItemEntity(level, 6, 80, 6, new ItemStack(Items.WHEAT));
        check(maid.pickupItem(drop, false), "pickup");
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        maid.saveWithoutId(output);
        var reloaded = new EntityMaid(level);
        reloaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        advance(level, reloaded, 10);
        check(count(reloaded, Items.CAKE) == 1 && count(reloaded, Items.BUCKET) == 3
                && count(reloaded, Items.WHEAT) == 0, "recipe or remainders after load");
        var full = maid(level, InitItems.CRAFTING_TABLE_BACKPACK, InitItems.ALICE_DOLL);
        var logs = Arrays.asList(new ItemStack(Items.OAK_LOG), ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY,
                ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY);
        check(rules(full).remember(level, logs), "plank template");
        rules(full).rule(CRAFT).enabled = true;
        set(full, 0, Items.OAK_LOG, 2);
        for (int i = 1; i < full.getAvailableBackpackInv().size(); i++) set(full, i, Items.STONE, 64);
        rules(full).pickedUp(logs.getFirst());
        advance(level, full, 10);
        check(count(full, Items.OAK_LOG) == 2 && count(full, Items.OAK_PLANKS) == 0, "craft rollback");
        long unchanged = full.getItemManager().backpackRevision();
        for (int j = 0; j < 6; j++) {

            advance(level, full, 10);
        }
        check(full.getItemManager().backpackRevision() == unchanged, "failed transaction dirtied inventory");
        ItemsUtil.setStackInSlot(full.getMaidInv(), 1, ItemStack.EMPTY);

        advance(level, full, 10);
        check(count(full, Items.OAK_LOG) == 1 && count(full, Items.OAK_PLANKS) == 4, "did not wake on free slot");

        var mixed = maid(level, InitItems.CRAFTING_TABLE_BACKPACK, InitItems.ALICE_DOLL);
        ItemsUtil.setStackInSlot(mixed.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        var samples = java.util.Collections.nCopies(9, new ItemStack(Items.DIAMOND));
        check(rules(mixed).remember(level, samples), "diamond template");
        var rule = rules(mixed).rule(CRAFT);
        rule.enabled = true;
        rule.reserve = 1;
        var marked = new ItemStack(Items.DIAMOND, 32);
        marked.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(marked, new ItemStack(Items.DIAMOND, 3))));
        var pouch = new ItemStack(Items.BUNDLE);
        pouch.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(new ItemStackTemplate(Items.DIAMOND, 2))));
        ItemsUtil.setStackInSlot(mixed.getMaidInv(), 0, box);
        ItemsUtil.setStackInSlot(mixed.getMaidInv(), 1, pouch);
        set(mixed, 2, Items.DIAMOND, 4);
        rules(mixed).pickedUp(samples.getFirst());
        advance(level, mixed, 10);
        checkMixed(mixed, 9, 0);
        set(mixed, 2, Items.DIAMOND, count(mixed, Items.DIAMOND) + 1);

        advance(level, mixed, 10);
        checkMixed(mixed, 1, 1);
        System.out.println("TLM_PROBE crafting full rollback, wake, mixed box/bundle, reserve and custom components");
    }

    private static void checkMixed(EntityMaid maid, int loose, int blocks) {
        var all = new java.util.ArrayList<>(maid.getMaidInv().copyToList());
        InventoryAstrolabe.preview(maid, all);
        check(all.stream().filter(s -> s.is(Items.DIAMOND) && s.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE))
                .mapToInt(ItemStack::getCount).sum() == 32, "changed custom diamond");
        check(all.stream().filter(s -> s.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum() == loose + 32
                && all.stream().filter(s -> s.is(Items.DIAMOND_BLOCK)).mapToInt(ItemStack::getCount).sum() == blocks,
                "wrong combined ingredient count");
    }

    private static void storage(ServerLevel level) {
        for (Item container : List.of(Items.BUNDLE, Items.SHULKER_BOX)) {
            var maid = maid(level, InitItems.CRAFTING_TABLE_BACKPACK, InitItems.INVENTORY_ASTROLABE);
            maid.setTask(new TaskCollectLiquid());
            var box = new ItemStack(container);
            if (container == Items.BUNDLE) {
                box.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(
                        new ItemStackTemplate(Items.BUCKET, 2), new ItemStackTemplate(Items.EMERALD, 5))));
            } else {
                box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.BUCKET, 2),
                        new ItemStack(Items.EMERALD, 5))));
            }
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
            set(maid, 1, Items.EMERALD, 4);
            advance(level, maid, 10);
            check(count(maid, Items.BUCKET) == 0 && stored(maid, Items.BUCKET) == 2, "premature unpacking " + container);
            maid.setTask(new TaskMilk());
            advance(level, maid, 10);
            check(count(maid, Items.BUCKET) == 1, "supply " + container + " " + maid.getScheduleDetail());
            advance(level, maid, 10);
            check(count(maid, Items.BUCKET) == 1 && count(maid, Items.EMERALD) == 0, "reserve " + container);
            check(InventoryAstrolabe.take(maid, s -> s.is(Items.EMERALD), 16).getCount() == 9, "lost items " + container);
            var nested = new ItemStack(Items.SHULKER_BOX);
            nested.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(box)));
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, nested);
            check(InventoryAstrolabe.take(maid, s -> s.is(Items.BUCKET), 1).isEmpty(), "nested access");
        }
    }

    private static ItemStack box(ItemStack... content) {
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(content)));
        return box;
    }

    private static ItemStack pouch(ItemStack... content) {
        var bag = new ItemStack(Items.BUNDLE);
        var bundle = new BundleContents.Mutable(BundleContents.EMPTY);
        for (var stack : content) check(bundle.tryInsert(stack) > 0 && stack.isEmpty(), "bundle capacity");
        bag.set(DataComponents.BUNDLE_CONTENTS, bundle.toImmutable());
        return bag;
    }

    private static EntityMaid full(ServerLevel level, Item backpack, Item gear, ItemStack... items) {
        var m = maid(level, backpack, gear);
        m.setTask(new TaskCollectLiquid());
        ItemsUtil.setStackInSlot(m.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        for (int i = 0; i < m.getAvailableBackpackInv().size(); i++) {
            ItemsUtil.setStackInSlot(m.getMaidInv(), i, i < items.length ? items[i] : new ItemStack(Items.STONE, 64));
        }
        for (var hand : InteractionHand.values()) m.setItemInHand(hand, new ItemStack(Items.STONE, 64));
        check(WorkInventory.active(m), "inactive");
        return m;
    }

    private static int stored(EntityMaid m, Item item) {
        var stocks = new java.util.ArrayList<ItemStack>();
        InventoryAstrolabe.preview(m, stocks);
        return stocks.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static void supplies(ServerLevel level) {
        var m = full(level, InitItems.TANK_BACKPACK, InitItems.IBUKI_GOURD,
                box(new ItemStack(Items.BUCKET, 2)), pouch(new ItemStack(Items.DIAMOND, 4)));
        var pos = new BlockPos(7, 80, 6);
        var tank = m.getBackpackManager().getTankData();
        var water = rules(m).rule(TANK);
        water.enabled = true;
        check(stored(m, Items.BUCKET) == 2 && MaidLiquidTask.collect(level, m, pos), "full bag bucket");
        check(level.getFluidState(pos).isEmpty() && stored(m, Items.WATER_BUCKET) == 1, "source");
        advance(level, m, 10);
        check(stored(m, Items.BUCKET) == 2 && tank.getDataAccess().get(0) == 1000, "tank return");
        ItemsUtil.setStackInSlot(m.getMaidInv(), 0, box(new ItemStack(Items.LAVA_BUCKET), new ItemStack(Items.WATER_BUCKET)));

        advance(level, m, 10);
        check(tank.getDataAccess().get(0) == 2000 && stored(m, Items.LAVA_BUCKET) == 1 && stored(m, Items.BUCKET) == 1,
                "mixed fluid order");
        var s = full(level, InitItems.FURNACE_BACKPACK, InitItems.MINI_HAKKERO,
                box(new ItemStack(Items.RAW_IRON, 2), new ItemStack(Items.COAL)), pouch(new ItemStack(Items.COAL)));
        var furnace = s.getBackpackManager().getFurnaceData();
        var rule = rules(s).rule(FURNACE);
        rule.enabled = true;
        rule.reserve = 1;
        rule.filter.add("minecraft:raw_iron");
        for (s.tickCount = 1; s.tickCount <= 240; s.tickCount++) {
            rules(s).tick(level);
            furnace.serverTick(level, s);
        }
        check(stored(s, Items.IRON_INGOT) == 1 && stored(s, Items.RAW_IRON) == 1 && stored(s, Items.COAL) == 1, "stored reserve");
        var grid = List.of(Items.MILK_BUCKET, Items.MILK_BUCKET, Items.MILK_BUCKET, Items.SUGAR,
                Items.EGG, Items.SUGAR, Items.WHEAT, Items.WHEAT, Items.WHEAT);
        var c = full(level, InitItems.CRAFTING_TABLE_BACKPACK, InitItems.ALICE_DOLL,
                box(new ItemStack(Items.MILK_BUCKET), new ItemStack(Items.MILK_BUCKET), new ItemStack(Items.MILK_BUCKET),
                        new ItemStack(Items.WHEAT, 2)), pouch(new ItemStack(Items.WHEAT), new ItemStack(Items.SUGAR, 2), new ItemStack(Items.EGG)));
        check(rules(c).remember(level, grid.stream().map(ItemStack::new).toList()), "remember");
        rules(c).rule(CRAFT).enabled = true;
        advance(level, c, 10);
        check(stored(c, Items.CAKE) == 1 && stored(c, Items.BUCKET) == 3 && stored(c, Items.WHEAT) == 0, "stored cake");
        for (var worker : List.of(c, s, m)) {
            check(count(worker, Items.STONE) == (worker.getAvailableBackpackInv().size() - 2) * 64, "ordinary inventory changed");
            for (var hand : InteractionHand.values()) check(worker.getItemInHand(hand).getCount() == 64, "hand changed");
        }
        var named = new ItemStack(Items.ARROW, 2);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("reserved"));
        var a = full(level, InitItems.CRAFTING_TABLE_BACKPACK, InitItems.ALICE_DOLL, box(named, new ItemStack(Items.BOW),
                new ItemStack(Items.DIAMOND, 5)), pouch(new ItemStack(Items.ARROW), new ItemStack(Items.DIAMOND, 9)));
        a.setTask(new TaskBowAttack());
        var inv = a.getAvailableBackpackInv();
        check(stored(a, Items.DIAMOND) == 14, "stock");
        try (var tx = Transaction.openOuter()) {
            var taken = WorkInventory.extract(a, inv, it -> it.is(Items.DIAMOND), 13, tx);
            check(taken.getCount() == 13 && stored(a, Items.DIAMOND) == 1, "in flight stock");
            check(WorkInventory.extract(a, inv, it -> it.is(Items.ARROW), 3, tx).isEmpty(), "merged names");
            check(WorkInventory.store(a, inv, taken, true, tx).isEmpty() && stored(a, Items.DIAMOND) == 1, "simulation");
        }
        check(stored(a, Items.DIAMOND) == 14 && stored(a, Items.ARROW) == 3, "rollback");
        check(TaskEquipUtil.tryEquipCarried(a, it -> it.is(Items.BOW)) && a.getMainHandItem().is(Items.BOW)
                && stored(a, Items.STONE) == 64 && stored(a, Items.BOW) == 0, "stored weapon");
        check(a.getCombatManager().consumeProjectile(named, 1) && stored(a, Items.ARROW) == 2, "stored ammunition");
        var namedLeft = WorkInventory.peek(a, inv, it -> ItemStack.isSameItemSameComponents(it, named));
        check(namedLeft.getCount() == 1, "wrong arrow");
        var old = MaidConfig.MAID_BACKPACK_BLACKLIST.get();
        MaidConfig.MAID_BACKPACK_BLACKLIST.set(List.of("minecraft:diamond"));
        check(WorkInventory.peek(a, inv, it -> it.is(Items.DIAMOND)).isEmpty(), "blacklist");
        MaidConfig.MAID_BACKPACK_BLACKLIST.set(old);
        a.guiOpening = true;
        check(WorkInventory.extract(a, inv, it -> it.is(Items.DIAMOND), 1, null).isEmpty(), "open inventory");
        a.guiOpening = false;
        ItemsUtil.setStackInSlot(a.getMaidBauble(), 1, ItemStack.EMPTY);
        check(WorkInventory.extract(a, inv, it -> it.is(Items.DIAMOND), 1, null).isEmpty(), "removed bauble");
        ItemsUtil.setStackInSlot(a.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        check(stored(a, Items.DIAMOND) == 14, "lost contents");
        System.out.println("TLM_PROBE stock milk/cake + 3 buckets, iron reserve, tank 2000, lava skipped, names + rollback + equip + ammo + remove OK");
    }

    private static void recipes(ServerLevel level) {
        boolean compat = FabricLoader.getInstance().isModLoaded("kaleidoscope_cookery");
        var targets = List.of(InitItems.IBUKI_GOURD, InitItems.MINI_HAKKERO, InitItems.ALICE_DOLL,
                InitItems.INVENTORY_ASTROLABE, InitItems.RECALL_BELL, InitItems.SCARLET_CHEF_HAT);
        int size = 0;
        for (var holder : level.recipeAccess().getRecipes()) {
            if (holder.value() instanceof AltarRecipe recipe && targets.contains(recipe.getResult().create().getItem())) {
                check(recipe.getIngredients().size() == 6 && recipe.cost().full(), "altar " + holder.id());
                size++;
            }
        }
        check(size == (compat ? 6 : 5), "active recipes " + size);
        var old = List.of(Items.SHULKER_BOX, Items.BUNDLE, InitItems.WIRELESS_IO, Items.DISPENSER,
                Items.CRYING_OBSIDIAN, Items.REDSTONE_BLOCK).stream().map(ItemStack::new).toList();
        check(!matches(level, old), "retired container recipe");
        var materials = List.of(Items.AMETHYST_BLOCK, Items.LODESTONE, Items.ENDER_EYE, Items.RECOVERY_COMPASS,
                Items.HOPPER, Items.SHULKER_SHELL).stream().map(ItemStack::new).toList();
        check(matches(level, materials), "astrolabe");
        materials.getFirst().set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND))));
        check(!matches(level, materials), "full container sacrificed");
        materials.getFirst().set(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
        materials.get(1).set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(new ItemStackTemplate(Items.DIAMOND))));
        check(!matches(level, materials), "filled bundle sacrificed");
        if (compat) {
            var ingredients = List.of("minecraft:heavy_core", "minecraft:white_wool", "kaleidoscope_cookery:kitchen_shovel",
                    "minecraft:enchanted_golden_apple", "minecraft:nether_star", "minecraft:netherite_block");
            check(matches(level, ingredients.stream().map(id -> new ItemStack(BuiltInRegistries.ITEM
                    .getOptional(Identifier.parse(id)).orElseThrow())).toList()), "chef hat");
        }
        System.out.println("TLM_PROBE full power altar recipes=" + size + " protected containers, retired recipe rejected");
    }

    private static boolean matches(ServerLevel level, List<ItemStack> items) {
        return level.recipeAccess().getRecipeFor(InitRecipes.ALTAR_RECIPE, CraftingInput.of(6, 1, items), level).isPresent();
    }
}
