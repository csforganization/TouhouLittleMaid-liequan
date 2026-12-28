package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFarmMoveTask;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.entity.task.*;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.FieldCrops;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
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

import java.util.*;


public final class FarmWorkProbe implements DedicatedServerModInitializer {
    private static final String F = "farmersdelight:", K = "kaleidoscope_cookery:", T = "kaleidoscope_tavern:";
    private static final String H = "orients_hotpot_chronicles:", O = "kaleidoscope_orchard:", E = "kaleidoscope_end:";
    private static final TaskNormalFarm FARM = new TaskNormalFarm();
    private static final AABB AREA = new AABB(0, 76, 0, 96, 90, 96);
    private static final String[] SEEDS = {H + "garlic", O + "strawberry_seeds", E + "ender_mint", F + "onion",
            K + "rice", F + "rice", T + "grapevine", "ubesdelight:lemongrass_seeds", O + "pineapple_sapling",
            "minecraft:wheat_seeds", "minecraft:nether_wart", K + "tea_seed", K + "chili_seed"};

    @Override
    public void onInitializeServer() {
        for (var mode : List.of("setup", "grow", "verify", "spores", "colonies", "cuts", "filter", "restore", "persist",
                "routes", "barrier", "open")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_field_" + mode).requires(source -> source.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            switch (mode) {
                                case "setup" -> setup(level);
                                case "grow", "verify" -> inspect(level, mode.equals("verify"));
                                case "spores" -> mushrooms(level);
                                case "routes" -> routes(level);
                                case "barrier", "open" -> routeCheck(level, mode.equals("open"));
                                case "colonies" -> growColonies(level);
                                case "cuts" -> checkCuts(level);
                                case "filter", "restore", "persist" -> filters(level, mode);
                            }
                            System.out.println("TLM_PROBE PASS field " + mode);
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

    private static EntityMaid farmer(ServerLevel level, String name, int x, int z, ItemStack... boxes) {
        var maid = new EntityMaid(level);
        maid.snapTo(x + 0.5, 80, z + 0.5, 0, 0);
        maid.setCustomName(Component.literal(name));
        maid.setOwnerReference(EntityReference.of(new UUID(0, 7272)));
        maid.setInvulnerable(true);
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(FARM);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 3, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        int i = 0;
        for (var box : boxes) ItemsUtil.setStackInSlot(maid.getMaidInv(), i++, box);
        // No room for a temporary stack, including the two hands. Nothing may consume the fillers.
        while (i < maid.getAvailableBackpackInv().size()) ItemsUtil.setStackInSlot(maid.getMaidInv(), i++, new ItemStack(Items.STONE, 64));
        for (var hand : InteractionHand.values()) maid.setItemInHand(hand, new ItemStack(Items.STONE, 64));
        maid.setPickup(false);
        check(level.addFreshEntity(maid), "spawn");
        return maid;
    }


    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(Identifier.parse(id)).orElseThrow();
    }

    private static BlockState ripe(BlockState state) {
        var age = (IntegerProperty) state.getBlock().getStateDefinition().getProperty("age");
        return state.setValue(age, age.getPossibleValues().getLast());
    }

    private static BlockPos start(int i) {
        return new BlockPos(8 + (i % 4) * 24, 80, 10 + (i / 4) * 24);
    }

    private static BlockPos plot(int i) {
        int y = switch (i) {
            case 4, 5 -> -1;
            case 6, 13 -> 2;
            default -> 0;
        };
        return start(i).offset(6, y, 0);
    }

