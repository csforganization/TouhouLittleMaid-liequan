package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.task.IFarmTask;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagItem;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.*;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.AABB;

import java.util.*;

public final class FieldToolProbe implements DedicatedServerModInitializer {
    private static final List<Worker> crew = new ArrayList<>();
    private static int chunks;
    private static final String TAVERN = "kaleidoscope_tavern:";
    private static final List<String> GRAPES = List.of("grape", "gold_grape", "ice_grape");

    private static final class Worker extends EntityMaid {
        private final List<Item> used = new ArrayList<>();
        private final List<Long> when = new ArrayList<>();
        private final List<InteractionHand> arms = new ArrayList<>();
        private long heldBean = -1;
        private int melonDrops;
        private int melonMeals;
        private int stagedTicks;
        private int lane;
        private boolean stagedTool;
        private boolean missedHand;
        private int occupied;
        private boolean replacementSafe;

        @Override
        public void tick() {
            super.tick();
            if (getItemManager().holdingWorkItem()) {
                var hand = equippedMainHand();
                if (hand.is(Items.IRON_AXE) || hand.is(Items.IRON_SHOVEL) || hand.is(Items.SHEARS)) {
                    stagedTool = true;
                    missedHand |= hand != getMainHandItem() || !getOffhandItem().is(Items.SHIELD)
                            || getTaskInv().copyToList().stream().noneMatch(s -> s.is(Items.CLOCK));
                    stagedTicks++;
                }
            }
            if (lane != 4 || !used.isEmpty()) return;
            var pos = target(lane);
            if (stagedTicks == 2 && occupied == 0) {
                occupied = tickCount;
                level().setBlockAndUpdate(pos, Blocks.GOLD_BLOCK.defaultBlockState());
            } else if (occupied > 0 && tickCount == occupied + 25) {
                replacementSafe = level().getBlockState(pos).is(Blocks.GOLD_BLOCK) && equippedMainHand().is(Items.CLOCK)
                        && !getItemManager().holdingWorkItem() && getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty)
                        && inventory().stream().anyMatch(s -> s.is(Items.IRON_AXE) && s.getDamageValue() == s.getMaxDamage() - 1);
                System.out.println("TLM_PROBE replacement retained=" + replacementSafe + " with last axe use intact");
                level().setBlockAndUpdate(pos, Blocks.MELON.defaultBlockState());
                level().setBlockAndUpdate(pos.east(), Blocks.ATTACHED_MELON_STEM.defaultBlockState()
                        .setValue(AttachedStemBlock.FACING, Direction.WEST));
            }
        }

        @Override
        public void startUsingItem(InteractionHand hand) {
            if (getItemInHand(hand).is(Items.MELON_SLICE)) melonMeals++;
            super.startUsingItem(hand);
        }

        @Override
        public void dropResourcesToMaidInv(net.minecraft.world.level.block.state.BlockState state,
                                           net.minecraft.world.level.Level level, BlockPos pos,
                                           net.minecraft.world.level.block.entity.BlockEntity entity, ItemStack tool) {
            getItemManager().dropResourcesToMaidInv(state, level, pos, entity, tool);
            if (state.is(Blocks.MELON)) melonDrops = count(inventory(), Items.MELON_SLICE);
        }

        @Override
        public boolean canPlaceBlock(BlockPos pos) {
            // TaskCocoa 先放置、后消耗最后一颗豆。结算后挥手时原栈已空。
            var hand = getMainHandItem();
            if (hand.is(Items.COCOA_BEANS) && hand.getCount() == 1 && hand == equippedMainHand()
                    && getTaskInv().copyToList().stream().anyMatch(s -> s.is(Items.CLOCK))) {
                heldBean = level().getGameTime();
            }
            return getWorldInteractionManager().canPlaceBlock(pos);
        }

        Worker(ServerLevel level) {
            super(level);
        }

        @Override
        public void swing(InteractionHand arm) {
            used.add(getItemInHand(arm).getItem());
            when.add(level().getGameTime());
            arms.add(arm);
            super.swing(arm);
        }

        List<ItemStack> inventory() {
            var items = new ArrayList<>(getMaidInv().copyToList());
            InventoryAstrolabe.preview(this, items);
            items.add(equippedMainHand());
            items.add(getOffhandItem());
            items.removeIf(ItemStack::isEmpty);
            return items;
        }
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static BlockPos target(int n) {
        return new BlockPos(8 + 16 * (n % 4), 80, 8 + 16 * (n / 4));
    }

