package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityGarageKit;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityShrine;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityStatue;
import com.github.tartaricacid.touhoulittlemaid.data.ChatTokensAttachment;
import com.github.tartaricacid.touhoulittlemaid.data.MaidNumAttachment;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.combat.MaidCombatResponsePolicy;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.FurnaceBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.data.StatsData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemBoardState;
import com.github.tartaricacid.touhoulittlemaid.item.ItemFilm;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.github.tartaricacid.touhoulittlemaid.world.backups.MaidBackupsManager;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.DecoratedPotBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.PlayerDataStorage;

import java.util.List;
import java.util.UUID;

/** Compiled against the unmodified 1.0.24 jar only. Everything here is disposable test data. */
public final class LegacyWorldWriter implements DedicatedServerModInitializer {
    private static final UUID OWNER = LegacyRegistries.ownerId();
    private static final UUID SECOND = new UUID(1, 801);
    private static final String NS = "touhou_little_maid:";

    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_migration_source").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        setup(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS old-world");
                        return 1;
                    } catch (Throwable t) {
                        t.printStackTrace();
                        System.out.println("TLM_PROBE FAIL old-world");
                        return 0;
                    }
                })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_migration_death").requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    var killed = maid(level, 10, "tank");
                    killed.snapTo(13.5, 80, 2.5, 0, 0);
                    if (!level.addFreshEntity(killed)) throw new AssertionError();
                    killed.kill(level);
                    for (var e : level.getAllEntities()) {
                        if (e instanceof net.minecraft.world.entity.ExperienceOrb) e.discard();
                    }
                    System.out.println("TLM_PROBE PASS old-death " + killed.isDeadOrDying() + " " + killed.isRemoved());
                    return 1;
                })));
    }

    private static EntityMaid maid(ServerLevel level, int n, String bag) {
        var maid = new EntityMaid(level);
        maid.setUUID(new UUID(2, n));
        maid.setOwnerReference(EntityReference.of(n == 3 || n == 9 ? SECOND : OWNER));
        maid.snapTo(4.5, 80, 4.5, 0, 0);
        maid.setNoAi(true);
        maid.setPickup(false);
        maid.setNoGravity(true);
        maid.setPersistenceRequired();
        maid.setCustomName(Component.literal("青梅🍵"));
        maid.setModelId("touhou_little_maid:kirisame_marisa");
        maid.setSoundPackId("fixture_voice");
        var chat = maid.getAiChatManager();
        chat.ownerName = n == 3 || n == 9 ? "Guest" : "OldPlayer";
        chat.customSetting = "fixture-" + n;
        chat.addUserHistory("seed-" + n);
        chat.addAssistantHistory("reply-" + n);
        maid.setIsYsmModel(true);
        maid.setYsmModelId("fixture.model");
        maid.setYsmModelTexture("fixture.png");
        maid.setYsmModelName("青梅");
        maid.setTask(TaskManager.findTask(Identifier.parse(NS + "farm")).orElseThrow());
        ((AttachmentTarget) maid).setAttached(InitDataAttachment.STATS, new StatsData(13, 76, 120 + n, true));
        var wins = ((AttachmentTarget) maid).getAttachedOrCreate(InitDataAttachment.GAME);
        ((AttachmentTarget) maid).setAttached(InitDataAttachment.GAME, wins.withIncreasedWinCount("cchess"));
        var cfg = ((AttachmentTarget) maid).getAttachedOrCreate(InitDataAttachment.CONFIG);
        ((AttachmentTarget) maid).setAttached(InitDataAttachment.CONFIG, cfg.setCombatResponsePolicy(MaidCombatResponsePolicy.SELF_DEFENSE)
                .setTableFoodAllowed(false));
        maid.setMaidBackpackType(BackpackManager.findBackpack(Identifier.parse(NS + bag)).orElseThrow());
        if (maid.getBackpackData() instanceof FurnaceBackpackData oven) {
            oven.setItem(1, new ItemStack(Items.COAL, 4));
            oven.setItem(2, new ItemStack(Items.GOLD_INGOT, n));
            if (n == 5) {
                oven.getDataAccess().set(0, 93);
                oven.getDataAccess().set(2, 72);
                oven.getDataAccess().set(3, 200);
            }
        }
        if (maid.getBackpackData() instanceof TankBackpackData tank) {
            tank.getTank().variant = FluidVariant.of(Fluids.WATER);
            tank.getTank().amount = 162013;
            tank.setItem(1, new ItemStack(Items.FLINT));
        }
        var gems = new ItemStack(Items.DIAMOND, n + 2);
        gems.set(DataComponents.CUSTOM_NAME, Component.literal("旧世界 " + n));
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 2, gems);
        var tomato = Identifier.parse("farmersdelight:tomato");
        if (n == 6 && net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(tomato)) {
            var crop = new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(tomato), 9);
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 8, crop);
        }
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 35, new ItemStack(Items.IRON_INGOT, 14));
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 2, new ItemStack(InitItems.MUTE_BAUBLE));
        ItemsUtil.setStackInSlot(maid.getItemManager().getTaskInv(), 8, new ItemStack(Items.WHEAT_SEEDS, 7));
        ItemsUtil.setStackInSlot(maid.getItemManager().getHideInv(), 0, new ItemStack(Items.BREAD, 5));
        maid.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_HOE));
        maid.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
        return maid;
    }

    private static ItemStack store(EntityMaid maid, boolean slab) {
        var item = new ItemStack(slab ? InitItems.SMART_SLAB_HAS_MAID : InitItems.PHOTO);
        MaidItemStorageHelper.saveMaid(item, maid, tag -> {});
        return item;
    }

    private static ItemStack box(ItemStack item) {
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                new ItemStack(Items.APPLE, 3), ItemStack.EMPTY, item)));
        return box;
    }

    private static ItemStack bundle(ItemStack item) {
        var bundle = new ItemStack(Items.BUNDLE);
        bundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(ItemStackTemplate.fromNonEmptyStack(item))));
        return bundle;
    }

    private static void handoff(ServerLevel level, ServerPlayer player) {
        var smith = maid(level, 22, "furnace_backpack");
        var furnace = (FurnaceBackpackData) smith.getBackpackData();
        furnace.setItem(0, bundle(store(maid(level, 23, "middle_backpack"), false)));
        var porter = maid(level, 24, "tank");
        var tank = (TankBackpackData) porter.getBackpackData();
        tank.setItem(0, bundle(store(maid(level, 25, "middle_backpack"), true)));
        if (!level.addFreshEntity(smith) || !level.addFreshEntity(porter)) throw new AssertionError("legacy backpacks");
        var spare = new BlockPos(13, 80, 9);
        level.setBlockAndUpdate(spare, Blocks.BARREL.defaultBlockState());
        var stash = (Container) level.getBlockEntity(spare);
        stash.setItem(6, bundle(store(maid(level, 26, "big_backpack"), true)));
        stash.setItem(7, bundle(store(maid(level, 27, "small_backpack"), false)));
        var feed = new BlockPos(13, 82, 10);
        level.setBlockAndUpdate(feed, Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(feed.below(2), Blocks.CHEST.defaultBlockState());
        ((Container) level.getBlockEntity(feed)).setItem(8, box(bundle(store(maid(level, 28, "empty"), false))));
        stash.setItem(9, box(bundle(store(maid(level, 29, "big_backpack"), true))));
        stash.setItem(10, store(maid(level, 35, "big_backpack"), false));
        player.setItemSlot(EquipmentSlot.OFFHAND, store(maid(level, 30, "small_backpack"), true));
        var frame = new ItemFrame(level, new BlockPos(2, 80, 4), Direction.UP);
        frame.setItem(store(maid(level, 31, "empty"), false), false);
        frame.setRotation(3);
        if (!level.addFreshEntity(frame)) throw new AssertionError("old item frame");
        var shulker = new BlockPos(2, 80, 6);
        level.setBlockAndUpdate(shulker, Blocks.SHULKER_BOX.defaultBlockState());
        ((Container) level.getBlockEntity(shulker)).setItem(20, bundle(store(maid(level, 32, "empty"), true)));
        var left = new BlockPos(2, 80, 2);
        var chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH);
        level.setBlock(left, chest.setValue(ChestBlock.TYPE, ChestType.LEFT), 18);
        level.setBlock(left.east(), chest.setValue(ChestBlock.TYPE, ChestType.RIGHT), 18);
        ((Container) level.getBlockEntity(left)).setItem(0, store(maid(level, 33, "empty"), false));
        ((Container) level.getBlockEntity(left.east())).setItem(26, store(maid(level, 34, "empty"), true));
        ((AttachmentTarget) player).setAttached(MaidNumAttachment.TYPE, new MaidNumAttachment(34));
        System.out.println("TLM_PROBE CHECK old functional slots, hopper, barrel, offhand, frame, shulker, double chest, photo 22..35");
    }

    private static void setup(ServerLevel level) throws Exception {
        LegacyRegistries.compare(level, true);
        var home = maid(level, 1, "furnace_backpack");
        if (!level.addFreshEntity(home)) throw new AssertionError();
        var far = maid(level, 2, "tank");
        far.snapTo(2050.5, 80, -2045.5, 0, 0);
        if (!level.addFreshEntity(far)) throw new AssertionError();
        MaidBackupsManager.save(level.getServer(), far);
        MaidWorldData.get(level).addInfo(new MaidInfo("minecraft:overworld", far.blockPosition(), OWNER,
                far.getUUID(), 123456789L, far.getDisplayName()));
        var nether = level.getServer().getLevel(Level.NETHER);
        var other = maid(nether, 3, "ender_chest_backpack");
        other.snapTo(-1020.5, 83, 1027.5, 0, 0);
        if (!nether.addFreshEntity(other)) throw new AssertionError();
        var nested = maid(level, 4, "big_backpack");
        ItemsUtil.setStackInSlot(nested.getMaidInv(), 28, box(store(maid(level, 6, "tank"), false)));
        var barrel = new BlockPos(2051, 80, -2045);
        if ("1".equals(System.getenv("TLM_LEGACY_REAL_CLIENT"))) {
            level.setBlockAndUpdate(barrel.offset(0, -1, 2), Blocks.STONE.defaultBlockState());
        }
        level.setBlockAndUpdate(barrel, Blocks.BARREL.defaultBlockState());
        var contents = (Container) level.getBlockEntity(barrel);
        contents.setItem(26, box(bundle(store(nested, true))));
        contents.setItem(12, new ItemStack(Items.EMERALD, 61));
        var chest = new BlockPos(6, 80, 6);
        level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
        var box = (Container) level.getBlockEntity(chest);
        var photoMaid = maid(level, 5, "furnace_backpack");
        box.setItem(19, store(photoMaid, false));
        // Owner was offline during capture in the original; the location row was left behind.
        MaidWorldData.get(level).addInfo(new MaidInfo("minecraft:overworld", photoMaid.blockPosition(), OWNER,
                photoMaid.getUUID(), 123456790L, photoMaid.getDisplayName()));
        // Display copies also contain #6. Neither item nor block copies may duplicate the real occupants.
        var display = store(nested, false).get(InitDataComponent.MAID_INFO);
        var kit = new ItemStack(InitItems.GARAGE_KIT);
        kit.set(InitDataComponent.MAID_INFO, display);
        box.setItem(22, kit);
        var kitPos = new BlockPos(3, 80, 8);
        level.setBlockAndUpdate(kitPos, InitBlocks.GARAGE_KIT.defaultBlockState());
        ((BlockEntityGarageKit) level.getBlockEntity(kitPos)).setExtraData(display.copyTag());
        var statuePos = new BlockPos(4, 80, 8);
        level.setBlockAndUpdate(statuePos, InitBlocks.STATUE.defaultBlockState());
        ((BlockEntityStatue) level.getBlockEntity(statuePos)).setAllData(BlockEntityStatue.Size.values()[0],
                true, statuePos, List.of(statuePos), display.copyTag());
        var chess = new ItemStack(InitItems.CCHESS_BOARD_STATE);
        ItemBoardState.setState(chess, "rnbakabnr/9/1c5c1/p1p1p1p1p/9/9/P1P1P1P1P/1C5C1/9/RNBAKABNR w", "legacy.title", "Old author");
        box.setItem(21, chess);
        var player = FakePlayer.get(level, new GameProfile(OWNER, "OldPlayer"));
        if ("1".equals(System.getenv("TLM_LEGACY_REAL_CLIENT"))) player.snapTo(6.5, 80, 8.5, 180, 20);
        ((AttachmentTarget) player).setAttached(PowerAttachment.TYPE, new PowerAttachment(4.25f));
        ((AttachmentTarget) player).setAttached(MaidNumAttachment.TYPE, new MaidNumAttachment(20));
        ((AttachmentTarget) player).setAttached(ChatTokensAttachment.TYPE, new ChatTokensAttachment(1234));
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
        player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.MAP));
        player.getInventory().setItem(31, box(store(maid(level, 7, "crafting_table_backpack"), true)));
        player.getEnderChestInventory().setItem(20, bundle(store(maid(level, 8, "middle_backpack"), false)));
        if ("1".equals(System.getenv("TLM_LEGACY_HANDOFF"))) handoff(level, player);
        var field = PlayerList.class.getDeclaredField("playerIo");
        field.setAccessible(true);
        ((PlayerDataStorage) field.get(level.getServer().getPlayerList())).save(player);
        var dropped = new ItemEntity(level, 4, 81, 3, store(maid(level, 9, "small_backpack"), true));
        dropped.setUnlimitedLifetime();
        dropped.setDeltaMovement(0, 0, 0);
        dropped.setNoGravity(true);
        if (!level.addFreshEntity(dropped)) throw new AssertionError();
        var fallen = maid(nether, 15, "furnace_backpack");
        fallen.snapTo(-1018.5, 83, 1028.5, 0, 0);
        ItemsUtil.setStackInSlot(fallen.getMaidInv(), 29, box(store(maid(nether, 16, "middle_backpack"), false)));
        if (!nether.addFreshEntity(fallen)) throw new AssertionError();
        fallen.kill(nether);
        var remote = maid(nether, 11, "big_backpack");
        var crate = new BlockPos(-1021, 83, 1026);
        nether.setBlockAndUpdate(crate, Blocks.BARREL.defaultBlockState());
        ((Container) nether.getBlockEntity(crate)).setItem(21, store(remote, true));
        // Outside a grave, a single intact film is still authoritative. These four physical sites
        // exercise a one-slot mod handler, a vanilla single item, container minecart alternatives and a mod chest.
        var shrinePos = new BlockPos(12, 80, 14);
        level.setBlockAndUpdate(shrinePos, InitBlocks.SHRINE.defaultBlockState());
        var shrine = (BlockEntityShrine) level.getBlockEntity(shrinePos);
        var guest = maid(level, 17, "empty");
        guest.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        guest.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        shrine.insertStorageItem(ItemFilm.maidToFilm(guest));
        if (shrine.isEmpty()) throw new AssertionError("old shrine");
        var potPos = new BlockPos(5, 80, 14);
        level.setBlockAndUpdate(potPos, Blocks.DECORATED_POT.defaultBlockState());
        var pot = (DecoratedPotBlockEntity) level.getBlockEntity(potPos);
        pot.setTheItem(store(maid(level, 18, "big_backpack"), false));
        pot.setChanged();
        var ship = EntityTypes.OAK_CHEST_BOAT.create(level, EntitySpawnReason.COMMAND);
        ship.snapTo(4.5, 80, 12.5, 0, 0);
        ship.setItem(26, box(store(maid(level, 19, "big_backpack"), true)));
        if (!level.addFreshEntity(ship)) throw new AssertionError("old chest boat");
        var cabinetPos = new BlockPos(8, 80, 14);
        level.setBlockAndUpdate(cabinetPos, InitBlocks.SNACK_CABINET.defaultBlockState());
        var cabinet = (Container) level.getBlockEntity(cabinetPos);
        cabinet.setItem(26, bundle(store(maid(level, 20, "big_backpack"), false)));
        cabinet.setChanged();
        var wild = new EntityMaid(level);
        wild.setUUID(new UUID(2, 21));
        wild.setNoAi(true);
        wild.setPersistenceRequired();
        wild.snapTo(7.5, 80, 13.5, 0, 0);
        if (!level.addFreshEntity(wild)) throw new AssertionError("wild maid");
        var cart = EntityTypes.CHEST_MINECART.create(level, EntitySpawnReason.COMMAND);
        cart.snapTo(10.5, 80, 5.5, 0, 0);
        cart.setItem(25, box(store(maid(level, 12, "small_backpack"), true)));
        var stand = EntityTypes.ARMOR_STAND.create(level, EntitySpawnReason.COMMAND);
        stand.snapTo(11.5, 80, 8.5, 0, 0);
        stand.setItemSlot(EquipmentSlot.OFFHAND, store(maid(level, 13, "big_backpack"), false));
        var boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
        boat.snapTo(11.5, 80, 12.5, 0, 0);
        var rider = maid(level, 14, "middle_backpack");
        rider.snapTo(11.5, 80, 12.5, 0, 0);
        if (!level.addFreshEntity(cart) || !level.addFreshEntity(stand) || !level.addFreshEntity(boat)
                || !level.addFreshEntity(rider) || !rider.startRiding(boat, true, false)) throw new AssertionError();
        for (var world : List.of(level, nether)) {
            for (var e : world.getAllEntities()) {
                if (e instanceof net.minecraft.world.entity.ExperienceOrb) e.discard();
            }
        }
    }
}