    private static void catalogue(ServerLevel level, EntityMaid farmer) {
        var pos = start(0).south(3);
        for (var name : List.of("soybean", "garlic", "peanut", "greens", "zhe_er_gen", "tomato", "chili_pepper", "scallion", "cilantro")) {
            var seed = stack(H + name, 2);
            var soil = Blocks.FARMLAND.defaultBlockState();
            level.setBlockAndUpdate(pos.below(), soil);
            check(FARM.isSeed(seed) && FARM.canPlant(farmer, pos.below(), soil, seed), "unknown seed " + name);
            FARM.plant(farmer, pos.below(), soil, seed);
            check(seed.getCount() == 1 && level.getBlockState(pos).is(block(H + name + "_crop")), "plant " + name);
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
        for (var id : List.of(O + "blueberry", O + "cranberry", "newyearsdelight:mikan")) {
            var seed = stack(id, 1);
            check(FARM.isSeed(seed) && FARM.canPlant(farmer, pos.below(), level.getBlockState(pos.below()), seed), "bush " + id);
            check(!FARM.canPlant(farmer, pos.below(), Blocks.GRASS_BLOCK.defaultBlockState(), seed), "spreading " + id);
        }
        for (var id : List.of(F + "wild_rice", O + "apple_leaves", O + "fruit_tree_sapling", O + "durian_sapling")) {
            check(!FARM.isSeed(stack(id, 1)), "not a field crop " + id);
        }
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        System.out.println("TLM_PROBE planted 9 hotpot crops, bush seeds + 4 exclusions");
    }

    private static void setup(ServerLevel level) {
        for (int i = 0; i < 16; i++) {
            var home = start(i);
            var pos = plot(i);
            var seed = i < SEEDS.length ? stack(SEEDS[i], 3) : new ItemStack(i == 14 ? Items.SHEARS : Items.DIAMOND);
            var b = pack(i % 2 == 0 ? Items.SHULKER_BOX : Items.BUNDLE, seed);
            var worker = farmer(level, "field-" + i, home.getX(), home.getZ(), b, pack(Items.SHULKER_BOX));
            if (i == 0) catalogue(level, worker);
            if (i == 3 || i == 9) worker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_HOE));
            if (i == 9) ItemsUtil.setStackInSlot(worker.getMaidInv(), 2, new ItemStack(Items.CARROT, 12));
            if (i < SEEDS.length) {
                var soil = switch (i) {
                    case 2 -> Blocks.END_STONE;
                    case 10 -> Blocks.SOUL_SAND;
                    case 11 -> Blocks.DIRT;
                    default -> Blocks.FARMLAND;
                };
                if (i != 6) level.setBlockAndUpdate(pos.below(), soil.defaultBlockState());
                if (i == 4 || i == 5) level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState());
                if (i == 6) {
                    level.setBlockAndUpdate(pos.below(), Blocks.DIRT.defaultBlockState());
                    level.setBlockAndUpdate(pos, block(T + "trellis").defaultBlockState());
                    // 更近的空架下方悬空，原交互拒绝栽种；不能一直选择它。
                    level.setBlockAndUpdate(pos.west(3), block(T + "trellis").defaultBlockState());
                }
                if (i == 9) level.setBlockAndUpdate(pos, ripe(Blocks.WHEAT.defaultBlockState()));
            } else if (i == 13) {
                var tree = ripe(block(O + "apple_leaves").defaultBlockState()).setValue(BlockStateProperties.WATERLOGGED, false);
                level.setBlockAndUpdate(pos, tree);
                level.setBlockAndUpdate(pos.south(), block(O + "apple_leaves").defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, false));
                level.setBlockAndUpdate(pos.north().above(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(pos.north(), block(E + "dream_berry_head").defaultBlockState().setValue(BlockStateProperties.BERRIES, true));
                level.setBlockAndUpdate(pos.west(2).below(2).below(), Blocks.DIRT.defaultBlockState());
                level.setBlockAndUpdate(pos.west(2).below(2), ripe(block(O + "blueberry_bush").defaultBlockState()));
            } else if (i == 14) {
                level.setBlockAndUpdate(pos.below(), Blocks.MYCELIUM.defaultBlockState());
                level.setBlockAndUpdate(pos, ripe(block(F + "red_mushroom_colony").defaultBlockState()));
                level.setBlockAndUpdate(pos.south(), block(O + "cantaloupe").defaultBlockState());
            } else {
                level.setBlockAndUpdate(pos.below(), Blocks.DIRT.defaultBlockState());
                level.setBlockAndUpdate(pos.west().below(), Blocks.FARMLAND.defaultBlockState());
                level.setBlockAndUpdate(pos, block(O + "cantaloupe").defaultBlockState());
                var stem = block(O + "attached_cantaloupe_stem").defaultBlockState();
                level.setBlockAndUpdate(pos.west(), stem.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
                check(new TaskMelon().canHarvest(worker, pos, level.getBlockState(pos)), "melon task");
            }
        }
    }