    private static Block block(String path) {
        return BuiltInRegistries.BLOCK.getOptional(Identifier.parse(TAVERN + path)).orElseThrow();
    }

    private static void ripe(ServerLevel level, BlockPos pos, Block block) {
        var age = (IntegerProperty) block.getStateDefinition().getProperty("age");
        var state = block.defaultBlockState().setValue(age, age.getPossibleValues().getLast());
        level.setBlockAndUpdate(pos, state);
        check(level.getBlockState(pos) == state && state.canSurvive(level, pos), "unsupported " + pos + " " + state);
    }

    private static void singleCrop(ServerLevel level, boolean rice) {
        var pos = target(15);
        var worker = new Worker(level);
        worker.snapTo(pos.getX() - .5, 80, pos.getZ() + .5, -90, 0);
        worker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CLOCK));
        worker.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        var farm = new TaskNormalFarm();
        worker.setOwnerReference(EntityReference.of(new UUID(0, 175)));
        worker.setSchedule(MaidSchedule.ALL);
        worker.getSchedulePos().changeHomeMode(worker, true);
        worker.setTask(farm);
        worker.setHomeTo(pos, 4);
        var block = rice ? BuiltInRegistries.BLOCK.getOptional(Identifier.parse("kaleidoscope_cookery:rice_crop")).orElseThrow()
                : Blocks.NETHER_WART;
        level.setBlockAndUpdate(pos.below(), (rice ? Blocks.FARMLAND : Blocks.SOUL_SAND).defaultBlockState());
        var age = (IntegerProperty) block.getStateDefinition().getProperty("age");
        var ripe = block.defaultBlockState().setValue(age, age.getPossibleValues().getLast());
        if (rice) ripe = ripe.setValue(BlockStateProperties.WATERLOGGED, true);
        level.setBlockAndUpdate(pos, ripe);
        check(farm.canHarvest(worker, pos, ripe), "ripe " + ripe);
        farm.harvest(worker, pos, ripe);
        var after = level.getBlockState(pos);
        check(after.is(block) && after.getValue(age).equals(age.getPossibleValues().getFirst())
                && (!rice || after.getValue(BlockStateProperties.WATERLOGGED)), "regrowth " + after);
        check(worker.used.equals(List.of(Items.AIR)) && worker.getMainHandItem().is(Items.CLOCK)
                && worker.getOffhandItem().is(Items.SHIELD), "empty hand for " + block + ": " + worker.used);
        var count = worker.inventory().stream().mapToInt(ItemStack::getCount).sum();
        farm.harvest(worker, pos, ripe);
        check(worker.used.size() == 1 && worker.inventory().stream().mapToInt(ItemStack::getCount).sum() == count,
                "stale harvest for " + block);
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        System.out.println("TLM_PROBE PASS manual special harvest " + block + " hand=" + worker.used + " " + after);
    }

    private static void setup(ServerLevel level, int n) {
        var pos = target(n);
        var worker = new Worker(level);
        worker.lane = n;
        worker.snapTo(pos.getX() - 1.5, 80, pos.getZ() + .5, -90, 0);
        worker.setInvulnerable(true);
        worker.setOwnerReference(EntityReference.of(new UUID(0, 175)));
        worker.setSchedule(MaidSchedule.ALL);
        worker.getSchedulePos().changeHomeMode(worker, true);
        worker.setPickup(false);
        worker.setHomeTo(pos, 4);
        worker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CLOCK));
        worker.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));

        IFarmTask task;
        switch (n) {
            case 0, 1, 2, 3 -> {
                task = new TaskSnow();
                level.setBlockAndUpdate(pos, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3));
            }
            case 4, 5, 10 -> {
                task = new TaskMelon();
                level.setBlockAndUpdate(pos.east().below(), Blocks.FARMLAND.defaultBlockState());
                level.setBlockAndUpdate(pos, Blocks.MELON.defaultBlockState());
                level.setBlockAndUpdate(pos.east(), Blocks.ATTACHED_MELON_STEM.defaultBlockState()
                        .setValue(AttachedStemBlock.FACING, Direction.WEST));
            }
            case 6 -> {
                task = new TaskSugarCane();
                level.setBlockAndUpdate(pos.below(2), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(pos.below(), Blocks.SAND.defaultBlockState());
                level.setBlockAndUpdate(pos.below().east().below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(pos.below().east(), Blocks.WATER.defaultBlockState());
                level.setBlockAndUpdate(pos, Blocks.SUGAR_CANE.defaultBlockState());
                level.setBlockAndUpdate(pos.above(), Blocks.SUGAR_CANE.defaultBlockState());
                check(level.getBlockState(pos).canSurvive(level, pos) && level.getBlockState(pos.above()).canSurvive(level, pos.above()),
                        "initial sugar cane");
            }
            case 7 -> {
                task = new TaskGrass();
                level.setBlockAndUpdate(pos.below(), Blocks.GRASS_BLOCK.defaultBlockState());
                level.setBlockAndUpdate(pos, Blocks.SHORT_GRASS.defaultBlockState());
            }
            case 8 -> {
                task = new TaskCocoa();
                var log = pos.east();
                level.setBlockAndUpdate(log, Blocks.JUNGLE_LOG.defaultBlockState());
                for (var face : Direction.Plane.HORIZONTAL) {
                    if (face != Direction.WEST) level.setBlockAndUpdate(log.relative(face), Blocks.STONE.defaultBlockState());
                }
                level.setBlockAndUpdate(pos, Blocks.COCOA.defaultBlockState()
                        .setValue(CocoaBlock.FACING, Direction.EAST).setValue(CocoaBlock.AGE, 2));
            }
            case 9 -> {
                task = new TaskNormalFarm();
                level.setBlockAndUpdate(pos.below(), Blocks.FARMLAND.defaultBlockState());
                level.setBlockAndUpdate(pos, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7));
            }
            case 11, 12, 13 -> {
                task = new TaskNormalFarm();
                ripe(level, pos.above(), block("grapevine_trellis"));
                ripe(level, pos, block(GRAPES.get(n - 11) + "_crop"));
            }
            case 14 -> {
                task = new TaskNormalFarm();
                check(new ItemStack(Items.APPLE).is(TagItem.MAID_FARM_PRODUCTS), "missing farm product tag");
                ItemsUtil.setStackInSlot(worker.getMaidInv(), 0, new ItemStack(Items.APPLE, 4));
            }
            default -> throw new AssertionError();
        }
        worker.setTask(task);
        var item = switch (n) {
            case 1, 2, 3 -> Items.IRON_SHOVEL;
            case 4, 5, 8 -> Items.IRON_AXE;
            case 7, 11, 12, 13 -> Items.SHEARS;
            case 10 -> Items.IRON_PICKAXE;
            default -> Items.AIR;
        };
        var tool = new ItemStack(item);
        if (n == 2 || n == 4 || n == 10) {
            tool.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.SILK_TOUCH), 1);
        }
        if (n == 3 || n == 4) tool.setDamageValue(tool.getMaxDamage() - 1);
        if (n == 1 || n == 5 || n == 10 || n == 12) {
            worker.setItemInHand(InteractionHand.OFF_HAND, tool);
        } else if (n == 2 || n == 4 || n == 8 || n == 13) {
            var box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(tool)));
            ItemsUtil.setStackInSlot(worker.getMaidInv(), 0, box);
            ItemsUtil.setStackInSlot(worker.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        } else if (!tool.isEmpty()) {
            ItemsUtil.setStackInSlot(worker.getMaidInv(), 0, tool);
        }
        check(level.addFreshEntity(worker), "worker " + n);
        worker.getRandom().setSeed(1750 + n);
        crew.add(worker);
    }

    private static int count(List<ItemStack> items, Item item) {
        return items.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static void inspect(ServerLevel level) {
        var failed = new ArrayList<Integer>();
        for (int n = 0; n < crew.size(); n++) {
            var worker = crew.get(n);
            var state = level.getBlockState(target(n));
            var items = worker.inventory();
            System.out.println("TLM_PROBE field " + n + " " + state + " items=" + items + " arm=" + worker.arms
                    + " prep=" + worker.stagedTicks + " atSwing=" + worker.used + " times=" + worker.when + " heldBean=" + worker.heldBean);
            boolean off = n == 1 || n == 5 || n == 10 || n == 12;
            boolean intact = worker.getMainHandItem() == worker.equippedMainHand() && worker.getMainHandItem().is(Items.CLOCK)
                    && count(items, Items.CLOCK) == 1 && (off || worker.getOffhandItem().is(Items.SHIELD));
            if (n == 14) {
                check(intact && count(items, Items.APPLE) == 4 && worker.used.isEmpty(), "protected apples");
                continue;
            }
            Item tool = switch (n) {
                case 1, 2, 3 -> Items.IRON_SHOVEL;
                case 4, 5, 8 -> Items.IRON_AXE;
                case 7, 11, 12, 13 -> Items.SHEARS;
                case 10 -> Items.IRON_PICKAXE;
                default -> Items.AIR;
            };
            boolean actions = worker.used.equals(n == 8 ? List.of(tool, Items.AIR) : List.of(tool))
                    && worker.arms.getFirst() == (off ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND)
                    && (n != 8 || worker.heldBean == worker.when.getLast() && worker.arms.getLast() == InteractionHand.MAIN_HAND);
            boolean wear = n == 3 || n == 4 ? count(items, tool) == 0 : tool == Items.AIR || count(items, tool) == 1
                    && items.stream().anyMatch(stack -> stack.is(tool) && stack.getDamageValue() == 1);
            if (n == 5) {
                System.out.println("TLM_PROBE melon dropped=" + worker.melonDrops + " consumed=" + worker.melonMeals
                        + " stored=" + count(items, Items.MELON_SLICE));
            }
            boolean drops = switch (n) {
                case 0 -> state.isAir() && count(items, Items.SNOWBALL) == 0;
                case 1, 3 -> state.isAir() && count(items, Items.SNOWBALL) == 3;
                case 2 -> state.isAir() && count(items, Items.SNOW) == 3;
                case 4, 10 -> (n != 4 || worker.replacementSafe) && state.isAir() && count(items, Items.MELON) == 1 && count(items, Items.MELON_SLICE) == 0;
                case 5 -> state.isAir() && worker.melonDrops >= 3 && worker.melonDrops <= 7
                        && count(items, Items.MELON_SLICE) == worker.melonDrops && worker.melonMeals == 0;
                case 6 -> state.is(Blocks.SUGAR_CANE) && level.getBlockState(target(n).above()).isAir() && count(items, Items.SUGAR_CANE) == 1;
                case 7 -> state.isAir() && count(items, Items.SHORT_GRASS) == 1;
                case 8 -> state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0 && count(items, Items.COCOA_BEANS) == 2
                        && worker.when.size() == 2 && worker.when.get(1) - worker.when.getFirst() >= 6;
                case 9 -> state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0 && count(items, Items.WHEAT) == 1;
                case 11, 12, 13 -> state.isAir() && level.getBlockState(target(n).above()).is(block("grapevine_trellis"))
                        && count(items, BuiltInRegistries.ITEM.getOptional(Identifier.parse(TAVERN + GRAPES.get(n - 11))).orElseThrow()) > 0;
                default -> false;
            };
            boolean borrow = n == 2 || n == 3 || n == 4 || n == 7 || n == 8 || n == 11 || n == 13;
            if (!intact || !actions || !wear || !drops || worker.missedHand || borrow != worker.stagedTool
                    || borrow && worker.stagedTicks < 4) {
                failed.add(n);
                System.out.println("TLM_PROBE field failed " + n + " equipment=" + intact + " actions=" + actions
                        + " wear=" + wear + " drops=" + drops);
            }
        }
        check(failed.isEmpty(), "field " + failed);
        check(level.getEntitiesOfClass(ItemEntity.class, new AABB(0, 77, 0, 64, 86, 64)).isEmpty(), "unexpected drop");
        check(chunks == level.getChunkSource().getLoadedChunksCount(), "loaded chunks");
    }

    @Override
    public void onInitializeServer() {
        for (var stage : List.of("start", "check", "vines", "untag")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_field_tools_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            if (stage.equals("start") || stage.equals("vines")) {
                                chunks = level.getChunkSource().getLoadedChunksCount();
                                singleCrop(level, false);
                                if (stage.equals("vines")) singleCrop(level, true);
                                int size = stage.equals("vines") ? 15 : 11;
                                for (int i = 0; i < size; i++) setup(level, i);
                            } else if (stage.equals("untag")) {
                                var stock = crew.get(14).inventory();
                                check(!new ItemStack(Items.APPLE).is(TagItem.MAID_FARM_PRODUCTS)
                                        && count(stock, Items.APPLE) == 3 && count(stock, Items.CLOCK) == 1
                                        && count(stock, Items.SHIELD) == 1, "expected one meal after reload " + stock);
                            } else {
                                inspect(level);
                            }
                            System.out.println("TLM_PROBE PASS field " + stage);
                        } catch (Throwable issue) {
                            issue.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + issue);
                        }
                        return 1;
                    })));
        }
    }
}
