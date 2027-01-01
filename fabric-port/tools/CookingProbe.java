package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.*;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.BambooTrayBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.PotBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.SteamerBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.StockpotBlockEntity;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import vectorwing.farmersdelight.common.block.entity.CookingPotBlockEntity;

import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Kind.*;

public final class CookingProbe implements DedicatedServerModInitializer {
    private static final String K = "kaleidoscope_cookery:";
    private static final String F = "farmersdelight:";
    private static final BlockPos ORIGIN = new BlockPos(0, 80, 0);

    public void onInitializeServer() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerConfig.ACTIVITY_POWER_CHANCE.set(0);
            ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
        });
        for (String step : List.of("start", "check", "status", "ready", "packed", "hold", "unpack")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_cook_" + step).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            ServerLevel level = ctx.getSource().getLevel();
                            if (step.equals("ready")) {
                                int ready = 0;
                                for (var maid : level.getEntitiesOfClass(EntityMaid.class, new AABB(ORIGIN).inflate(28))) {
                                    var name = maid.getName().getString();
                                    if (!name.equals("full") && !name.equals("pair")) continue;
                                    var input = item(name.equals("pair") ? F + "rice" : "kaleidoscope_chinesefood:dianhong_tea_bag");
                                    if (maid.getTaskManager().cooking().busy() && !maid.equippedMainHand().is(input)
                                            && !maid.getOffhandItem().is(input)
                                            && maid.getTaskInv().copyToList().stream().noneMatch(s -> s.is(input))
                                            && maid.getMaidInv().copyToList().stream().noneMatch(s -> s.is(input))) ready++;
                                }
                                System.out.println("TLM_PROBE cooking inputs " + ready);
                                return 1;
                            }
                            if (step.equals("start")) start(level);
                            else if (step.equals("packed") || step.equals("unpack") || step.equals("hold")) capacity(level, step);
                            else status(level, step.equals("check"));
                            System.out.println("TLM_PROBE PASS cooking " + step);
                        } catch (Throwable err) {
                            err.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + err);
                        }
                        return 1;
                    })));
        }
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static EntityMaid cook(ServerLevel level, String name, int x, int z, String... supplies) {
        var maid = new EntityMaid(level);
        maid.snapTo(x + 0.5, 80, z + 0.5, 0, 0);
        maid.setInvulnerable(true);
        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.MAID_BACKPACK_BIG)).orElseThrow());
        maid.setCustomName(Component.literal(name));
        maid.setTame(true, false);
        maid.setOwnerReference(EntityReference.of(new UUID(0, 58395)));
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(new TaskCooking());
        for (int i = 0; i < supplies.length; i++) {
            var pair = supplies[i].split("/");
            ItemsUtil.setStackInSlot(maid.getMaidInv(), i, new ItemStack(item(pair[0]),
                    pair.length == 1 ? 1 : Integer.parseInt(pair[1])));
        }
        check(level.addFreshEntity(maid), "spawn");
        return maid;
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.getValueOrThrow(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.ITEM, Identifier.parse(id)));
    }

    private static void station(EntityMaid maid, int slot, Kitchen.Kind kind, String recipe, BlockPos pos) {
        var level = (ServerLevel) maid.level();
        if (!kind.cutting()) level.setBlockAndUpdate(pos.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.getValue(kind.block).defaultBlockState());
        check(kind.matches(level.getBlockEntity(pos)), kind + " placement");
        if (kind == COOKING_POT) {
            var pot = (CookingPotBlockEntity) level.getBlockEntity(pos);
            var rice = Cookbook.get(level).find(Identifier.parse(F + "cooking/cooked_rice"));
            System.out.println("COOK pot heated " + pot.isHeated() + " rice " + rice.ingredients().getFirst().test(item(F + "rice").getDefaultInstance())
                    + " bowl " + (rice.carrier() == null || rice.carrier().test(Items.BOWL.getDefaultInstance())));
        }
        if (recipe == null) return;
        var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
        var dish = Cookbook.get(level).find(Identifier.parse(recipe));
        check(dish != null && dish.kind() == kind, recipe);
        ItemChefHat.select(hat, dish.id());
        ItemChefHat.bind(hat, level, pos);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), slot, hat);
        check(ItemChefHat.position(hat, level).equals(pos), "binding");
    }

    private static void start(ServerLevel level) {
        for (var kind : values()) {
            var dishes = Cookbook.get(level).dishes(kind);
            System.out.println("COOK " + kind + " recipes: " + dishes.size());
        }
        check(ItemChefHat.recipe(ItemStack.EMPTY) == null && ItemChefHat.recipe(new ItemStack(InitItems.SCARLET_CHEF_HAT)) == null, "auto mode");
        String lid = K + "stockpot_lid", oil = K + "oil", shovel = K + "kitchen_shovel";
        String bowl = "bowl/6", knife = F + "iron_knife";
        for (int i = 0; i < 16; i++) {
            for (var wall : List.of(ORIGIN.offset(0, 0, i), ORIGIN.offset(15, 0, i),
                    ORIGIN.offset(i, 0, 0), ORIGIN.offset(i, 0, 15))) {
                level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
            }
        }
        var multi = cook(level, "multi", 3, 3, "cod", shovel, oil, K + "rice", lid, "water_bucket", bowl);
        station(multi, 0, WOK, K + "pot/cooked_cod", ORIGIN.offset(2, 0, 3));
        station(multi, 1, SOUP, K + "stockpot/rice_1", ORIGIN.offset(4, 0, 3));
        var auto = cook(level, "auto", 11, 3, bowl);
        var pantry = new ItemStack(item("blue_shulker_box"));
        pantry.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(item(F + "rice")))));
        ItemsUtil.setStackInSlot(auto.getMaidInv(), 1, pantry);
        ItemsUtil.setStackInSlot(auto.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        station(auto, 0, COOKING_POT, null, ORIGIN.offset(12, 0, 3));
        var competitor = cook(level, "other", 13, 3, F + "rice", bowl);
        station(competitor, 0, COOKING_POT, F + "cooking/cooked_rice", ORIGIN.offset(12, 0, 3));
        auto.getTaskManager().cooking().step(level, auto);
        competitor.getTaskManager().cooking().step(level, competitor);
        check(auto.getTaskManager().cooking().busy() && !competitor.getTaskManager().cooking().busy(), "exclusive pot");
        check(competitor.getFavorability() == 0, "reward for waiting for a busy pot");
        expect(competitor, F + "rice", 1);
        competitor.discard();
        var cut = cook(level, "cut", 3, 11, "tropical_fish", K + "iron_kitchen_knife", "cooked_cod", knife);
        station(cut, 0, BOARD, K + "chopping_board/sashimi", ORIGIN.offset(2, 0, 11));
        station(cut, 1, CUTTING_BOARD, F + "cutting/cooked_cod", ORIGIN.offset(4, 0, 11));
        var prep = cook(level, "prep", 11, 11, "cod", knife, oil, shovel);
        station(prep, 0, WOK, F + "pot/cooked_cod_slice", ORIGIN.offset(12, 0, 11));
        station(prep, 1, CUTTING_BOARD, null, ORIGIN.offset(10, 0, 11));
        var steam = cook(level, "steam", 7, 3, "kaleidoscope_chinesefood:raw_bamboo_steamed_egg");
        station(steam, 0, STEAMER, "kaleidoscope_chinesefood:steamer/bamboo_steamed_egg", ORIGIN.offset(7, 0, 2));
        var tray = cook(level, "tray", 4, 7, K + "fresh_tea_leaves");
        station(tray, 0, TRAY, K + "bamboo_tray/drying/fresh_tea_leaves_to_dried_tea_leaves", ORIGIN.offset(3, 0, 7));
        var tea = cook(level, "tea", 7, 11, K + "dried_tea_leaves/3", "redstone", "water_bucket", K + "empty_cup/5");
        var crate = new ItemStack(item("shulker_box"));
        crate.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                new ItemStack(item(K + "dried_tea_leaves"), 5), new ItemStack(item(K + "empty_cup"), 7),
                new ItemStack(Items.DIAMOND, 2))));
        ItemsUtil.setStackInSlot(tea.getMaidInv(), 4, crate);
        ItemsUtil.setStackInSlot(tea.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        level.setBlockAndUpdate(ORIGIN.offset(7, 0, 9), Blocks.CRAFTING_TABLE.defaultBlockState());
        station(tea, 0, TEAPOT, "kaleidoscope_chinesefood:teapot/dianhong_tea", ORIGIN.offset(7, 0, 12));
        var full = cook(level, "full", 12, 13, "kaleidoscope_chinesefood:dianhong_tea_bag", "water_bucket", K + "empty_cup/13");
        station(full, 0, TEAPOT, "kaleidoscope_chinesefood:teapot/dianhong_tea", ORIGIN.offset(13, 0, 13));
        var pair = cook(level, "pair", 9, 9, F + "rice", bowl);
        station(pair, 0, COOKING_POT, F + "cooking/cooked_rice", ORIGIN.offset(8, 0, 9));
        station(pair, 1, COOKING_POT, F + "cooking/cooked_rice", ORIGIN.offset(10, 0, 9));
        var baker = cook(level, "baker", 11, 7, "wheat/3", "ubesdelight:rolling_pin_iron");
        station(baker, 0, MAT, "ubesdelight:baking_mat/bread_from_baking_mat", ORIGIN.offset(12, 0, 7));
        var jar = cook(level, "jar", 5, 5, "spider_eye/4");
        station(jar, 0, PICKLE, "kaleidoscope_chinesefood:pickle_jar/fermented_spider_eye", ORIGIN.offset(6, 0, 5));
        var juice = cook(level, "juice", 10, 5, "glow_berries/8", "bucket");
        station(juice, 0, PRESS, "kaleidoscope_tavern:pressing_tub/glow_berries_bucket", ORIGIN.offset(9, 0, 5));
        var strike = cook(level, "strike", 7, 7, "leather", "sugar", shovel, oil);
        station(strike, 0, WOK, K + "flex_pot/sticky_candy", ORIGIN.offset(8, 0, 7));
        for (int i = 1; i < 4; i++) {
            ItemsUtil.setStackInSlot(strike.getMaidBauble(), i, new ItemStack(InitItems.SCARLET_CHEF_HAT));
        }
        strike.getTaskManager().cooking().step(level, strike);
        check(strike.getTaskManager().cooking().striking(), "over limit");
        check(strike.getFavorability() == 0, "reward on strike");
        for (int i = 1; i < 4; i++) ItemsUtil.setStackInSlot(strike.getMaidBauble(), i, ItemStack.EMPTY);
    }

    private static void capacity(ServerLevel level, String step) {
        boolean fill = step.equals("packed");
        int checked = 0;
        for (var maid : level.getEntitiesOfClass(EntityMaid.class, new AABB(ORIGIN).inflate(28))) {
            String name = maid.getName().getString();
            if (!name.equals("full") && !name.equals("pair")) continue;
            var jobs = maid.getTaskManager().cooking();
            // Water and tea bag are added in quick succession. A full bag keeps serving blocked past expiry.
            check(maid.getFavorability() == 1, "wrong reward before serving " + name + " " + maid.getFavorability());
            System.out.println("COOK waiting " + name + " " + step + " favor=" + maid.getFavorability());
            if (!fill) {
                System.out.println("COOK backpack " + name + " " + jobs.status(0) + "/" + jobs.status(1));
                check("full".equals(jobs.status(0)) || "full".equals(jobs.status(1)), "no full warning " + name);
                if (name.equals("pair")) {
                    expect(maid, "bowl", 6);
                    expect(maid, F + "cooked_rice", 0);
                } else {
                    expect(maid, K + "empty_cup", 13);
                    expect(maid, "kaleidoscope_chinesefood:dianhong_tea", 0);
                    check(TEAPOT.matches(level.getBlockEntity(ORIGIN.offset(13, 0, 13))), "lost kettle");
                }
            }
            if (step.equals("hold")) {
                check(!maid.getItemManager().holdingWorkItem() && maid.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty),
                        "keeps drawing vessels without space " + name);
                checked++;
                continue;
            }
            var bag = maid.getAvailableInv(false);
            for (int i = 0; i < bag.size(); i++) {
                var stack = cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil.getStack(bag, i);
                if (fill && stack.isEmpty()) ItemsUtil.setStackInSlot(bag, i, new ItemStack(Items.COBBLESTONE, 64));
                if (!fill && stack.is(Items.COBBLESTONE)) ItemsUtil.setStackInSlot(bag, i, ItemStack.EMPTY);
            }
            checked++;
        }
        check(checked == 2, "missing packed cooks");
    }

    private static void status(ServerLevel level, boolean verify) {
        var area = new AABB(ORIGIN).inflate(28);
        var cooks = new HashMap<String, EntityMaid>();
        for (var maid : level.getEntitiesOfClass(EntityMaid.class, area)) {
            var save = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            maid.getTaskManager().cooking().save(save);
            System.out.println("COOK " + maid.getName().getString() + " " + maid.blockPosition() + " "
                    + maid.getMainHandItem() + " +" + maid.getOffhandItem() + " " + maid.getScheduleDetail() + " " + maid.getTask().getUid() + " " + save.buildResult() + " "
                    + maid.getMaidInv().copyToList().stream().filter(s -> !s.isEmpty()).toList());
            cooks.put(maid.getName().getString(), maid);
        }
        for (var block : level.getChunkAt(ORIGIN).getBlockEntities().values()) {
            System.out.println("COOK " + block.getBlockPos() + " " + block.getBlockState() + " " + switch (block) {
                case PotBlockEntity wok -> wok.getStatus() + " " + wok.getInputs() + " " + wok.getResult();
                case StockpotBlockEntity soup -> soup.getStatus() + " " + soup.getInputs() + " " + soup.getResult();
                case SteamerBlockEntity steam -> steam.getItems() + " " + Arrays.toString(steam.getCookingProgress());
                case BambooTrayBlockEntity tray -> tray.getItems().toString();
                case CookingPotBlockEntity pot -> pot.getMeal() + " " + pot.getInventory().getStackInSlot(0);
                default -> "";
            });
        }
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, area)) {
            System.out.println("COOK drop " + drop.blockPosition() + " " + drop.getItem());
        }
        if (!verify) return;
        check(cooks.size() == 13, "missing cooks");
        cooks.forEach((name, maid) -> {
            int points = maid.getFavorability();
            System.out.println("COOK rewards " + name + " favor=" + points);
            check(points > 0, "missing work reward for " + name);
        });
        check(cooks.get("pair").getFavorability() == 2, "rice should award once for adding and once for serving");
        check(cooks.get("full").getFavorability() == 2, "expected one roll for preparation and one for twelve cups");
        expect(cooks.get("multi"), "cooked_cod", 1);
        expect(cooks.get("multi"), K + "cooked_rice", 1);
        expect(cooks.get("multi"), "bucket", 1);
        expect(cooks.get("multi"), K + "stockpot_lid", 1);
        expect(cooks.get("auto"), F + "cooked_rice", 1);
        expect(cooks.get("full"), "kaleidoscope_chinesefood:dianhong_tea", 12);
        expect(cooks.get("full"), K + "empty_cup", 1);
        expect(cooks.get("pair"), F + "cooked_rice", 1);
        expect(cooks.get("pair"), "bowl", 5);
        expect(cooks.get("cut"), K + "sashimi", 2);
        expect(cooks.get("cut"), F + "cooked_cod_slice", 2);
        expect(cooks.get("prep"), F + "cooked_cod_slice", 1);
        expect(cooks.get("strike"), K + "sticky_candy", 1);
        expect(cooks.get("baker"), "wheat", 0);
        check(cooks.get("baker").getMaidInv().copyToList().stream().anyMatch(s -> s.is(Items.BREAD)), "no bread");
        expect(cooks.get("jar"), "fermented_spider_eye", 4);
        expect(cooks.get("juice"), "kaleidoscope_tavern:glow_berries_bucket", 1);
        expect(cooks.get("juice"), "glow_berries", 0);
        expect(cooks.get("steam"), "kaleidoscope_chinesefood:bamboo_steamed_egg", 1);
        expect(cooks.get("tray"), K + "dried_tea_leaves", 1);
        expect(cooks.get("tea"), "kaleidoscope_chinesefood:dianhong_tea", 12);
        expect(cooks.get("tea"), "bucket", 1);
        expect(cooks.get("tea"), "redstone", 0);
        expect(cooks.get("tea"), K + "dried_tea_leaves", 0);
        expect(cooks.get("tea"), K + "empty_cup", 0);
        var stored = cooks.get("tea").getMaidInv().copyToList().stream().filter(s -> s.is(Items.SHULKER_BOX))
                .findFirst().orElseThrow().get(DataComponents.CONTAINER).allItemsCopyStream().filter(s -> !s.isEmpty()).toList();
        check(stored.stream().filter(s -> s.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum() == 2
                && stored.stream().anyMatch(s -> s.is(item("kaleidoscope_chinesefood:dianhong_tea"))), "pantry " + stored);
        check(TEAPOT.matches(level.getBlockEntity(ORIGIN.offset(7, 0, 12))), "returned teapot");
    }

    private static void expect(EntityMaid maid, String id, int n) {
        var stock = new ArrayList<>(maid.getMaidInv().copyToList());
        InventoryAstrolabe.preview(maid, stock);
        int count = stock.stream().filter(s -> s.is(item(id))).mapToInt(ItemStack::getCount).sum();
        check(count == n, maid.getName().getString() + " expected " + id + " x" + n + " got " + count);
    }
}