    private static Item fungus(int i) {
        return i % 2 == 0 ? Items.RED_MUSHROOM : Items.BROWN_MUSHROOM;
    }

    private static Block colony(int i) {
        return block(F + (i % 2 == 0 ? "red" : "brown") + "_mushroom_colony");
    }

    private static EntityMaid grower(ServerLevel level, int i) {
        var workers = level.getEntitiesOfClass(EntityMaid.class, AREA, m -> m.getName().getString().equals("spore-" + i));
        check(workers.size() == 1, "lost farmer " + i);
        return workers.getFirst();
    }

    private static List<ItemStack> stock(EntityMaid maid) {
        var items = new ArrayList<>(maid.getMaidInv().copyToList());
        InventoryAstrolabe.preview(maid, items);
        return items;
    }

    private static BlockPos base(int i) {
        return new BlockPos(8 + i % 3 * 32, 80, 8 + i / 3 * 32);
    }

    private static BlockPos bed(int i) {
        return switch (i) {
            case 2 -> base(i).offset(12, 1, 0);
            case 5 -> base(i).offset(10, 0, 10);
            case 8 -> base(i).offset(12, 0, 5);
            default -> base(i).east(12);
        };
    }

    private static void wall(ServerLevel level, BlockPos from, BlockPos to) {
        for (var p : BlockPos.betweenClosed(from, to)) level.setBlock(p, Blocks.STONE.defaultBlockState(), 2);
    }

    private static final class Selector extends MaidFarmMoveTask {
        int searches;

        Selector() {
            super(FARM, 0.6f);
        }

        @Override
        protected MaidPathFindingBFS getOrCreateArrivalMap(ServerLevel level, EntityMaid maid) {
            searches++;
            return super.getOrCreateArrivalMap(level, maid);
        }

        private BlockPos select(ServerLevel level, EntityMaid maid) {
            start(level, maid, level.getGameTime());
            var target = maid.getBrain().getMemory(InitBrains.TARGET_POS).orElse(null);
            return target == null ? null : target.currentBlockPosition();
        }
    }

    private static void sharing(ServerLevel level) {
        var start = base(0);
        var near = start.east(9).below();
        var far = start.east(12).below();
        for (var plot : List.of(near, far)) level.setBlockAndUpdate(plot, block(F + "rich_soil").defaultBlockState());
        var a = farmer(level, "trip1", start.getX(), start.getZ(), new ItemStack(Items.RED_MUSHROOM));
        var b = farmer(level, "trip2", start.getX(), start.getZ(), new ItemStack(Items.BROWN_MUSHROOM));
        var c = farmer(level, "trip3", start.getX(), start.getZ(), new ItemStack(Items.BROWN_MUSHROOM));
        var early = new Selector();
        check(!a.onGround() && early.select(level, a) == null && early.searches == 0, "pathed before landing");
        for (var worker : List.of(a, b, c)) worker.setOnGround(true);
        check(near.equals(new Selector().select(level, a)), "first plot");
        check(far.equals(new Selector().select(level, b)), "second worker followed the first");
        var observer = new Selector();
        check(observer.select(level, c) == null && observer.searches == 0, "pathed to busy plots");
        a.discard();
        check(near.equals(new Selector().select(level, c)), "removed farmer kept the plot");
        b.discard();
        c.discard();
        for (var plot : List.of(near, far)) level.setBlockAndUpdate(plot, Blocks.STONE.defaultBlockState());
        System.out.println("TLM_PROBE distinct plots, zero searches on occupied ground, immediate reuse after removal");
    }

