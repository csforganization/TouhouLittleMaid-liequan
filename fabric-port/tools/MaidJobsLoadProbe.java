package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidWirelessIOEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.*;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.FieldCrops;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.item.ItemWirelessIO;
import com.github.tartaricacid.touhoulittlemaid.item.WirelessBinding;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidConstants;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.*;
import net.minecraft.world.level.material.Fluids;

/** Identical live workloads for both the previous release and the candidate. */
public final class MaidJobsLoadProbe implements DedicatedServerModInitializer {
    private static final int WARM = 600;
    private static final int COUNT = 16;
    private final long[] times = new long[2400];
    private final List<EntityMaid> workers = new ArrayList<>();
    private final List<FakePlayer> diners = new ArrayList<>();
    private final List<Mob> herd = new ArrayList<>();
    private final ServerMetrics metrics = new ServerMetrics();
    private int ticks, chunks, ripe;
    private int observed, distant, shared;
    private int wireCalls, wirePeak, wireBatch;
    private final int[] ripened = new int[COUNT];
    private final List<Integer> latencies = new ArrayList<>();
    private long start;
    private String mode;

    @Override
    public void onInitializeServer() {
        MaidWirelessIOEvent.CHEST_TO_MAID.register(event -> {
            if (mode != null && mode.startsWith("wire_")) {
                wirePeak = Math.max(wirePeak, ++wireBatch);
                wireCalls++;
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (var phase : List.of("craft_blocked", "craft_active", "craft_reserved", "chef_missing", "chef_supply", "wok_pantry",
                    "wire_filter", "wire_full", "wire_move", "gear_idle",
                    "tap_dry", "tap_direct", "tap_bucket", "tap_blocked", "tap_tank", "tap_partial", "tap_wait",
                    "spore_ground", "colony_ground",
                    "staggered_ground", "beds_ground", "draw_tap", "draw_blocked", "draw_idle", "draw_sealed", "draw_room", "draw_cauldron",
                    "draw_yard", "draw_door", "custom_ground", "wide_ground", "rare_ground", "pack_ground", "plain_ground",
                    "tables_idle", "shared_kitchen", "feed_idle", "feed_hungry", "harvest", "ripening", "vacant", "chores", "storage", "no_recipe", "livestock", "densefield",
                    "herd_guard", "herd_empty", "herd_young", "dairy_empty", "dairy_active",
                    "blocked_water", "sealed_water", "furnace_idle", "pantry_idle", "furnace_mixed", "tank_mixed", "tank_blocked_mixed", "furnace_active")) {
                dispatcher.register(Commands.literal("tlm_jobs_" + phase).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        prepare(ctx.getSource().getLevel(), phase);
                        System.out.println("TLM_PROBE ready " + phase);
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                }));
            }
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (mode == null) return;
            wireBatch = 0;
            if (mode.equals("wire_move") && ticks % 100 == 0) {
                for (int i = 0; i < COUNT; i++) {
                    var barrel = (Container) server.overworld().getBlockEntity(home(i).east());
                    barrel.setItem(0, new ItemStack(Items.DIAMOND, 1 + barrel.getItem(0).getCount()));
                }
            }
            // Leave exactly nine whole periods, independent of the first scheduled tick.
            if (ticks == 2910 && mode.equals("craft_blocked")) {
                for (var m : workers) {
                    if (items(m, Items.DIAMOND) != 4 * 27 * 64 || items(m, Items.DIAMOND_BLOCK) != 0) {
                        throw new AssertionError("Failed craft consumed ingredients");
                    }
                    ItemsUtil.setStackInSlot(m.getMaidInv(), m.getAvailableBackpackInv().size() - 1, ItemStack.EMPTY);
                }
            }
            if (ticks == 2920 && mode.equals("craft_blocked")) {
                for (var m : workers) {
                    if (items(m, Items.DIAMOND_BLOCK) != 1) throw new AssertionError("Did not wake within one period");
                }
            }
            if (mode.equals("harvest") && ticks % 30 == 0 || mode.equals("ripening") && ticks % 400 == 200) {
                var level = server.overworld();
                for (int i = 0; i < COUNT; i++) {
                    var pos = home(i).east();
                    var state = level.getBlockState(pos);
                    if (state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0) {
                        level.setBlock(pos, state.setValue(CropBlock.AGE, 7), 2);
                        ripe++;
                        ripened[i] = ticks;
                    }
                }
            }
            if (beds(mode) && ticks < WARM && ticks % 5 == 0) {
                // Diagnose trips across overlapping work areas separately from the timed samples.
                var targets = new HashSet<BlockPos>();
                for (int i = 0; i < workers.size(); i++) {
                    var goal = workers.get(i).getBrain().getMemory(InitBrains.TARGET_POS).orElse(null);
                    if (goal == null) continue;
                    var pos = goal.currentBlockPosition();
                    observed++;
                    if (!pos.closerThan(home(i), 8)) distant++;
                    if (!targets.add(pos)) shared++;
                }
            }
            if (beds(mode) && (mode.equals("staggered_ground") ? ticks % 25 == 0 : ticks % 100 == 50)) {
                // Deterministic growth before timing the AI. Only the actual crop can advance.
                var level = server.overworld();
                var random = net.minecraft.util.RandomSource.create(17602L + ticks);
                for (int i = 0; i < COUNT; i++) {
                    if (mode.equals("staggered_ground") && ticks % 400 != 25 * i) continue;
                    var pos = bed(mode, i);
                    var state = level.getBlockState(pos);
                    if (state.is(Blocks.RED_MUSHROOM) || state.is(Blocks.BROWN_MUSHROOM)) {
                        level.getBlockState(pos.below()).randomTick(level, pos.below(), random);
                    }
                    if (level.isEmptyBlock(pos) || FieldCrops.mature(level.getBlockState(pos))) continue;
                    for (int n = 0; n < 256 && !FieldCrops.mature(level.getBlockState(pos)); n++)
                        level.getBlockState(pos).randomTick(level, pos, random);
                    if (!FieldCrops.mature(level.getBlockState(pos))) throw new AssertionError("no colony " + i);
                    ripe++;
                }
            }
            if (mode.equals("draw_door") && ticks < 100) {
                for (int i = 0; i < COUNT; i++) ((DoorWorker) workers.get(i)).observe();
            }
            // Fixed orders include the first 600 ticks and every meal. Wall percentiles always use the last 2,400.
            if (ticks == (portions == FIXED_ORDER ? 0 : WARM)) metrics.start();
            start = System.nanoTime();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (mode == null || start == 0) return;
            if (ticks >= WARM) times[ticks - WARM] = System.nanoTime() - start;
            if (mode.equals("ripening")) {
                for (int i = 0; i < COUNT; i++) {
                    if (ripened[i] < 0 || server.overworld().getBlockState(home(i).east()).getValue(CropBlock.AGE) != 0) continue;
                    latencies.add(ticks + 1 - ripened[i]);
                    ripened[i] = -1;
                }
            }
            if (++ticks == WARM + times.length) finish(server.overworld());
        });
    }

    /** Observe real departures and interactions with overlapping 32-block work areas. */
    private static final class DoorWorker extends EntityMaid {
        private final BlockPos basin;
        private int nearby, distant, first, last, longest;
        private BlockPos firstStep;
        private BlockPos firstUse;

        DoorWorker(ServerLevel level, int index) {
            super(level);
            this.basin = target("draw_door", home(index));
        }

        @Override
        public void swing(net.minecraft.world.InteractionHand hand) {
            if (basin.closerToCenterThan(position(), 3.5)) nearby++;
            else distant++;
            if (firstUse == null) {
                first = tickCount;
                firstUse = blockPosition();
            }
            longest = Math.max(longest, tickCount - last);
            last = tickCount;
            super.swing(hand);
        }

        void observe() {
            if (firstStep != null) return;
            var goal = getBrain().getMemory(InitBrains.TARGET_POS).orElse(null);
            if (goal != null) {
                firstStep = goal.currentBlockPosition().immutable();
                if (!firstStep.closerThan(basin, 4)) {
                    System.out.println("TLM_ROUTE wrong room id=" + getId() + " tick=" + tickCount
                            + " basin=" + basin + " first stand=" + firstStep);
                }
            }
        }

        boolean ownRoom(int index, int buckets) {
            boolean ok = firstStep != null && firstStep.closerThan(basin, 4) && nearby > 0 && distant == 0;
            if (!ok || buckets < 60) {
                System.out.println("TLM_ROUTE door " + index + " id=" + getId() + " full=" + buckets
                        + " actions=" + nearby + " distant=" + distant + " first=" + first + " last=" + last
                        + " longest=" + longest + " used=" + firstUse + " pos=" + blockPosition()
                        + " goal=" + getNavigation().getTargetPos() + " local=" + basin);
            }
            return ok;
        }
    }

    static boolean compactKitchen;

    private static BlockPos home(int i) {
        if (compactKitchen) return new BlockPos(14 + i % 4 * 12, 80, 14 + i / 4 * 12);
        return new BlockPos(8 + i % 4 * 16, 80, 8 + i / 4 * 16);
    }

    private static boolean enclosed(String phase) {
        return phase.equals("draw_room") || phase.equals("draw_cauldron") || phase.equals("draw_yard") || phase.equals("draw_door");
    }

    private static BlockPos target(String phase, BlockPos home) {
        return home.east(enclosed(phase) || phase.equals("draw_sealed") ? 4 : 1);
    }

    private static void wall(ServerLevel level, BlockPos target, String phase, boolean clear) {
        int r = enclosed(phase) ? 2 : 1;
        for (var pos : BlockPos.betweenClosed(target.offset(-r, 0, -r), target.offset(r, r + 1, r))) {
            // Leave the path beside the raised supply cauldron. Directly under it is only one block high.
            if (!clear && phase.equals("draw_door") && pos.getX() == target.getX() + r
                    && pos.getZ() == target.getZ() + 1 && pos.getY() < target.getY() + 2) continue;
            if (clear || r == 1 || Math.abs(pos.getX() - target.getX()) == r || Math.abs(pos.getZ() - target.getZ()) == r
                    || !phase.equals("draw_yard") && pos.getY() == target.getY() + r + 1) {
                level.setBlock(pos, (clear ? Blocks.AIR : Blocks.STONE).defaultBlockState(), 2);
            }
        }
    }

    private static boolean beds(String phase) {
        return phase.equals("colony_ground") || phase.equals("staggered_ground") || phase.equals("beds_ground");
    }

    private static BlockPos bed(String phase, int i) {
        // Four groups of four plots; the nominal owners start between eight and nine blocks away.
        return phase.equals("beds_ground") ? home(i).offset(i % 2 == 0 ? 6 : -6, 0, i / 4 % 2 == 0 ? 6 : -6) : home(i).east();
    }

    private static List<ItemStack> carried(EntityMaid maid) {
        var stock = new ArrayList<ItemStack>();
        com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe.preview(maid, stock);
        stock.addAll(maid.getMaidInv().copyToList());
        stock.addAll(maid.getTaskInv().copyToList());
        stock.add(maid.getMainHandItem());
        stock.add(maid.getOffhandItem());
        return stock;
    }

    private static int items(EntityMaid maid, net.minecraft.world.item.Item type) {
        return carried(maid).stream().filter(s -> s.is(type)).mapToInt(ItemStack::getCount).sum();
    }

    private static List<ItemStack> stock(ServerLevel level, boolean skipSmeltable) {
        var book = Cookbook.get(level);
        var wok = book.dishes(Kitchen.Kind.WOK);
        var pot = book.dishes(Kitchen.Kind.COOKING_POT);
        var ingredients = new HashSet<net.minecraft.world.item.Item>();
        for (var group : List.of(wok, pot)) {
            if (group.isEmpty()) throw new AssertionError("Missing pack dishes");
            for (var dish : group) {
                for (var ingredient : dish.ingredients()) ingredient.items().forEach(h -> ingredients.add(h.value()));
            }
        }
        var unused = BuiltInRegistries.ITEM.stream().filter(i -> i instanceof BlockItem && i != Items.AIR && !ingredients.contains(i))
                .map(ItemStack::new).filter(s -> s.getMaxStackSize() == 64 && !s.has(DataComponents.CONTAINER))
                .filter(s -> !skipSmeltable || level.getServer().getRecipeManager()
                        .getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(s), level).isEmpty())
                .limit(108).toList();
        if (unused.size() != 108) throw new AssertionError("Missing stock");
        var boxes = new ArrayList<ItemStack>();
        for (int n = 0; n < 4; n++) {
            var box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(unused.subList(n * 27, n * 27 + 27)));
            boxes.add(box);
        }
        System.out.printf("TLM_PROBE wok=%d pot=%d distinct=%d%n", wok.size(), pot.size(), unused.size());
        return boxes;
    }

    private static net.minecraft.world.item.Item cookery(String name) {
        return BuiltInRegistries.ITEM.getOptional(Identifier.parse("kaleidoscope_cookery:" + name)).orElseThrow();
    }

    private static final int FIXED_ORDER = 12;
    private int portions = 32;

    void fixedOrders() {
        if (mode != null) throw new AssertionError("Changing an active kitchen");
        portions = FIXED_ORDER;
        System.out.println("TLM_PROBE batch portions=" + portions + " chefs=" + COUNT);
    }

    /** Occupy three boxes with unrelated items. Only the last box and the bundle have usable supplies. */
    private void prepareWok(ServerLevel level, BlockPos station, EntityMaid maid, List<ItemStack> pantry) {
        var dish = Cookbook.get(level).find(Identifier.parse("kaleidoscope_cookery:pot/cooked_cod"));
        if (dish == null || dish.kind() != Kitchen.Kind.WOK) throw new AssertionError("No cooked cod recipe");
        level.setBlockAndUpdate(station.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(station, BuiltInRegistries.BLOCK.getOptional(Kitchen.Kind.WOK.block).orElseThrow().defaultBlockState());
        var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
        ItemChefHat.select(hat, dish);
        ItemChefHat.bind(hat, level, station);
        maid.setTask(new TaskCooking());
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, hat);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        for (int slot = 0; slot < 3; slot++) ItemsUtil.setStackInSlot(maid.getMaidInv(), slot, pantry.get(slot).copy());
        var supplies = new ArrayList<ItemStack>();
        supplies.add(new ItemStack(cookery("kitchen_shovel")));
        var oil = new ItemStack(cookery("oil"));
        for (int left = portions; left > 0; left -= oil.getMaxStackSize()) {
            supplies.add(oil.copyWithCount(Math.min(left, oil.getMaxStackSize())));
        }
        if (supplies.size() > 27) throw new AssertionError("Oil stacks too small");
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(supplies));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 3, box);
        var bundle = new ItemStack(Items.BUNDLE);
        var contents = new BundleContents.Mutable(BundleContents.EMPTY);
        if (contents.tryInsert(new ItemStack(Items.COD, portions)) != portions) throw new AssertionError("Bundle capacity");
        bundle.set(DataComponents.BUNDLE_CONTENTS, contents.toImmutable());
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 4, bundle);
        maid.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
    }

    private void prepare(ServerLevel level, String phase) {
        if (mode != null) throw new AssertionError("overlap");
        MaidConfig.MAID_WORK_RANGE.set(phase.endsWith("_ground") || phase.equals("chores")
                || phase.equals("shared_kitchen") || phase.equals("wok_pantry") || phase.startsWith("chef_") || phase.startsWith("tap_") || phase.startsWith("draw_") ? 32 : 8);
        chunks = level.getChunkSource().getLoadedChunksCount();
        ticks = ripe = observed = distant = shared = 0;
        wireCalls = wirePeak = 0;
        Arrays.fill(ripened, -1);
        latencies.clear();
        start = 0;
        boolean herdTest = phase.startsWith("herd_");
        boolean dairy = phase.startsWith("dairy_");
        MaidConfig.FEED_ANIMAL_MAX_NUMBER.set(phase.equals("herd_guard") ? 8 : 50);
        var pantry = herdTest || dairy || phase.startsWith("feed_") || phase.startsWith("chef_") || phase.equals("pantry_idle") || phase.equals("tables_idle")
                || phase.equals("shared_kitchen") || phase.equals("wok_pantry") || phase.endsWith("_mixed") || phase.equals("furnace_active")
                ? stock(level, !phase.equals("pantry_idle")) : List.<ItemStack>of();
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(Collections.nCopies(27, new ItemStack(Items.COBBLESTONE, 64))));
        for (int i = 0; i < COUNT; i++) {
            var m = phase.equals("draw_door") ? new DoorWorker(level, i) : new EntityMaid(level);
            var p = home(i);
            m.snapTo(p.getX() + .5, p.getY(), p.getZ() + .5, 0, 0);
            m.setOwnerReference(EntityReference.of(new UUID(171, 1 + i % 4)));
            m.setTame(true, false);
            m.setInvulnerable(true);
            m.setSchedule(MaidSchedule.ALL);
            m.getSchedulePos().changeHomeMode(m, true);
            m.setPickup(false);
            m.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.MAID_BACKPACK_BIG)).orElseThrow());
            switch (phase) {
                case "wire_filter", "wire_full", "wire_move", "gear_idle" -> {
                    m.setInSittingPose(true);
                    for (int s = 0; s < m.getAvailableBackpackInv().size(); s++) {
                        if (s < 4) ItemsUtil.setStackInSlot(m.getMaidInv(), s, box.copy());
                        else if (phase.equals("wire_full")) ItemsUtil.setStackInSlot(m.getMaidInv(), s, new ItemStack(Items.SAND, 64));
                    }
                    if (phase.equals("gear_idle")) {
                        for (int s = 0; s < 30; s++) ItemsUtil.setStackInSlot(m.getMaidBauble(), s, new ItemStack(InitItems.FALL_PROTECT_BAUBLE));
                        break;
                    }
                    var target = p.east();
                    level.setBlockAndUpdate(target, Blocks.BARREL.defaultBlockState());
                    var barrel = (Container) level.getBlockEntity(target);
                    for (int s = phase.equals("wire_move") ? 1 : 0; s < 27; s++)
                        barrel.setItem(s, new ItemStack(phase.equals("wire_full") ? Items.DIAMOND : Items.STONE, 64));
                    var device = new ItemStack(InitItems.WIRELESS_IO);
                    ItemWirelessIO.setBindingPos(device, target);
                    device.set(InitDataComponent.BINDING_ACCESS, new WirelessBinding(level.dimension(), m.getOwnerReference().getUUID()));
                    var disabled = new ArrayList<>(Collections.nCopies(38, false));
                    disabled.set(36, true);
                    disabled.set(37, true);
                    ItemWirelessIO.setSlotConfig(device, disabled);
                    device.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                            new ItemStack(Items.GOLD_INGOT), new ItemStack(Items.IRON_INGOT), new ItemStack(Items.REDSTONE),
                            new ItemStack(Items.OBSIDIAN), new ItemStack(Items.CARROT), new ItemStack(Items.OAK_LOG),
                            new ItemStack(Items.QUARTZ), new ItemStack(Items.COPPER_INGOT), new ItemStack(Items.DIAMOND))));
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, device);
                }
                case "craft_blocked", "craft_active", "craft_reserved" -> {
                    m.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.CRAFTING_TABLE_BACKPACK)).orElseThrow());
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 1, new ItemStack(InitItems.ALICE_DOLL));
                    var rules = m.getBackpackManager().automation();
                    var grid = Collections.nCopies(9, new ItemStack(Items.DIAMOND));
                    if (!rules.remember(level, grid)) throw new AssertionError("Missing diamond block");
                    var craft = rules.rule(MaidAutomation.Mode.CRAFT);
                    boolean reserved = phase.equals("craft_reserved");
                    craft.enabled = true;
                    craft.reserve = reserved ? 56 : 0;
                    var full = new ItemStack(Items.SHULKER_BOX);
                    var contents = new ArrayList<>(Collections.nCopies(27, new ItemStack(reserved ? Items.COBBLESTONE : Items.DIAMOND, 64)));
                    for (int j = 0; j < 4; j++) {
                        if (reserved && j == 3) contents.set(26, new ItemStack(Items.DIAMOND, 64));
                        full.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));
                        ItemsUtil.setStackInSlot(m.getMaidInv(), j, full.copy());
                    }
                    int size = m.getAvailableBackpackInv().size();
                    for (int j = 4; j < (phase.equals("craft_blocked") ? size : size - 1); j++) {
                        ItemsUtil.setStackInSlot(m.getMaidInv(), j, new ItemStack(Items.STONE, 64));
                    }
                    rules.pickedUp(grid.getFirst());
                }
                case "feed_idle", "feed_hungry" -> {
                    var player = FakePlayer.get(level, new GameProfile(new UUID(271, 1 + i), "TlmDiner" + i));
                    player.snapTo(p.getX() + .5, p.getY(), p.getZ() + 1.5, 0, 0);
                    player.getFoodData().setFoodLevel(phase.equals("feed_idle") ? 20 : 12);
                    diners.add(player);
                    m.setOwner(player);
                    m.setTask(new TaskFeedOwner());
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                    for (int j = 0; j < 4; j++) ItemsUtil.setStackInSlot(m.getMaidInv(), j, pantry.get(j).copy());
                }
                case "vacant" -> m.setTask(new TaskNormalFarm());
                case "spore_ground", "colony_ground", "staggered_ground", "beds_ground" -> {
                    var farm = new TaskNormalFarm();
                    m.setTask(farm);
                    var seed = new ItemStack(i % 2 == 0 ? Items.RED_MUSHROOM : Items.BROWN_MUSHROOM, 16);
                    if (!farm.isSeed(seed) || !FieldCrops.Soil.of(seed).name().equals("MUSHROOM"))
                        throw new AssertionError("unfiltered mushroom seed " + seed);
                    ItemsUtil.setStackInSlot(m.getMaidInv(), 0, seed);
                    ItemsUtil.setStackInSlot(m.getMaidInv(), 1, new ItemStack(Items.SHEARS));
                    if (beds(phase)) {
                        var soil = BuiltInRegistries.BLOCK.getOptional(Identifier.parse("farmersdelight:rich_soil")).orElseThrow();
                        level.setBlockAndUpdate(bed(phase, i).below(), soil.defaultBlockState());
                    }
                }
                case "custom_ground", "wide_ground", "rare_ground", "pack_ground", "plain_ground" -> {
                    var farm = new TaskNormalFarm();
                    m.setTask(farm);
                    var seeds = switch (phase) {
                        case "custom_ground" -> List.of("minecraft:sweet_berries");
                        case "rare_ground" -> List.of("minecraft:cactus");
                        case "wide_ground" -> List.of("orients_hotpot_chronicles:garlic", "kaleidoscope_orchard:strawberry_seeds",
                                "farmersdelight:onion", "farmersdelight:rice", "ubesdelight:lemongrass_seeds",
                                "kaleidoscope_cookery:chili_seed", "kaleidoscope_cookery:tea_seed", "minecraft:cactus");
                        case "pack_ground" -> List.of("orients_hotpot_chronicles:garlic", "kaleidoscope_orchard:strawberry_seeds",
                                "farmersdelight:onion", "farmersdelight:rice", "ubesdelight:lemongrass_seeds",
                                "kaleidoscope_cookery:chili_seed", "kaleidoscope_cookery:tea_seed");
                        default -> List.of("minecraft:wheat_seeds");
                    };
                    for (int j = 0; j < seeds.size(); j++) {
                        var stack = new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse(seeds.get(j))).orElseThrow(), 16);
                        if (!farm.isSeed(stack)) throw new AssertionError("Missing seed " + stack);
                        if (i == 0) System.out.println("TLM_PROBE seed " + seeds.get(j) + " "
                                + com.github.tartaricacid.touhoulittlemaid.entity.task.crop.FieldCrops.Soil.of(stack));
                        ItemsUtil.setStackInSlot(m.getMaidInv(), j, stack);
                    }
                }
                case "harvest", "ripening" -> {
                    m.setTask(new TaskNormalFarm());
                    level.setBlockAndUpdate(p.east().below(), Blocks.FARMLAND.defaultBlockState());
                    level.setBlockAndUpdate(p.east(), Blocks.WHEAT.defaultBlockState());
                }
                case "chores" -> {
                    m.setTask(switch (i % 6) {
                        case 0 -> new TaskCocoa();
                        case 1 -> new TaskSugarCane();
                        case 2 -> new TaskSnow();
                        case 3 -> new TaskGrass();
                        case 4 -> new TaskMelon();
                        default -> new TaskHoney();
                    });
                    ItemsUtil.setStackInSlot(m.getMaidInv(), 0, new ItemStack(Items.COCOA_BEANS, 16));
                    ItemsUtil.setStackInSlot(m.getMaidInv(), 1, new ItemStack(Items.SUGAR_CANE, 16));
                }
                case "draw_idle", "draw_tap", "draw_blocked", "draw_sealed", "draw_room", "draw_cauldron", "draw_yard", "draw_door" -> {
                    m.setTask(new TaskCollectLiquid());
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                    var carrier = new ItemStack(Items.SHULKER_BOX);
                    carrier.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                            new ItemStack(Items.BUCKET, 16), new ItemStack(Items.BUCKET, 8))));
                    for (int j = 0; j < 4; j++) ItemsUtil.setStackInSlot(m.getMaidInv(), j, carrier.copy());
                    if (phase.equals("draw_idle")) break;
                    var target = target(phase, p);
                    if (phase.equals("draw_sealed") || enclosed(phase)) wall(level, target, phase, false);
                    if (phase.equals("draw_cauldron")) {
                        level.setBlockAndUpdate(target, Blocks.WATER_CAULDRON.defaultBlockState()
                                .setValue(BlockStateProperties.LEVEL_CAULDRON, 3));
                        break;
                    }
                    var sink = phase.equals("draw_blocked") ? Blocks.STONE : Blocks.CAULDRON;
                    level.setBlockAndUpdate(target, sink.defaultBlockState());
                    level.setBlockAndUpdate(target.above().east(), Blocks.WATER_CAULDRON.defaultBlockState()
                            .setValue(BlockStateProperties.LEVEL_CAULDRON, 3));
                    level.setBlockAndUpdate(target.above(), BuiltInRegistries.BLOCK.getOptional(Identifier.parse("kaleidoscope_tavern:tap"))
                            .orElseThrow().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST));
                }
                case "tap_dry", "tap_direct", "tap_bucket", "tap_blocked", "tap_tank", "tap_partial", "tap_wait" -> {
                    m.setTask(new TaskCooking());
                    level.setBlockAndUpdate(p.east().below(), Blocks.MAGMA_BLOCK.defaultBlockState());
                    level.setBlockAndUpdate(p.east(), BuiltInRegistries.BLOCK.getValue(Kitchen.Kind.SOUP.block).defaultBlockState());
                    var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
                    ItemChefHat.select(hat, Cookbook.get(level).find(Identifier.parse("kaleidoscope_cookery:stockpot/rice_1")));
                    ItemChefHat.bind(hat, level, p.east());
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, hat);
                    ItemsUtil.setStackInSlot(m.getMaidInv(), 0, new ItemStack(cookery("rice"), 32));
                    ItemsUtil.setStackInSlot(m.getMaidInv(), 1, new ItemStack(cookery("stockpot_lid")));
                    ItemsUtil.setStackInSlot(m.getMaidInv(), 2, new ItemStack(Items.BOWL, 32));
                    if (!phase.equals("tap_direct")) ItemsUtil.setStackInSlot(m.getMaidInv(), 3, new ItemStack(Items.BUCKET));
                    if (phase.equals("tap_dry")) break;
                    if (phase.equals("tap_tank") || phase.equals("tap_partial") || phase.equals("tap_wait")) {
                        m.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
                        ItemsUtil.setStackInSlot(m.getMaidBauble(), 1, new ItemStack(InitItems.IBUKI_GOURD));
                        m.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK).enabled = true;
                        long amount = phase.equals("tap_partial") ? FluidConstants.BUCKET * 999 / 1000 : TankBackpackData.CAPACITY;
                        m.getBackpackManager().getTankData().loadFluidTag(TankBackpackData.fluidTag(
                                level.registryAccess(), FluidVariant.of(Fluids.WATER), amount));
                        if (phase.equals("tap_wait")) ItemsUtil.setStackInSlot(m.getMaidInv(), 0, ItemStack.EMPTY);
                        m.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
                        break;
                    }
                    var target = phase.equals("tap_direct") ? p.east() : p.west();
                    var direction = phase.equals("tap_direct") ? Direction.WEST : Direction.EAST;
                    if (!phase.equals("tap_direct")) {
                        var sink = phase.equals("tap_blocked") ? Blocks.STONE : Blocks.CAULDRON;
                        level.setBlockAndUpdate(target, sink.defaultBlockState());
                    }
                    level.setBlockAndUpdate(target.above().relative(direction.getOpposite()), Blocks.WATER_CAULDRON.defaultBlockState()
                            .setValue(BlockStateProperties.LEVEL_CAULDRON, 3));
                    level.setBlockAndUpdate(target.above(), BuiltInRegistries.BLOCK.getOptional(Identifier.parse("kaleidoscope_tavern:tap"))
                            .orElseThrow().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, direction));
                }
                case "wok_pantry" -> prepareWok(level, p.east(), m, pantry);
                case "pantry_idle", "tables_idle", "shared_kitchen", "chef_missing", "chef_supply" -> {
                    m.setTask(new TaskCooking());
                    if (!phase.equals("tables_idle")) {
                        level.setBlockAndUpdate(p.east().below(), Blocks.MAGMA_BLOCK.defaultBlockState());
                        level.setBlockAndUpdate(p.east(), BuiltInRegistries.BLOCK.getValue(Kitchen.Kind.WOK.block).defaultBlockState());
                        level.setBlockAndUpdate(p.west().below(), Blocks.CAMPFIRE.defaultBlockState());
                        level.setBlockAndUpdate(p.west(), BuiltInRegistries.BLOCK.getValue(Kitchen.Kind.COOKING_POT.block).defaultBlockState());
                    }
                    if (!phase.equals("pantry_idle")) level.setBlockAndUpdate(p.north(), Blocks.CRAFTING_TABLE.defaultBlockState());
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 1, new ItemStack(InitItems.SCARLET_CHEF_HAT));
                    for (int j = 0; j < 4; j++) ItemsUtil.setStackInSlot(m.getMaidInv(), j, pantry.get(j).copy());
                    if (phase.startsWith("chef_")) {
                        var hat = new ItemStack(InitItems.SCARLET_CHEF_HAT);
                        ItemChefHat.select(hat, Cookbook.get(level).find(Identifier.parse("farmersdelight:cooking/dog_food")));
                        ItemsUtil.setStackInSlot(m.getMaidBauble(), 1, hat);
                        ItemsUtil.setStackInSlot(m.getMaidInv(), 6, new ItemStack(Items.BOWL));
                        if (phase.equals("chef_supply")) {
                            ItemsUtil.setStackInSlot(m.getMaidInv(), 7, new ItemStack(Items.BONE_MEAL, 16));
                        }
                    }
                    for (var name : List.of("kitchen_shovel", "oil")) {
                        var item = BuiltInRegistries.ITEM.getValue(Identifier.parse("kaleidoscope_cookery:" + name));
                        if (item == Items.AIR) throw new AssertionError(name);
                        ItemsUtil.setStackInSlot(m.getMaidInv(), name.equals("oil") ? 4 : 5, new ItemStack(item));
                    }
                }
                case "storage", "no_recipe" -> {
                    if (phase.equals("no_recipe")) {
                        m.setTask(new TaskCooking());
                        level.setBlockAndUpdate(p.north(), Blocks.SMOKER.defaultBlockState());
                        level.setBlockAndUpdate(p.west(), Blocks.CRAFTING_TABLE.defaultBlockState());
                        ItemsUtil.setStackInSlot(m.getMaidBauble(), 1, new ItemStack(InitItems.SCARLET_CHEF_HAT));
                        ItemsUtil.setStackInSlot(m.getMaidInv(), 5, new ItemStack(Items.COAL, 8));
                    } else m.setTask(new TaskCollectLiquid());
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                    for (int j = 0; j < m.getAvailableBackpackInv().size(); j++) {
                        if (phase.equals("no_recipe") && j == 5) continue;
                        ItemsUtil.setStackInSlot(m.getMaidInv(), j, j < 4 ? box.copy() : new ItemStack(Items.STONE, 64));
                    }
                }
                case "densefield" -> {
                    m.setTask(new TaskNormalFarm());
                    ItemsUtil.setStackInSlot(m.getMaidInv(), 0, new ItemStack(Items.WHEAT_SEEDS, 64));
                    for (var crop : BlockPos.betweenClosed(p.offset(-5, 0, -5), p.offset(5, 0, 5))) {
                        level.setBlock(crop.below(), Blocks.FARMLAND.defaultBlockState(), 2);
                        level.setBlock(crop, Blocks.WHEAT.defaultBlockState(), 2);
                    }
                }
                case "blocked_water", "sealed_water" -> {
                    m.setTask(new TaskCollectLiquid());
                    ItemsUtil.setStackInSlot(m.getMaidInv(), 0, new ItemStack(Items.BUCKET, 4));
                    for (var pos : BlockPos.betweenClosed(p.offset(-4, -2, -4), p.offset(4, -2, 4))) {
                        // Keep the older flowing-water workload. A separate sealed bottom isolates maid work.
                        if (phase.equals("sealed_water")) level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 2);
                        level.setBlock(pos, Blocks.WATER.defaultBlockState(), 2);
                    }
                }
                case "furnace_mixed", "tank_mixed", "tank_blocked_mixed", "furnace_active" -> {
                    m.setTask(new TaskMilk());
                    boolean tank = phase.startsWith("tank_");
                    m.setMaidBackpackType(BackpackManager.findBackpack(
                            new ItemStack(tank ? InitItems.TANK_BACKPACK : InitItems.FURNACE_BACKPACK)).orElseThrow());
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, new ItemStack(tank ? InitItems.IBUKI_GOURD : InitItems.MINI_HAKKERO));
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                    m.getBackpackManager().automation().rule(tank ? MaidAutomation.Mode.TANK : MaidAutomation.Mode.FURNACE).enabled = true;
                    for (int j = 0; j < 4; j++) ItemsUtil.setStackInSlot(m.getMaidInv(), j, pantry.get(j).copy());
                    if (phase.equals("tank_blocked_mixed")) {
                        m.getBackpackManager().getTankData().loadFluidTag(TankBackpackData.fluidTag(
                                level.registryAccess(), FluidVariant.of(Fluids.WATER), FluidConstants.BUCKET));
                        ItemsUtil.setStackInSlot(m.getMaidInv(), 4, new ItemStack(Items.LAVA_BUCKET));
                        ItemsUtil.setStackInSlot(m.getMaidInv(), 5, new ItemStack(Items.MILK_BUCKET));
                    }
                    if (phase.equals("furnace_active")) {
                        ItemsUtil.setStackInSlot(m.getMaidInv(), 4, new ItemStack(Items.RAW_IRON, 32));
                        ItemsUtil.setStackInSlot(m.getMaidInv(), 5, new ItemStack(Items.COAL, 3));
                    }
                }
                case "furnace_idle" -> {
                    m.setTask(new TaskMilk());
                    m.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.FURNACE_BACKPACK)).orElseThrow());
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, new ItemStack(InitItems.MINI_HAKKERO));
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                    m.getBackpackManager().automation().rule(MaidAutomation.Mode.FURNACE).enabled = true;
                    var full = new ItemStack(Items.SHULKER_BOX);
                    full.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(Collections.nCopies(27, new ItemStack(Items.DIAMOND, 64))));
                    for (int j = 0; j < m.getAvailableBackpackInv().size(); j++) {
                        ItemsUtil.setStackInSlot(m.getMaidInv(), j, j < 4 ? full.copy() : new ItemStack(Items.DIAMOND, 64));
                    }
                }
                case "livestock", "herd_guard", "herd_empty", "herd_young", "dairy_empty", "dairy_active" -> {
                    m.setTask(dairy ? new TaskMilk() : new TaskFeedAnimal());
                    if (phase.equals("herd_guard")) m.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
                    ItemsUtil.setStackInSlot(m.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
                    for (int j = 0; j < 4; j++) {
                        var contents = pantry.isEmpty() ? box.copy() : pantry.get(j).copy();
                        if (dairy && j == 3) {
                            var slots = new ArrayList<>(contents.get(DataComponents.CONTAINER).allItemsCopyStream().toList());
                            slots.set(26, new ItemStack(Items.BUCKET, 4));
                            contents.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(slots));
                        }
                        ItemsUtil.setStackInSlot(m.getMaidInv(), j, contents);
                    }
                    int size = phase.endsWith("_empty") ? 0 : dairy ? 1 : 6;
                    for (int j = 0; j < size; j++) {
                        var mob = EntityTypes.COW.create(level, EntitySpawnReason.COMMAND);
                        mob.snapTo(p.getX() - 1.5 + 2 * (j % 3), 80, p.getZ() + 2.5 + j / 3 * 2, 0, 0);
                        if (phase.equals("herd_young")) mob.setAge(-6000);
                        mob.setNoAi(true);
                        mob.setPersistenceRequired();
                        if (!level.addFreshEntity(mob)) throw new AssertionError("cow");
                        herd.add(mob);
                    }
                }
            }
            if (!level.addFreshEntity(m)) throw new AssertionError("spawn " + i);
            m.getRandom().setSeed(17100 + i);
            workers.add(m);
        }
        mode = phase;
    }

    private void finish(ServerLevel level) {
        if (portions == FIXED_ORDER) metrics.finish("fixed_order", WARM + times.length);
        else metrics.finish(mode, times.length);
        int delta = level.getChunkSource().getLoadedChunksCount() - chunks;
        int wheat = 0, pending = 0, boxes = 0;
        for (int i = 0; i < workers.size(); i++) {
            for (var stack : workers.get(i).getMaidInv().copyToList()) {
                if (stack.is(Items.WHEAT)) wheat += stack.getCount();
                if (stack.is(Items.SHULKER_BOX)) boxes++;
            }
            if (level.getBlockState(home(i).east()).getValueOrElse(CropBlock.AGE, 0) == 7) pending++;
        }
        boolean ok = delta == 0 && workers.stream().allMatch(m -> m.isAlive() && m.isEffectiveAi())
                && herd.stream().allMatch(Entity::isAlive)
                && (!(mode.equals("harvest") || mode.equals("ripening")) || wheat >= COUNT && wheat + pending == ripe)
                && (mode.endsWith("_ground") || mode.equals("harvest") || mode.equals("ripening") || mode.equals("vacant") || mode.equals("chores") || mode.equals("densefield") || mode.endsWith("_water")
                    || mode.startsWith("tap_") || boxes == 4 * COUNT);
        if (mode.equals("spore_ground") || beds(mode)) {
            int planted = 0, left = 0, wear = 0, ready = 0, inHand = 0;
            for (int i = 0; i < COUNT; i++) {
                var m = workers.get(i);
                var state = level.getBlockState(bed(mode, i));
                if (!state.isAir() && FieldCrops.specialHarvest(state)) planted++;
                if (FieldCrops.mature(state)) ready++;
                // The last sample can fall between drawing the shears and returning them to the bag.
                int tools = 0;
                for (var stack : carried(m)) {
                    if (stack.is(Items.RED_MUSHROOM) || stack.is(Items.BROWN_MUSHROOM)) left += stack.getCount();
                    if (stack.is(Items.SHEARS)) {
                        tools += stack.getCount();
                        wear += stack.getDamageValue();
                    }
                }
                ok &= tools == 1;
                if (m.getMainHandItem().is(Items.SHEARS)) inHand += m.getMainHandItem().getDamageValue();
                if (m.getOffhandItem().is(Items.SHEARS)) inHand += m.getOffhandItem().getDamageValue();
            }
            System.out.printf(Locale.ROOT, "TLM_METRIC warmup %s targetSamples=%d distant=%d shared=%d%n",
                    mode, observed, distant, shared);
            System.out.printf(Locale.ROOT, "TLM_METRIC %s planted=%d harvested=%d ready=%d grown=%d inventory=%d handWear=%d%n",
                    mode, planted, wear, ready, ripe, left, inHand);
            ok &= mode.equals("spore_ground") ? planted == 0 && wear == 0 : planted == COUNT && wear >= COUNT;
            ok &= wear + ready == ripe && left + planted == 16 * COUNT + wear;
        }
        if (mode.startsWith("draw_")) {
            int total = 0, least = Integer.MAX_VALUE;
            for (int i = 0; i < COUNT; i++) {
                var m = workers.get(i);
                int full = items(m, Items.WATER_BUCKET);
                total += full;
                least = Math.min(least, full);
                if (m instanceof DoorWorker worker) ok &= worker.ownRoom(i, full);
                ok &= items(m, Items.BUCKET) + full == 96 && !m.isInWater();
                if (!mode.equals("draw_idle")) {
                    var sink = target(mode, home(i));
                    var source = level.getBlockState(mode.equals("draw_cauldron") ? sink : sink.east().above());
                    ok &= source.is(Blocks.WATER_CAULDRON) && source.getValue(BlockStateProperties.LEVEL_CAULDRON) == 3;
                }
            }
            ok &= mode.equals("draw_tap") ? least >= 50 : mode.equals("draw_door") ? least >= 25 : total == 0;
            System.out.printf(Locale.ROOT, "TLM_METRIC %s buckets=%d least=%d%n", mode, total, least);
        }
        if (mode.equals("wok_pantry")) {
            int served = 0, least = Integer.MAX_VALUE;
            for (int i = 0; i < COUNT; i++) {
                var maid = workers.get(i);
                int meals = items(maid, Items.COOKED_COD);
                int left = items(maid, Items.COD);
                int oil = items(maid, cookery("oil"));
                served += meals;
                least = Math.min(least, meals);
                // Stop in any phase. At most one fish and one dose of oil can be in each wok.
                boolean valid = meals >= 8 && meals + left >= portions - 1 && meals + left <= portions
                        && oil <= left && left - oil <= 1 && items(maid, cookery("kitchen_shovel")) == 1
                        && items(maid, Items.BUNDLE) == 1 && items(maid, Items.SHULKER_BOX) == 4
                        && items(maid, Items.IRON_SWORD) == 1;
                if (portions == FIXED_ORDER) valid &= meals == portions && left == 0 && oil == 0
                        && maid.getMainHandItem().is(Items.IRON_SWORD)
                        && maid.getTaskInv().copyToList().stream().allMatch(ItemStack::isEmpty);
                if (!valid || i == 0) System.out.println("TLM_PROBE wok cook=" + i + " meals=" + meals + " cod=" + left
                        + " oil=" + oil + " status=" + maid.getTaskManager().cooking().status(0));
                ok &= valid;
            }
            System.out.printf(Locale.ROOT, "TLM_METRIC %s meals=%d least=%d%n", mode, served, least);
        }
        if (mode.startsWith("tap_")) {
            int served = 0, least = Integer.MAX_VALUE;
            boolean direct = mode.equals("tap_direct");
            boolean stored = mode.equals("tap_tank") || mode.equals("tap_partial") || mode.equals("tap_wait");
            boolean dry = mode.equals("tap_dry") || mode.equals("tap_blocked") || mode.equals("tap_partial") || mode.equals("tap_wait");
            for (int i = 0; i < COUNT; i++) {
                var m = workers.get(i);
                var p = home(i);
                var work = m.getTaskManager().cooking();
                int meals = items(m, cookery("cooked_rice"));
                served += meals;
                least = Math.min(least, meals);
                int rice = items(m, cookery("rice"));
                int buckets = items(m, Items.BUCKET) + items(m, Items.WATER_BUCKET);
                int supplied = mode.equals("tap_wait") ? 0 : 32;
                ok &= meals + rice >= supplied - 1 && meals + rice <= supplied && meals + items(m, Items.BOWL) == 32;
                ok &= buckets == (direct ? 0 : 1);
                if (dry) ok &= rice == supplied && meals == 0 && items(m, Items.BUCKET) == 1 && !work.busy();
                else ok &= meals >= 8;
                if (stored) {
                    int fluid = m.getBackpackManager().getTankData().getDataAccess().get(0);
                    ok &= fluid == (mode.equals("tap_partial") ? 999 : mode.equals("tap_wait") ? 10000 : 0)
                            && items(m, Items.IRON_SWORD) == 1 && items(m, Items.BUCKET) == 1;
                    if (mode.equals("tap_tank")) ok &= meals == 10 && rice == 22;
                } else if (!mode.equals("tap_dry")) {
                    var source = direct ? p.east(2).above() : p.west(2).above();
                    ok &= level.getBlockState(source).getValueOrElse(BlockStateProperties.LEVEL_CAULDRON, 0) == 3;
                }
                if (i == 0 || !ok) System.out.println("TLM_PROBE tap " + mode + " cook=" + i + " status=" + work.status(0)
                        + " rice=" + rice + " served=" + meals + " buckets=" + buckets);
            }
            System.out.printf(Locale.ROOT, "TLM_METRIC %s meals=%d least=%d%n", mode, served, least);
        }
        if (mode.equals("ripening")) {
            latencies.sort(null);
            ok &= latencies.size() == wheat;
            if (!latencies.isEmpty()) System.out.printf(Locale.ROOT, "TLM_METRIC ripening n=%d p50=%d p95=%d max=%d ticks%n",
                    latencies.size(), latencies.get(latencies.size() / 2), latencies.get(95 * latencies.size() / 100), latencies.getLast());
        }
        if (mode.equals("blocked_water") || mode.equals("sealed_water")) {
            int flowing = 0, sealed = 0, dry = 0;
            for (int i = 0; i < COUNT; i++) {
                var below = home(i).below(3);
                if (level.isWaterAt(below)) flowing++;
                if (level.getBlockState(below).is(Blocks.STONE)) sealed++;
                var maid = workers.get(i);
                if (!maid.isInWater() && items(maid, Items.BUCKET) == 4 && items(maid, Items.WATER_BUCKET) == 0) dry++;
            }
            System.out.printf(Locale.ROOT, "TLM_METRIC %s waterBelow=%d sealedBelow=%d dry=%d%n", mode, flowing, sealed, dry);
            ok &= dry == COUNT && (mode.equals("sealed_water") ? sealed == COUNT : flowing == COUNT);
        }
        for (int i = 0; i < COUNT; i++) {
            var m = workers.get(i);
            if (mode.equals("gear_idle")) {
                ok &= m.getMaidBauble().copyToList().stream().filter(s -> s.is(InitItems.FALL_PROTECT_BAUBLE)).count() == 30;
            }
            if (mode.startsWith("wire_")) {
                int moved = items(m, Items.DIAMOND);
                var barrel = (Container) level.getBlockEntity(home(i).east());
                boolean full = mode.equals("wire_full"), accepting = mode.equals("wire_move");
                int retained = barrel.countItem(full ? Items.DIAMOND : Items.STONE);
                if (i == 0 || moved != (accepting ? 30 : 0)) System.out.printf(
                        "TLM_METRIC %s events=%d peak=%d maid=%d diamonds=%d retained=%d%n",
                        mode, wireCalls, wirePeak, i, moved, retained);
                ok &= wireCalls == 30 * COUNT && moved == (accepting ? 30 : 0) && retained == (accepting ? 26 : 27) * 64
                        && (!accepting || barrel.getItem(0).isEmpty()) && m.getMainHandItem().isEmpty() && m.getOffhandItem().isEmpty();
                barrel.clearContent();
            }
            if (mode.startsWith("dairy_")) {
                int milk = items(m, Items.MILK_BUCKET);
                int empty = items(m, Items.BUCKET);
                if (i == 0 || milk + empty != 4) System.out.println("TLM_METRIC " + mode + " milk=" + milk + " empty=" + empty
                        + " hands=" + m.getMainHandItem().getItem() + "," + m.getOffhandItem().getItem());
                ok &= milk == (mode.equals("dairy_empty") ? 0 : 4) && milk + empty == 4;
            }
            if (mode.equals("herd_guard")) ok &= m.getMainHandItem().is(Items.IRON_SWORD) && m.getMainHandItem().getDamageValue() == 0;
            if (mode.endsWith("_ground") && !mode.equals("spore_ground") && !beds(mode)) {
                int expected = mode.equals("pack_ground") ? 112 : mode.equals("wide_ground") ? 128 : 16;
                ok &= m.getMaidInv().copyToList().stream().mapToInt(ItemStack::getCount).sum() == expected;
            }
            if (mode.startsWith("craft_")) {
                int blocks = items(m, Items.DIAMOND_BLOCK);
                int loose = items(m, Items.DIAMOND);
                int expected = mode.equals("craft_reserved") ? 0 : mode.equals("craft_blocked") ? 9 : 300;
                int initial = mode.equals("craft_reserved") ? 64 : 4 * 27 * 64;
                ok &= blocks == expected && loose + 9 * blocks == initial
                        && items(m, Items.STONE) == (m.getAvailableBackpackInv().size() - 5) * 64;
                if (i == 0 || blocks != expected) System.out.println("TLM_METRIC " + mode + " blocks=" + blocks + " loose=" + loose + " ticks=" + m.tickCount);
            }
            if (mode.endsWith("_water")) ok &= level.getBlockState(home(i).below(2)).is(Blocks.WATER)
                    && m.getMaidInv().copyToList().getFirst().getCount() == 4;
            if (mode.equals("densefield")) ok &= level.getBlockState(home(i)).is(Blocks.WHEAT)
                    && m.getMaidInv().copyToList().getFirst().getCount() == 64;
            if (mode.equals("pantry_idle") || mode.startsWith("chef_")) {
                var work = m.getTaskManager().cooking();
                if (!"need_food".equals(work.status(1)) || work.busy()) {
                    ok = false;
                    System.out.println("TLM_PROBE unexpected kitchen " + i + " " + work.status(1));
                }
            }
            if (mode.startsWith("feed_")) {
                ok &= m.getOwner() == diners.get(i) && diners.get(i).getFoodData().getFoodLevel() == (mode.equals("feed_idle") ? 20 : 12);
            }
            if (mode.startsWith("chef_") || mode.equals("tables_idle") || mode.equals("shared_kitchen") || mode.startsWith("feed_")
                    || mode.endsWith("_mixed") || mode.equals("furnace_active") || mode.equals("pantry_idle")) {
                var stock = new ArrayList<ItemStack>();
                com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe.preview(m, stock);
                if (stock.size() != 108 || stock.stream().anyMatch(s -> s.getCount() != 1)) throw new AssertionError("Stock changed " + stock.size());
            }
            if (mode.equals("tank_blocked_mixed")) {
                ok &= m.getBackpackManager().getTankData().getDataAccess().get(0) == 1000
                        && items(m, Items.MILK_BUCKET) == 1 && items(m, Items.LAVA_BUCKET) == 1 && items(m, Items.BUCKET) == 0;
            }
            if (mode.equals("tank_mixed")) ok &= m.getBackpackManager().getTankData().getDataAccess().get(0) == 0;
            if (mode.equals("furnace_idle") || mode.equals("furnace_mixed")) ok &= m.getBackpackManager().getFurnaceData().isEmpty();
            if (mode.equals("furnace_active")) {
                var furnace = m.getBackpackManager().getFurnaceData();
                var bag = m.getMaidInv().copyToList();
                int iron = bag.stream().filter(s -> s.is(Items.IRON_INGOT)).mapToInt(ItemStack::getCount).sum();
                int coal = bag.stream().filter(s -> s.is(Items.COAL)).mapToInt(ItemStack::getCount).sum();
                ok &= iron == 14 && coal == 1 && furnace.getItem(0).is(Items.RAW_IRON)
                        && furnace.getItem(0).getCount() == 18 && furnace.getItem(1).isEmpty() && furnace.getItem(2).isEmpty();
                if (i == 0) System.out.println("TLM_METRIC furnace_active ingots=" + iron + " raw=" + furnace.getItem(0).getCount() + " coal=" + coal);
            }
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "TLM_METRIC peak %s p999=%.4fms max=%.4fms%n",
                mode, times[999 * times.length / 1000] / 1e6, times[times.length - 1] / 1e6);
        System.out.printf(Locale.ROOT, "TLM_PROBE %s mode=%s maids=%d range=%d ticks=%d chunkDelta=%d wheat=%d pending=%d ripe=%d boxes=%d cows=%d p50=%.4fms p95=%.4fms p99=%.4fms%n",
                ok ? "PASS" : "FAIL", mode, workers.size(), workers.getFirst().getHomeRadius(), times.length, delta, wheat, pending, ripe,
                boxes, herd.size(), times[times.length / 2] / 1e6, times[95 * times.length / 100] / 1e6, times[99 * times.length / 100] / 1e6);
        String previous = mode;
        mode = null;
        workers.forEach(Entity::discard);
        workers.clear();
        herd.forEach(Entity::discard);
        herd.clear();
        diners.clear();
        for (int i = 0; i < COUNT; i++) {
            var p = home(i);
            if (previous.equals("draw_sealed") || enclosed(previous)) {
                var target = target(previous, p);
                level.setBlockAndUpdate(target.above(), Blocks.AIR.defaultBlockState());
                wall(level, target, previous, true);
            }
            if (previous.equals("beds_ground")) {
                var crop = bed(previous, i);
                level.setBlockAndUpdate(crop, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(crop.below(), Blocks.STONE.defaultBlockState());
            }
            if (previous.startsWith("tap_") || previous.startsWith("draw_")) {
                for (var here : List.of(p.east(), p.west(), p.east(2), p.west(2))) {
                    level.setBlockAndUpdate(here.above(), Blocks.AIR.defaultBlockState());
                }
            }
            if (previous.equals("densefield") || previous.endsWith("_water")) {
                for (var cell : BlockPos.betweenClosed(p.offset(-5, 0, -5), p.offset(5, 0, 5))) {
                    level.setBlock(cell, Blocks.AIR.defaultBlockState(), 2);
                    level.setBlock(cell.below(), Blocks.STONE.defaultBlockState(), 2);
                    level.setBlock(cell.below(2), Blocks.STONE.defaultBlockState(), 2);
                    if (previous.equals("sealed_water")) level.setBlock(cell.below(3), Blocks.AIR.defaultBlockState(), 2);
                }
            }
            for (var pos : List.of(p.east(), p.north(), p.west())) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(p.east().below(), Blocks.STONE.defaultBlockState());
            if (previous.startsWith("chef_") || previous.equals("pantry_idle") || previous.equals("shared_kitchen")) level.setBlockAndUpdate(p.west().below(), Blocks.STONE.defaultBlockState());
        }
        MaidConfig.MAID_WORK_RANGE.set(12);
        MaidConfig.FEED_ANIMAL_MAX_NUMBER.set(50);
    }
}
