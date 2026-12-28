package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidConstants;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/** Only supply the hat and materials. The maid's normal brain runs every kitchen interaction. */
public final class CookingHandProbe implements DedicatedServerModInitializer {
    private static final String K = "kaleidoscope_cookery:";
    private static final BlockPos STATION = new BlockPos(9, 80, 8);
    private EntityMaid maid;
    private boolean cutting;

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static Item item(String name) {
        return BuiltInRegistries.ITEM.getOptional(Identifier.parse(name)).orElseThrow();
    }

    private void start(ServerLevel level, boolean board, boolean nativeModel) {
        if (maid != null) maid.discard();
        cutting = board;
        var kind = board ? Kitchen.Kind.BOARD : Kitchen.Kind.WOK;
        level.setBlockAndUpdate(STATION.below(), (board ? Blocks.SPRUCE_PLANKS : Blocks.MAGMA_BLOCK).defaultBlockState());
        level.setBlockAndUpdate(STATION, BuiltInRegistries.BLOCK.getValue(kind.block).defaultBlockState());
        var recipe = Cookbook.get(level).find(Identifier.parse(K + (board ? "chopping_board/sashimi" : "pot/cooked_cod")));
        check(recipe != null && recipe.kind() == kind && kind.matches(level.getBlockEntity(STATION)), "kitchen");
        var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
        ItemChefHat.select(hat, recipe.id());
        ItemChefHat.bind(hat, level, STATION);
        maid = new EntityMaid(level);
        // The first pair alone has a public Showcase look. A fresh UUID also isolates work and render caches.
        maid.setUUID(new java.util.UUID(0, (nativeModel ? 17963 : 17961) + (board ? 0 : 1)));
        maid.snapTo(8.5, 80, 8.5, -90, 0);
        maid.setYHeadRot(-90);
        maid.setYBodyRot(-90);
        maid.setOwnerReference(EntityReference.of(level.getServer().getPlayerList().getPlayerByName("TlmTest").getUUID()));
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setNoAi(true);
        maid.setTask(new TaskCooking());
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, hat);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        var box = new ItemStack(item("blue_shulker_box"));
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                new ItemStack(board ? Items.TROPICAL_FISH : item(K + "oil")),
                new ItemStack(item(K + (board ? "iron_kitchen_knife" : "kitchen_shovel"))),
                new ItemStack(Items.DIAMOND, 3))));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
        if (!board) {
            var bag = new ItemStack(Items.BUNDLE);
            var content = new BundleContents.Mutable(BundleContents.EMPTY);
            check(content.tryInsert(new ItemStack(Items.COD)) == 1, "could not pack fish");
            bag.set(DataComponents.BUNDLE_CONTENTS, content.toImmutable());
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, bag);
            maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        }
        check(level.addFreshEntity(maid), "spawn");
        // Long enough for the client to see a distinct preparation, use and recovery phase.
        ServerConfig.COOKING_ACTION_INTERVAL.set(10);
        ServerConfig.COOKING_ACTION_RANDOM.set(0);
    }

    private static int count(List<ItemStack> stock, String name) {
        return stock.stream().filter(s -> s.is(item(name))).mapToInt(ItemStack::getCount).sum();
    }

    private void status(ServerLevel level, boolean verify) {
        var held = maid.getMainHandItem();
        check(maid.isAlive() && held == maid.equippedMainHand(), "model hand != actual equipment");
        var stock = new ArrayList<>(maid.getMaidInv().copyToList());
        stock.add(held);
        stock.add(maid.getOffhandItem());
        stock.addAll(maid.getTaskInv().copyToList());
        InventoryAstrolabe.preview(maid, stock);
        String tool = K + (cutting ? "iron_kitchen_knife" : "kitchen_shovel");
        int inputs = count(stock, cutting ? "tropical_fish" : "cod");
        int oil = count(stock, K + "oil");
        int output = count(stock, cutting ? K + "sashimi" : "cooked_cod");
        int damage = stock.stream().filter(s -> s.is(item(tool))).mapToInt(ItemStack::getDamageValue).sum();
        System.out.println("TLM_HAND state " + maid.getTaskManager().cooking().status(0) + " " + maid.tickCount
                + " " + inputs + " " + oil + " " + output + " " + damage);
        check(count(stock, "iron_sword") == (cutting ? 0 : 1) && count(stock, tool) == 1, "tool was lost or multiplied " + stock);
        if (!verify) return;
        check((cutting ? held.isEmpty() : held.is(Items.IRON_SWORD) && held.getDamageValue() == 0)
                && maid.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty), "changed equipment");
        check(inputs == 0 && oil == 0 && output == (cutting ? 2 : 1), "production " + stock);
        check(count(stock, "diamond") == 3 && count(stock, tool) == 1 && count(stock, "blue_shulker_box") == 1
                && count(stock, "bundle") == (cutting ? 0 : 1), "inventory " + stock);
        check(level.getEntitiesOfClass(ItemEntity.class, new AABB(STATION).inflate(5)).isEmpty(), "unexpected drops");
    }

    private void liquid(ServerLevel level, String step) {
        if (step.equals("soup")) {
            level.setBlockAndUpdate(STATION, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(STATION.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
            var dish = Cookbook.get(level).find(Identifier.parse(K + "stockpot/rice_1"));
            level.setBlockAndUpdate(STATION, BuiltInRegistries.BLOCK.getValue(dish.kind().block).defaultBlockState());
            var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
            ItemChefHat.select(hat, dish);
            ItemChefHat.bind(hat, level, STATION);
            maid.snapTo(8.5, 80, 8.5, -90, 0);
            maid.getNavigation().stop();
            maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, hat);
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 2, new ItemStack(InitItems.IBUKI_GOURD));
            var automation = maid.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK);
            automation.enabled = true;
            automation.reserve = 1;
            ServerConfig.TANK_INTERVAL.set(1);
            var tank = maid.getBackpackManager().getTankData();
            tank.loadFluidTag(TankBackpackData.fluidTag(level.registryAccess(), FluidVariant.of(Fluids.WATER), FluidConstants.BUCKET));
            check(tank.getDataAccess().get(0) == 1000, "water setup");
            int slot = 5;
            for (var id : List.of("bucket", K + "rice", K + "stockpot_lid", "bowl")) {
                check(maid.getMaidInv().getAmountAsInt(slot) == 0, "rice slot occupied");
                ItemsUtil.setStackInSlot(maid.getMaidInv(), slot++, new ItemStack(item(id)));
            }
            maid.setTask(new TaskCooking());
            maid.setNoAi(true);
            return;
        }
        var tank = maid.getBackpackManager().getTankData();
        var hand = maid.equippedMainHand();
        var stock = new ArrayList<>(maid.getMaidInv().copyToList());
        stock.add(hand);
        stock.add(maid.getOffhandItem());
        stock.addAll(maid.getTaskInv().copyToList());
        InventoryAstrolabe.preview(maid, stock);
        check(count(stock, "diamond") == 3 && count(stock, "iron_sword") == 1 && hand == maid.getMainHandItem(), "equipment");
        if (step.equals("filtered") || step.equals("cleared") || step.equals("disabled")) {
            var rule = maid.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK);
            boolean enabled = !step.equals("disabled");
            check(rule.enabled == enabled && rule.reserve == 1 && rule.filter.equals(step.equals("filtered")
                    ? java.util.Set.of("minecraft:lava_bucket") : java.util.Set.of()), "unexpected filter " + rule.filter);
            check(tank.getDataAccess().get(0) == 1000 && count(stock, "bucket") == 1, "unexpected draw in dialog");
            return;
        }
        if (step.equals("deny") || step.equals("allow")) {
            var filter = maid.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK).filter;
            check(tank.getDataAccess().get(0) == 1000 && count(stock, "bucket") == 1 && count(stock, "water_bucket") == 0,
                    "preview changed inventory");
            if (step.equals("deny")) filter.add("minecraft:lava_bucket");
            else filter.clear();
            return;
        }
        if (step.equals("drawing")) {
            int mb = tank.getDataAccess().get(0);
            System.out.println("TLM_HAND water " + BuiltInRegistries.ITEM.getKey(hand.getItem()).getPath() + " " + mb);
            return;
        }
        check(hand.is(Items.IRON_SWORD) && !maid.getItemManager().holdingWorkItem() && tank.getDataAccess().get(0) == 0
                && count(stock, "water_bucket") == 0 && count(stock, K + "stockpot_lid") == 1
                && maid.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty), "hand or tank after drawing " + stock);
        if (step.equals("removed") || step.equals("refill")) {
            var player = level.getServer().getPlayerList().getPlayerByName("TlmTest");
            check(player.getInventory().getItem(7).is(Items.WATER_BUCKET) && count(stock, "bucket") == 0
                    && count(stock, K + "rice") == 1 && count(stock, "bowl") == 1, "duplicated after withdrawal");
            if (step.equals("refill")) {
                check(maid.getMaidInv().getAmountAsInt(5) == 0, "old bucket slot occupied");
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 5, player.getInventory().removeItem(7, 1));
            }
        } else {
            check(count(stock, "bucket") == 1 && count(stock, K + "cooked_rice") == 1 && count(stock, K + "rice") == 0,
                    "rice not served " + stock);
        }
    }

    private void sow(ServerLevel level, String step) {
        var player = level.getServer().getPlayerList().getPlayerByName("TlmTest");
        var seed = player.getInventory().getItem(7);
        var hand = maid.equippedMainHand();
        var stock = new ArrayList<>(maid.getMaidInv().copyToList());
        stock.add(hand);
        stock.add(maid.getOffhandItem());
        stock.addAll(maid.getTaskInv().copyToList());
        InventoryAstrolabe.preview(maid, stock);
        check(count(stock, "diamond") == 3 && count(stock, "iron_sword") == 1 && hand == maid.getMainHandItem(), "equipment");
        if (step.equals("plot")) {
            level.setBlockAndUpdate(STATION, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(STATION.below(), Blocks.FARMLAND.defaultBlockState()
                    .setValue(BlockStateProperties.MOISTURE, 7));
            maid.snapTo(8.5, 80, 8.5, -90, 0);
            maid.getNavigation().stop();
            maid.setHomeTo(STATION, 4);
            maid.setTask(new TaskNormalFarm());
        } else if (step.equals("sowing")) {
            check(count(stock, "wheat_seeds") == 1 && level.isEmptyBlock(STATION), "planted before picking up seed");
            System.out.println("TLM_HAND crop " + BuiltInRegistries.ITEM.getKey(hand.getItem()).getPath());
            return;
        } else {
            check(seed.is(Items.WHEAT_SEEDS) && seed.getCount() == 1 && hand.is(Items.IRON_SWORD)
                    && !maid.getItemManager().holdingWorkItem() && count(stock, "wheat_seeds") == 0
                    && maid.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty),
                    "seed state " + stock.stream().filter(s -> !s.isEmpty()).toList() + " at " + maid.blockPosition()
                            + " soil=" + level.getBlockState(STATION.below()) + " crop=" + level.getBlockState(STATION));
            if (step.equals("planted")) {
                check(level.getBlockState(STATION).is(Blocks.WHEAT), "replenished seed not planted");
                return;
            }
            check(level.isEmptyBlock(STATION), "planted missing seed");
        }
        check(maid.getMaidInv().getAmountAsInt(5) == 0, "seed slot occupied");
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 5, new ItemStack(Items.WHEAT_SEEDS));
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String step : List.of("board", "wok", "native_board", "native_wok", "work", "status", "check",
                    "withdraw", "return", "pause", "plot", "sowing", "reseed", "planted",
                    "soup", "drawing", "removed", "refill", "rice", "deny", "allow", "filtered", "cleared", "disabled")) {
                dispatcher.register(Commands.literal("tlm_hand_" + step).requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    try {
                        switch (step) {
                            case "board", "wok", "native_board", "native_wok" ->
                                    start(level, step.endsWith("board"), step.startsWith("native_"));
                            case "work" -> maid.setNoAi(false);
                            case "soup", "drawing", "removed", "refill", "rice", "deny", "allow", "filtered", "cleared", "disabled" -> liquid(level, step);
                            case "plot", "sowing", "reseed", "planted" -> sow(level, step);
                            case "withdraw" -> {
                                var owner = level.getServer().getPlayerList().getPlayerByName("TlmTest");
                                check(owner.getInventory().getItem(7).is(Items.TROPICAL_FISH) && maid.equippedMainHand().isEmpty(),
                                        "fish was not removed from main hand");
                            }
                            case "return" -> {
                                var owner = level.getServer().getPlayerList().getPlayerByName("TlmTest");
                                check(owner.getInventory().getItem(7).isEmpty() && maid.equippedMainHand().is(Items.TROPICAL_FISH),
                                        "fish was not returned to main hand");
                                // Coming back after restocking may require a complete half-turn.
                                float away = (float) Math.toDegrees(Math.atan2(STATION.getZ() + 0.5 - maid.getZ(),
                                        STATION.getX() + 0.5 - maid.getX())) + 90;
                                maid.setYRot(away);
                                maid.setYHeadRot(away);
                                maid.setYBodyRot(away);
                                System.out.println("TLM_HAND back to station yaw=" + away);
                            }
                            case "pause" -> maid.setTask(TaskManager.getIdleTask());
                            default -> status(level, step.equals("check"));
                        }
                        System.out.println("TLM_HAND PASS " + step);
                        return 1;
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_HAND FAIL " + step + " " + error);
                        return 0;
                    }
                }));
            }
        });
    }
}