    private static void routes(ServerLevel level) {
        MaidConfig.MAID_WORK_RANGE.set(16);
        sharing(level);
        for (int i = 0; i < 9; i++) {
            var start = base(i);
            var target = bed(i);
            var maid = farmer(level, "spore-" + i, start.getX(), start.getZ(),
                    pack(Items.SHULKER_BOX, new ItemStack(fungus(i), 3)));
            check(maid.getHomeRadius() == 16, "radius " + maid.getHomeRadius());
            level.setBlockAndUpdate(target.below(), block(F + "rich_soil").defaultBlockState());
            level.setBlockAndUpdate(start.south(16).below(), block(F + "rich_soil").defaultBlockState());
            if (i == 1 || i == 4) wall(level, start.offset(6, 0, -4), start.offset(6, 2, 4));
            if (i == 4) wall(level, start.offset(6, 0, 4), start.offset(10, 2, 4));
            if (i == 2 || i == 8) wall(level, target.above(), target.above());
            if (i == 3 || i == 7) {
                var sealed = i == 7 ? target : start.east(5);
                level.setBlockAndUpdate(sealed.below(), block(F + "rich_soil").defaultBlockState());
                for (var side : Direction.Plane.HORIZONTAL) wall(level, sealed.relative(side), sealed.relative(side).above(2));
                wall(level, sealed.above(), sealed.above(2));
            }
            if (i == 6) wall(level, start.offset(3, 0, -5), start.offset(7, 0, 5));
            // A successful short route must have a connected endpoint in a fresh, exhaustive search.
            var graph = new MaidPathFindingBFS(maid.getNavigation().getNodeEvaluator(), level, maid);
            BlockPos found;
            try {
                var stand = new BlockPos(target.getX() - 2, start.getY(), target.getZ());
                found = graph.approach(target, 3, stand::equals);
                check(stand.equals(found), "endpoint " + i);
                check(graph.canPathReach(start.north(3)), "reused search " + i);
            } finally {
                graph.finish();
            }
            graph = new MaidPathFindingBFS(maid.getNavigation().getNodeEvaluator(), level, maid);
            try {
                check(graph.find(found::equals).isPresent(), "disconnected " + i);
                check(graph.approach(target, 3, found::equals) != null, "already reached " + i);
            } finally {
                graph.finish();
            }
        }
    }

    private static void routeCheck(ServerLevel level, boolean opened) {
        var failures = new ArrayList<String>();
        for (int i = 0; i < 9; i++) {
            var worker = grower(level, i);
            boolean blocked = i == 7 && !opened;
            var cell = level.getBlockState(bed(i));
            if (!(blocked ? cell.isAir() : cell.is(((BlockItem) fungus(i)).getBlock()))
                    || count(stock(worker), fungus(i)) != (blocked ? 3 : 2)
                    || !level.isEmptyBlock(base(i).south(16)) || i == 3 && !level.isEmptyBlock(base(i).east(5))) {
                failures.add(i + " " + cell + " left=" + count(stock(worker), fungus(i)) + " at " + worker.blockPosition());
            }
        }
        check(failures.isEmpty(), "route " + failures);
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "drops");
        if (!opened) {
            var door = bed(7).west();
            level.setBlockAndUpdate(door, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(door.above(), Blocks.AIR.defaultBlockState());
        }
    }

    private static void mushrooms(ServerLevel level) {
        for (int i = 0; i < 8; i++) {
            var home = start(i);
            var seed = new ItemStack(i < 6 ? fungus(i) : colony(i).asItem(), 3);
            boolean plain = i == 4 || i == 5;
            var tool = new ItemStack(i % 2 == 0 ? Items.SHEARS : item(F + "flint_knife"));
            var maid = farmer(level, "spore-" + i, home.getX(), home.getZ(),
                    plain ? seed : pack(i % 2 == 0 ? Items.SHULKER_BOX : Items.BUNDLE, seed),
                    plain ? ItemStack.EMPTY : pack(Items.SHULKER_BOX, i < 4 ? tool : ItemStack.EMPTY));
            if (plain) ItemsUtil.setStackInSlot(maid.getMaidBauble(), 3, ItemStack.EMPTY);
            var pos = home.east(5);
            level.setBlockAndUpdate(pos.below(), block(F + "rich_soil").defaultBlockState());
            if (i == 2 || i == 3) level.setBlockAndUpdate(pos.above(), Blocks.STONE.defaultBlockState());
            // These closer sites allow light-independent survival but have no colony crop cycle.
            level.setBlockAndUpdate(home.east().below(), Blocks.MYCELIUM.defaultBlockState());
            level.setBlockAndUpdate(home.east(2).below(), Blocks.PODZOL.defaultBlockState());
            level.setBlockAndUpdate(home.east(3).below(), block(F + "rich_soil_farmland").defaultBlockState());
            var sample = new ItemStack(fungus(i));
            System.out.println("TLM_PROBE mushroom field=" + i + " seed=" + FARM.isSeed(sample)
                    + " canSurvive=" + ((BlockItem) sample.getItem()).getBlock().defaultBlockState().canSurvive(level, pos));
        }
    }

