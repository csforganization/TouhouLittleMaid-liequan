package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.admin.AdminSettings;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.block.BlockAltar;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityAltar;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityMaidBeacon;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipeSerializer;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemRecallBell;
import com.github.tartaricacid.touhoulittlemaid.network.message.StorageAndTakePowerPackage;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Dedicated server only. Inputs go through normal item and altar use; each trial gets a new site. */
public final class AltarDomainProbe implements DedicatedServerModInitializer {
    public static int syncRequests, pickupEvents;
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;
    private static final List<Item> MATERIAL = List.of(Items.STICK, Items.CLOCK, Items.COMPASS, Items.SUGAR,
            Items.SPONGE, Items.FEATHER, Items.STRING, Items.CLOCK, Items.CLOCK, Items.FURNACE);

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_full_cost").requires(source -> source.getEntity() == null).executes(ctx -> {
                    try {
                        var level = ctx.getSource().getLevel();
                        inspect(level);
                        checkLimits(level);
                        prices(level);
                        filling(level);
                        beacon(level);
                        bell(level);
                        check(update(5, 7.25) && ServerConfig.playerPowerLimit() == 7.25f, "last edit");
                        System.out.println("TLM_PROBE PASS six full costs and recall at current player limit");
                    } catch (Throwable failure) {
                        failure.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + failure);
                    }
                    return 1;
                })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_read_cost").requires(source -> source.getEntity() == null).executes(ctx -> {
                    try {
                        check(ServerConfig.playerPowerLimit() == 7.25f && !update(5, 1)
                                && ServerConfig.playerPowerLimit() == 7.25f, "restart after rapid edits");
                        System.out.println("TLM_PROBE PASS restarted at 7.25 and stale write rejected");
                    } catch (Exception | AssertionError failure) {
                        System.out.println("TLM_PROBE FAIL " + failure);
                    }
                    return 1;
                })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_domain").requires(source -> source.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    int y = BlockPos.containing(ctx.getSource().getPosition()).getY();
                    inspect(level);
                    trial(level, y, (y - 80) / 10);
                    return 1;
                })));
    }

    private static void inspect(ServerLevel level) {
        int base = 0;
        for (var holder : level.recipeAccess().getRecipes()) {
            if (!(holder.value() instanceof AltarRecipe recipe)) continue;
            var key = holder.id().identifier();
            if (key.getNamespace().equals("domain")) {
                System.out.println("TLM_CUSTOM " + key.getPath() + " " + recipe.getIngredients().size() + " " + recipe.getPower());
            } else base++;
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
            try {
                AltarRecipeSerializer.STREAM_CODEC.encode(buffer, recipe);
                var copy = AltarRecipeSerializer.STREAM_CODEC.decode(buffer);
                if (buffer.isReadable() || !copy.cost().equals(recipe.cost()) || copy.getPower() != recipe.getPower()
                        || !copy.getIngredients().equals(recipe.getIngredients()) || !copy.getEntityType().equals(recipe.getEntityType())
                        || !copy.getLangKey().equals(recipe.getLangKey()) || !ItemStack.matches(copy.getResult().create(), recipe.getResult().create())) {
                    throw new IllegalStateException("Recipe roundtrip changed " + key);
                }
            } finally {
                buffer.release();
            }
        }
        System.out.println("TLM_BASE " + base);
    }

    private static BlockHitResult hit(BlockPos pos) {
        return new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
    }

    private static void click(ServerLevel level, FakePlayer player, BlockPos pos) {
        var state = level.getBlockState(pos);
        ((BlockAltar) state.getBlock()).useItemOn(player.getMainHandItem(), state, level, pos, player, HAND, hit(pos));
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static float balance(FakePlayer player) {
        return ((AttachmentTarget) player).getAttached(InitDataAttachment.POWER_NUM).get();
    }

    private static void set(FakePlayer player, float amount) {
        ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(amount));
    }

    private static boolean update(double original, double next) throws ReflectiveOperationException {
        var save = AdminSettings.class.getDeclaredMethod("save", Map.class, Map.class);
        save.setAccessible(true);
        return (boolean) save.invoke(null, Map.of("power_limit", original), Map.of("power_limit", next));
    }

    private static void checkLimits(ServerLevel level) throws Exception {
        var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "ServerLimit"));
        var other = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "AddonLimit"));
        PowerAttachment.setMaximum(other, 8);
        set(other, 7.75f);
        double current = 5;
        check(PowerAttachment.maximum(player) == 5, "initial limit");
        for (double bad : new double[]{0, -2, 0.009, 1000.001, Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY}) {
            check(!update(5, bad) && ServerConfig.playerPowerLimit() == 5, "bad setting " + bad);
        }
        var limits = new double[]{1000, 0.01, 2.5, 5};
        for (int i = 0; i < 32; i++) {
            double next = limits[i % limits.length];
            check(update(current, next), "fresh update " + next + " at " + i);
            check(!update(current, 1), "stale update " + next + " at " + i);
            float cap = (float) next;
            check(PowerAttachment.maximum(player) == cap && PowerAttachment.maximum(other) == 8
                    && balance(other) == 7.75f, "unexpected limit " + next);
            var points = new PowerAttachment(0);
            points.add(2000);
            check(points.get() == cap, "default add");
            points.set(2000);
            check(points.get() == cap, "default set");
            set(player, Math.nextUp(cap));
            PowerAttachment.enforceMaximum(player);
            check(balance(player) == cap, "excess balance");
            var old = ((AttachmentTarget) player).getAttached(InitDataAttachment.POWER_NUM);
            PowerAttachment.enforceMaximum(player);
            check(old == ((AttachmentTarget) player).getAttached(InitDataAttachment.POWER_NUM), "unnecessary rewrite");
            for (var holder : level.recipeAccess().getRecipes()) {
                if (holder.value() instanceof AltarRecipe recipe && recipe.cost().full()) {
                    check(recipe.getPower() == cap && recipe.cost().resolve(player) == cap
                            && recipe.cost().resolve(other) == 8, "price not live");
                }
            }
            current = next;
        }
        System.out.println("TLM_PRICE PASS global limit bounds, stale page, normal balance unchanged, private overrides retained");
        System.out.println("TLM_PROBE CHECK 32 rapid OP writes accepted and 32 stale writes rejected");
    }

    private static void prices(ServerLevel level) throws Exception {
        // Use the original six posts, a real activation, and normal hand clicks, including rejection and withdrawal.
        var first = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "SixPostsA"));
        var other = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "SixPostsB"));
        check(!first.isCreative() && !other.isCreative(), "creative");
        var tool = new ItemStack(InitItems.HAKUREI_GOHEI);
        first.setItemInHand(HAND, tool);
        tool.useOn(new UseOnContext(first, HAND, hit(new BlockPos(8, 83, 4))));
        var posts = ((BlockEntityAltar) level.getBlockEntity(new BlockPos(4, 82, 6))).getCanPlaceItemPosList().getData();
        check(posts.size() == 6, "activation");
        var area = new AABB(0, 80, 0, 16, 88, 16);
        var targets = List.of(InitItems.IBUKI_GOURD, InitItems.MINI_HAKKERO, InitItems.ALICE_DOLL,
                InitItems.INVENTORY_ASTROLABE, InitItems.SCARLET_CHEF_HAT, InitItems.RECALL_BELL);
        var inputs = List.of("heart_of_the_sea nautilus_shell sponge pumpkin cauldron hopper",
                "netherite_ingot blaze_rod fire_charge blast_furnace crying_obsidian comparator",
                "totem_of_undying armor_stand string red_wool observer crafter",
                "recovery_compass shulker_shell ender_eye lodestone amethyst_block hopper",
                "heavy_core white_wool kaleidoscope_cookery:kitchen_shovel enchanted_golden_apple netherite_block nether_star",
                "recovery_compass bell echo_shard ender_eye ghast_tear nether_star");
        var substitutes = List.of(Items.PRISMARINE_CRYSTALS, Items.NETHERITE_SCRAP, Items.GOLD_INGOT,
                Items.COMPASS, Items.IRON_BLOCK, Items.COMPASS);
        int trials = 0;
        for (float limit : new float[]{5, 8, 2.5f}) {
            check(update(ServerConfig.playerPowerLimit(), limit), "server cap save");
            check(PowerAttachment.maximum(first) == limit && PowerAttachment.maximum(other) == limit, "server cap");
            for (int i = 0; i < targets.size(); i++) {
                var target = targets.get(i);
                var items = java.util.Arrays.stream(inputs.get(i).split(" ")).map(key -> BuiltInRegistries.ITEM
                        .getOptional(Identifier.parse(key)).orElseThrow()).toList();
                set(first, limit);
                var last = posts.getFirst();
                for (int n = 5; n >= 0; n--) {
                    first.setItemInHand(HAND, new ItemStack(n == 0 ? substitutes.get(i) : items.get(n)));
                    click(level, first, posts.get(n));
                    check(first.getMainHandItem().isEmpty(), "deposit " + n);
                }
                check(balance(first) == limit && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "wrong material " + i);
                click(level, first, last);
                check(first.getInventory().countItem(substitutes.get(i)) > 0, "withdrawal");
                first.getInventory().clearContent();
                float shortfall = limit == 8 ? 5 : Math.nextDown(limit);
                set(first, shortfall);
                first.setItemInHand(HAND, new ItemStack(items.getFirst()));
                click(level, first, last);
                check(balance(first) == shortfall && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "underpaid " + target);
                for (int n = 0; n < 6; n++) {
                    var held = ((BlockEntityAltar) level.getBlockEntity(posts.get(n))).getStorageItem();
                    check(held.is(items.get(n)) && held.getCount() == 1, "lost material " + target + " column " + n);
                }
                click(level, first, last);
                check(first.getInventory().countItem(items.getFirst()) == 1, "failed to retrieve " + i);
                first.getInventory().clearContent();
                set(first, limit);
                first.setItemInHand(HAND, new ItemStack(items.getFirst()));
                click(level, first, last);
                var output = level.getEntitiesOfClass(ItemEntity.class, area);
                check(output.size() == 1 && output.getFirst().getItem().is(target) && output.getFirst().getItem().getCount() == 1,
                        "output " + target + " " + output);
                check(balance(first) == 0 && posts.stream().allMatch(pos -> ((BlockEntityAltar) level.getBlockEntity(pos))
                        .getStorageItem().isEmpty()), "payment " + target);
                output.getFirst().discard();
                trials++;
                System.out.println("TLM_PRICE " + target + " cap=" + limit + " wrong, short=" + shortfall + ", success=0");
            }
        }
        check(trials == 18 && update(2.5, 5), "incomplete");
        oldAstrolabe(level, area, posts);
        // Two players may contribute to one altar. Only the last one should be checked and billed.
        PowerAttachment.setMaximum(first, 8);
        set(first, 8);
        PowerAttachment.setMaximum(other, 2.5f);
        set(other, 2.5f);
        var offerings = List.of(Items.HEART_OF_THE_SEA, Items.NAUTILUS_SHELL, Items.SPONGE,
                Items.PUMPKIN, Items.CAULDRON, Items.HOPPER);
        for (int i = 0; i < posts.size(); i++) {
            var actor = i == posts.size() - 1 ? other : first;
            actor.setItemInHand(HAND, new ItemStack(offerings.get(i)));
            click(level, actor, posts.get(i));
        }
        var output = level.getEntitiesOfClass(ItemEntity.class, area);
        check(balance(first) == 8 && balance(other) == 0 && output.size() == 1
                && output.getFirst().getItem().is(InitItems.IBUKI_GOURD), "mixed owner payment");
        output.getFirst().discard();
        System.out.println("TLM_PRICE PASS shared altar, five posts by 8 P player, last post by 2.5 P player: 8 and 0");
        // A numeric price of 5 remains fixed, even at a different limit.
        PowerAttachment.setMaximum(first, 8);
        check(com.github.tartaricacid.touhoulittlemaid.crafting.AltarPower.fixed(5).resolve(first) == 5, "changed fixed 5");
        check(com.github.tartaricacid.touhoulittlemaid.crafting.AltarPower.FULL.resolve(first) == 8, "frozen cap");
        PowerAttachment.setMaximum(first, 5);
        check(PowerAttachment.maximum(first) == 5, "reset");
    }

    private static void oldAstrolabe(ServerLevel level, AABB area, List<BlockPos> posts) {
        // A player still following the old recipe must get back both filled carriers unchanged.
        var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "OldAstrolabe"));
        set(player, 5);
        var box = new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace("blue_shulker_box")).orElseThrow());
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(ItemStack.EMPTY,
                new ItemStack(Items.DIAMOND, 29), ItemStack.EMPTY, new ItemStack(Items.BOOK, 3))));
        var bag = new ItemStack(Items.BUNDLE);
        var cargo = new BundleContents.Mutable(BundleContents.EMPTY);
        check(cargo.tryInsert(new ItemStack(Items.EMERALD, 23)) == 23, "bundle setup");
        bag.set(DataComponents.BUNDLE_CONTENTS, cargo.toImmutable());
        var old = List.of(box, bag, new ItemStack(InitItems.WIRELESS_IO), new ItemStack(Items.DISPENSER),
                new ItemStack(Items.CRYING_OBSIDIAN), new ItemStack(Items.REDSTONE_BLOCK));
        for (int i = 0; i < old.size(); i++) {
            player.setItemInHand(HAND, old.get(i).copy());
            click(level, player, posts.get(i));
            check(player.getMainHandItem().isEmpty(), "old input not placed " + i);
        }
        check(balance(player) == 5 && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "legacy recipe still active");
        player.setShiftKeyDown(true);
        for (int i = 0; i < old.size(); i++) {
            var before = ((BlockEntityAltar) level.getBlockEntity(posts.get(i))).getStorageItem();
            check(ItemStack.matches(before, old.get(i)), "offering changed " + i);
            click(level, player, posts.get(i));
        }
        var inventory = player.getInventory().getNonEquipmentItems();
        for (var stack : old) {
            check(inventory.stream().filter(found -> ItemStack.matches(stack, found)).count() == 1, "return " + stack);
        }
        check(balance(player) == 5 && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "unexpected cost or drops");
        System.out.println("TLM_PRICE PASS obsolete astrolabe: filled blue shulker, bundle and all components returned once");
    }

    private static void filling(ServerLevel level) {
        var owner = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "PowerPickup"));
        for (float limit : new float[]{2.5f, 5, 8, 12, 25, 50, 100, 1000}) {
            var test = new PowerAttachment(0);
            int n = Math.round(limit * 100);
            for (int i = 0; i < n; i++) {
                check(test.get() < limit && test.collect(1, limit) == 0, "early cap or XP " + limit + " " + i);
            }
            check(test.get() == limit && test.collect(4, limit) == 4, "not full " + test.get());
            test.set(0);
            for (int i = 0; i < n / 10; i++) test.add(0.1f, limit);
            check(test.get() == limit, "fractional command " + test.get());
        }
        PowerAttachment.setMaximum(owner, 8);
        set(owner, 7.95f);
        syncRequests = pickupEvents = 0;
        int xp = owner.totalExperience;
        var drop = new EntityPowerPoint(level, 7, 81, 7, 9);
        check(level.addFreshEntity(drop), "spawn");
        owner.takeXpDelay = 0;
        drop.playerTouch(owner);
        check(drop.isRemoved() && balance(owner) == 8 && owner.totalExperience == xp + 1, "pickup " + owner.totalExperience);
        check(syncRequests == 1 && pickupEvents == 1 && owner.takeXpDelay == 2, "partial pickup sync");
        for (float limit : new float[]{8, 2.5f, 5}) {
            PowerAttachment.setMaximum(owner, limit);
            set(owner, limit);
            int rewrites = 0;
            xp = owner.totalExperience;
            syncRequests = pickupEvents = 0;
            for (int i = 0; i < 64; i++) {
                var orb = new EntityPowerPoint(level, 7, 81, 7, 13);
                check(level.addFreshEntity(orb), "full pickup spawn");
                var before = ((AttachmentTarget) owner).getAttached(InitDataAttachment.POWER_NUM);
                orb.playerTouch(owner);
                check(!orb.isRemoved() && owner.takeXpDelay == 2 && pickupEvents == i, "bypassed pickup delay");
                owner.takeXpDelay = 0;
                orb.playerTouch(owner);
                check(orb.isRemoved() && owner.takeXpDelay == 2 && balance(owner) == limit, "full pickup");
                if (before != ((AttachmentTarget) owner).getAttached(InitDataAttachment.POWER_NUM)) rewrites++;
            }
            int earned = owner.totalExperience - xp;
            System.out.printf("TLM_PRICE full pickups cap=%s events=%d XP=%d replacements=%d syncCalls=%d%n",
                    limit, pickupEvents, earned, rewrites, syncRequests);
            check(earned == 192 && pickupEvents == 64 && rewrites == 0 && syncRequests == 0, "redundant full pickup sync " + limit);
        }
        PowerAttachment.setMaximum(owner, 2.5f);
        check(balance(owner) == 2.5f, "lower cap did not clamp balance");
        PowerAttachment.setMaximum(owner, 8);
        check(balance(owner) == 2.5f, "raising the limit granted power");
        for (float bad : new float[]{Float.NaN, -1, 0, Float.POSITIVE_INFINITY}) {
            try {
                PowerAttachment.setMaximum(owner, bad);
                throw new AssertionError("accepted invalid cap " + bad);
            } catch (IllegalArgumentException expected) {
                check(PowerAttachment.maximum(owner) == 8 && balance(owner) == 2.5f, "bad update");
            }
        }
        System.out.println("TLM_PRICE PASS exact cent pickups and adds through 1000 P, partial overflow XP and isolated cap changes");
    }

    private static void beacon(ServerLevel level) throws Exception {
        var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "BeaconPower"));
        var pos = new BlockPos(13, 81, 13);
        var base = InitBlocks.MAID_BEACON.defaultBlockState();
        check(level.setBlockAndUpdate(pos, base), "beacon stand");
        InitBlocks.MAID_BEACON.setPlacedBy(level, pos, base, player, new ItemStack(InitItems.MAID_BEACON));
        var beacon = (BlockEntityMaidBeacon) level.getBlockEntity(pos.above());
        check(beacon != null, "beacon lamp missing");
        var take = StorageAndTakePowerPackage.class.getDeclaredMethod("takeLogic", float.class,
                PowerAttachment.class, BlockEntityMaidBeacon.class, float.class);
        var store = StorageAndTakePowerPackage.class.getDeclaredMethod("storageLogic", float.class,
                PowerAttachment.class, BlockEntityMaidBeacon.class);
        take.setAccessible(true);
        store.setAccessible(true);
        for (float limit : new float[]{2.5f, 5, 8}) {
            PowerAttachment.setMaximum(player, limit);
            var points = new PowerAttachment(limit - 0.25f);
            beacon.setStoragePower(3);
            take.invoke(null, 1f, points, beacon, PowerAttachment.maximum(player));
            check(points.get() == limit && beacon.getStoragePower() == 2.75f, "lost partial withdrawal " + limit);
            take.invoke(null, 1f, points, beacon, PowerAttachment.maximum(player));
            check(points.get() == limit && beacon.getStoragePower() == 2.75f, "charged while full " + limit);
            store.invoke(null, 1f, points, beacon);
            check(points.get() == limit - 1 && beacon.getStoragePower() == 3.75f, "deposit " + limit);
            take.invoke(null, 1f, points, beacon, PowerAttachment.maximum(player));
            check(points.get() == limit && beacon.getStoragePower() == 2.75f, "failed round trip " + limit);
            float over = beacon.getMaxStorage() + 1;
            beacon.setStoragePower(over);
            store.invoke(null, 1f, points, beacon);
            check(points.get() == limit && beacon.getStoragePower() == over, "reversed transfer above capacity");
        }
        level.removeBlock(pos.above(), false);
        level.removeBlock(pos, false);
        System.out.println("TLM_PRICE PASS beacon storage: 2.5, 5, 8 P, partial top-up, no drain when full, no reverse transfers");
    }

    private static void bell(ServerLevel level) throws Exception {
        var owner = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "BellOwner"));
        var archive = MaidArchive.get(level);
        var recall = MaidArchive.class.getDeclaredMethod("recall", ServerPlayer.class, MaidArchive.Entry.class, ItemRecallBell.Use.class);
        recall.setAccessible(true);
        for (var hand : InteractionHand.values()) {
            var maid = new EntityMaid(level);
            maid.setOwnerReference(EntityReference.of(owner.getUUID()));
            maid.snapTo(4.5, 81, 5.5, 0, 0);
            check(level.addFreshEntity(maid), "maid");
            archive.track(maid, false);
            var entry = archive.find(maid.getUUID());
            var item = new ItemStack(InitItems.RECALL_BELL);
            owner.setItemInHand(hand, item);
            var bell = new ItemRecallBell.Use(hand, item);
            PowerAttachment.setMaximum(owner, 5);
            for (float value : new float[]{0, 4.99f, Math.nextDown(5f), Float.NaN, Float.POSITIVE_INFINITY}) {
                set(owner, value);
                check(recall.invoke(archive, owner, entry, bell) == MaidArchive.Result.NO_POWER
                        && Float.compare(balance(owner), value) == 0 && bell.heldBy(owner)
                        && !maid.isRemoved() && archive.find(maid.getUUID()).equals(entry), "unpaid bell " + value);
            }
            set(owner, 5);
            PowerAttachment.setMaximum(owner, 8);
            check(recall.invoke(archive, owner, entry, bell) == MaidArchive.Result.NO_POWER
                    && balance(owner) == 5 && bell.heldBy(owner), "limit raised");
            float limit = hand == HAND ? 8 : 2.5f;
            PowerAttachment.setMaximum(owner, limit);
            set(owner, limit);
            check(recall.invoke(archive, owner, entry, bell) == MaidArchive.Result.SUCCESS && balance(owner) == 0
                    && owner.getItemInHand(hand).is(InitItems.PHOTO) && maid.isRemoved(), "owner exchange " + hand);
            set(owner, limit);
            check(recall.invoke(archive, owner, entry, bell) == MaidArchive.Result.CHANGED
                    && balance(owner) == limit, "duplicate charge " + hand);
            owner.setItemInHand(hand, ItemStack.EMPTY);
        }
        var adminMaid = new EntityMaid(level);
        adminMaid.setOwnerReference(EntityReference.of(UUID.randomUUID()));
        adminMaid.snapTo(5.5, 81, 5.5, 0, 0);
        check(level.addFreshEntity(adminMaid), "admin maid");
        archive.track(adminMaid, false);
        set(owner, 0.4f);
        check(recall.invoke(archive, owner, archive.find(adminMaid.getUUID()), null) == MaidArchive.Result.SUCCESS
                && balance(owner) == 0.4f && owner.getMainHandItem().is(InitItems.PHOTO), "admin recall was charged");
        System.out.println("TLM_PRICE Bell, both hands, invalid and short balance, cap change, duplicate confirmation, free management PASS");
    }

    private static void trial(ServerLevel level, int y, int index) {
        var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "Domain" + index));
        if (player.isCreative()) throw new IllegalStateException("Creative test player");
        var tool = new ItemStack(InitItems.HAKUREI_GOHEI);
        player.setItemInHand(HAND, tool);
        tool.useOn(new UseOnContext(player, HAND, hit(new BlockPos(8, y + 3, 4))));
        var posts = ((BlockEntityAltar) level.getBlockEntity(new BlockPos(4, y + 2, 6))).getCanPlaceItemPosList().getData();
        if (posts.size() != 6) throw new IllegalStateException("Not six posts");
        var target = (AttachmentTarget) player;
        if (index >= 10) {
            float limit = index == 12 || index == 13 ? 2.5f : 8;
            PowerAttachment.setMaximum(player, limit);
            set(player, index == 14 ? 5 : limit);
        } else {
            set(player, 4.5f);
        }
        int count = index == 4 || index == 6 ? 6 : index == 9 ? 2 : 1;
        for (int i = 0; i < count; i++) {
            var input = index >= 10 ? Items.SEA_PICKLE :
                    index == 9 && i == 0 ? InitItems.MAID_BACKPACK_MIDDLE : MATERIAL.get(index);
            player.setItemInHand(HAND, new ItemStack(input));
            click(level, player, posts.get(i));
            if (!player.getMainHandItem().isEmpty()) throw new IllegalStateException("Not deposited");
        }
        if (index == 0) click(level, player, posts.getFirst());
        var stored = posts.stream().map(p -> ((BlockEntityAltar) level.getBlockEntity(p)).getStorageItem())
                .filter(s -> !s.isEmpty()).mapToInt(ItemStack::getCount).sum();
        var output = level.getEntitiesOfClass(ItemEntity.class, new AABB(0, y, 0, 16, y + 8, 16)).stream()
                .map(ItemEntity::getItem).map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()) + "*" + s.getCount()).toList();
        System.out.println("TLM_DOMAIN " + index + " power=" + target.getAttached(InitDataAttachment.POWER_NUM).get()
                + " stored=" + stored + " returned=" + player.getInventory().countItem(Items.STICK) + " result=" + output);
    }
}