    private static void growColonies(ServerLevel level) {
        var failed = new ArrayList<Integer>();
        var random = net.minecraft.util.RandomSource.create(14591L);
        for (int i = 0; i < 8; i++) {
            var worker = grower(level, i);
            var home = start(i);
            var pos = home.east(5);
            var seed = i < 6 ? fungus(i) : colony(i).asItem();
            var planted = level.getBlockState(pos);
            int left = count(stock(worker), seed);
            System.out.println("TLM_PROBE planted mushroom " + i + " " + planted + " left=" + left);
            if (left != 2 || !planted.is(((BlockItem) seed).getBlock())) {
                failed.add(i);
                continue;
            }
            for (int d = 1; d <= 3; d++) check(level.isEmptyBlock(home.east(d)), "stray planting " + i);
            // Drive the addon’s own random ticks instead of replacing the mushroom with a mature crop.
            if (i < 6) level.getBlockState(pos.below()).randomTick(level, pos.below(), random);
            check(level.getBlockState(pos).is(colony(i)), "no colony " + i);
            for (int n = 0; n < 256 && !FieldCrops.mature(level.getBlockState(pos)); n++)
                level.getBlockState(pos).randomTick(level, pos, random);
            check(FieldCrops.mature(level.getBlockState(pos)), "failed to mature " + i);
        }
        check(failed.isEmpty(), "mushrooms not planted " + failed);
    }

    private static void checkCuts(ServerLevel level) {
        for (int i = 0; i < 8; i++) {
            var worker = grower(level, i);
            var pos = start(i).east(5);
            var state = level.getBlockState(pos);
            var inv = stock(worker);
            int total = count(inv, fungus(i));
            System.out.println("TLM_PROBE cut mushroom " + i + " " + state + " raw=" + total);
            check(state.is(colony(i)) && FieldCrops.mature(state) == (i >= 4), "changed colony " + i);
            if (i < 4) {
                var tool = i % 2 == 0 ? Items.SHEARS : item(F + "flint_knife");
                check(inv.stream().anyMatch(s -> s.is(tool) && s.getDamageValue() == 1), "wrong tool wear " + i);
                check(total == (i % 2 == 0 ? 3 : 5), "duplicate or lost mushroom " + i);
            } else check(count(inv, i < 6 ? fungus(i) : colony(i).asItem()) == 2, "missing supplies " + i);
            check(level.getBlockState(pos.below()).is(block(F + "rich_soil")), "tilled soil " + i);
            worker.setTask(TaskManager.getIdleTask());
        }
        check(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "dropped mushrooms or tools");
        for (int i = 8; i <= 9; i++) {
            var home = start(i);
            var worker = farmer(level, "spore-" + i, home.getX(), home.getZ(), pack(Items.BUNDLE, new ItemStack(fungus(i), 3)));
            worker.setTask(TaskManager.getIdleTask());
            level.setBlockAndUpdate(home.east(3).below(), (i == 8 ? block(F + "rich_soil") : Blocks.MYCELIUM).defaultBlockState());
        }
    }

    private static void filters(ServerLevel level, String mode) {
        for (int i = 8; i <= 9; i++) {
            var worker = grower(level, i);
            var pos = start(i).east(3);
            if (mode.equals("filter")) {
                worker.setTask(FARM);
                continue;
            }
            boolean expected = i == 9 || mode.equals("persist");
            var state = level.getBlockState(pos);
            check(expected ? state.is(((BlockItem) fungus(i)).getBlock()) : state.isAir(), "wrong filtered crop " + i);
            check(count(stock(worker), fungus(i)) == (expected ? 2 : 3), "wrong remaining seeds " + i);
            if (i == 9 && mode.equals("restore")) level.setBlockAndUpdate(pos.north().below(), Blocks.MYCELIUM.defaultBlockState());
            if (i == 9 && mode.equals("persist")) check(level.isEmptyBlock(pos.north()), "stale soil tag");
        }
    }

    private static int count(List<ItemStack> items, Item item) {
        return items.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static void inspect(ServerLevel level, boolean done) {
        var failures = new ArrayList<String>();
        var workers = level.getEntitiesOfClass(EntityMaid.class, AREA);
        check(workers.size() == 16, "workers " + workers.size());
        for (var worker : workers) {
            int i = Integer.parseInt(worker.getName().getString().substring(6));
            var pos = plot(i);
            var state = level.getBlockState(pos);
            if (i == 13) System.out.println("TLM_PROBE orchard berries " + level.getBlockState(pos.north()));
            var stored = new ArrayList<ItemStack>();
            InventoryAstrolabe.preview(worker, stored);
            System.out.println("TLM_PROBE field " + i + " pos=" + worker.blockPosition() + " crop=" + state + " items=" + stored);
            if (i < SEEDS.length) {
                var seed = item(SEEDS[i]);
                var expected = i == 6 ? block(T + "grapevine_trellis") : ((BlockItem) seed).getBlock();
                if (!state.is(expected) || i != 9 && !done && count(stored, seed) != 2) {
                    failures.add("plant " + i);
                    continue;
                }
                if (i == 9 && (count(stored, Items.WHEAT) != 1 || worker.getMaidInv().getAmountAsInt(2) != 12)) failures.add("mixed seed");
                if (i == 4 && state.getFluidState().isEmpty()) failures.add("water lost");
                if (i == 6) check(level.getBlockState(pos.west(3)).is(block(T + "trellis")), "empty floating trellis");
                if (i == 6 || i == 9) continue;
                BlockPos pick = pos;
                if (i == 5 || i == 7) {
                    pick = pos.above();
                    if (!done) {
                        var base = ripe(state);
                        var prop = base.getBlock().getStateDefinition().getProperty("supporting");
                        if (prop instanceof net.minecraft.world.level.block.state.properties.BooleanProperty support) base = base.setValue(support, true);
                        level.setBlock(pos, base, Block.UPDATE_CLIENTS);
                        state = block(i == 5 ? F + "rice_panicles" : "ubesdelight:lemongrass_leaf_crop").defaultBlockState();
                    }
                }
                if (!done) level.setBlock(pick, ripe(state), Block.UPDATE_CLIENTS);
                else if (FARM.canHarvest(worker, pick, level.getBlockState(pick)) || stored.stream().mapToInt(ItemStack::getCount).sum() <= 2)
                    failures.add("harvest " + i);
            } else if (i == 13) {
                if (FieldCrops.mature(state) || !state.is(block(O + "apple_leaves")) || count(stored, Items.APPLE) < 1
                        || count(stored, item(E + "dream_berry")) < 1 || count(stored, item(O + "blueberry")) < 1
                        || !level.getBlockState(pos.south()).is(block(O + "apple_leaves"))) failures.add("orchard");
            } else if (i == 14) {
                if (FieldCrops.mature(state) || count(stored, Items.SHEARS) != 1 || !level.getBlockState(pos.south()).is(block(O + "cantaloupe")))
                    failures.add("colony / isolated fruit");
            } else if (!state.isAir() || level.getBlockState(pos.west()).isAir()) failures.add("melon");
        }
        var drops = level.getEntitiesOfClass(ItemEntity.class, AREA);
        if (!drops.isEmpty()) failures.add("loose items " + drops.stream().map(ItemEntity::getItem).toList());
        check(failures.isEmpty(), failures.toString());
    }
}
