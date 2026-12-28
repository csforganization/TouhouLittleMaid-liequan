package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityGarageKit;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityShrine;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityStatue;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.FurnaceBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.TankBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.item.ItemBoardState;
import com.github.tartaricacid.touhoulittlemaid.item.ItemFilm;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyAuditCases;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.github.tartaricacid.touhoulittlemaid.world.backups.MaidBackupsManager;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.minecart.MinecartChest;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.entity.vehicle.boat.ChestBoat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.DecoratedPotBlockEntity;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

public final class LegacyWorldProbe implements DedicatedServerModInitializer {
    private static final UUID OWNER = LegacyRegistries.ownerId();
    private static final UUID SECOND = new UUID(1, 801);
    private static final BlockPos BARREL = new BlockPos(2051, 80, -2045);
    private static final BlockPos CHEST = new BlockPos(6, 80, 6);
    private static final BlockPos CRATE = new BlockPos(-1021, 83, 1026);

    @Override
    public void onInitializeServer() {
        if (java.nio.file.Files.exists(java.nio.file.Path.of("tlm-faults"))) LegacyFaultCases.observe();
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (batch != null) batch.sync(server.overworld());
            if (concurrent != null) concurrent.sync(server.overworld());
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (var stage : List.of("offline", "containers", "restart", "untouched", "menus", "remote", "recheck",
                    "missing", "missing_saved", "recovered", "discover", "lagging_player", "lagging_archive", "consistent", "guards", "guards_saved", "overhead", "overhead_finish", "concurrent", "concurrent_finish",
                    "joined", "chest", "ender", "transferred", "persisted", "wire", "wire_result",
                    "barrel_closed", "barrel_open", "barrel_taken", "barrel_returned", "barrel_saved",
                    "indices", "indices_saved", "faults", "faults_saved", "faults_retry", "handoff", "handoff_saved",
                    "writing", "writing_again", "writing_saved", "writing_retry")) {
                dispatcher.register(Commands.literal("tlm_migration_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        var level = ctx.getSource().getLevel();
                        switch (stage) {
                            case "offline" -> offline(level);
                            case "untouched" -> untouched(level);
                            case "menus" -> menus(level);
                            case "remote" -> remote(level);
                            case "discover", "lagging_player", "lagging_archive", "consistent" -> partialSave(level, stage);
                            case "guards", "guards_saved" -> guards(level, stage.equals("guards_saved"));
                            case "overhead" -> overhead(level);
                            case "overhead_finish" -> overheadFinish(level);
                            case "concurrent" -> concurrent = new Concurrent(level);
                            case "concurrent_finish" -> {
                                concurrent.verify(level);
                                concurrent = null;
                            }
                            case "joined", "chest", "ender", "transferred", "persisted" -> network(level, stage);
                            case "wire", "wire_result" -> LegacyCarrierCases.wire(
                                    level.getServer().getPlayerList().getPlayer(OWNER), stage);
                            case "barrel_closed", "barrel_open", "barrel_taken", "barrel_returned", "barrel_saved" ->
                                    networkBarrel(level, stage);
                            case "handoff", "handoff_saved" -> handoff(level, stage.equals("handoff_saved"));
                            case "indices", "indices_saved" -> LegacyIndexCases.run(level, stage.equals("indices_saved"));
                            case "faults", "faults_saved", "faults_retry" -> LegacyFaultCases.run(level, stage);
                            case "writing", "writing_again", "writing_saved", "writing_retry" ->
                                    LegacyFaultCases.writing(level, stage);
                            case "missing" -> missing(level);
                            case "missing_saved" -> {
                                check(((EntityMaid) level.getEntity(id(72))).legacyBlocked()
                                        && ((EntityTombstone) level.getEntity(id(73))).legacyBlocked(),
                                        "missing live entity or grave unlocked on reload");
                                LegacyCarrierCases.stillMissing(level, (Container) level.getBlockEntity(BARREL),
                                        ((Container) level.getBlockEntity(CHEST)).getItem(19));
                            }
                            case "recovered" -> recovered(level);
                            case "recheck" -> {
                                recheck(level);
                                afterLoad(level, true);
                            }
                            default -> afterLoad(level, stage.equals("restart"));
                        }
                        System.out.println("TLM_PROBE PASS migration " + stage);
                        return 1;
                    } catch (Throwable t) {
                        t.printStackTrace();
                        System.out.println("TLM_PROBE FAIL migration " + stage);
                        return 0;
                    }
                }));
            }
        });
    }

    static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    static UUID id(int n) {
        return new UUID(2, n);
    }

    private static UUID owner(int n) {
        return n == 3 || n == 9 ? SECOND : OWNER;
    }

    static ServerPlayer owner(ServerLevel level) {
        return FakePlayer.get(level, new GameProfile(OWNER, "OldPlayer"));
    }

    private static ItemStack unbox(ItemStack stack) {
        check(stack.is(Items.SHULKER_BOX), "lost shulker");
        var slots = stack.get(DataComponents.CONTAINER).allItemsCopyStream().toList();
        check(slots.getFirst().is(Items.APPLE) && slots.getFirst().getCount() == 3 && slots.get(1).isEmpty(), "shulker neighbors");
        return slots.get(2);
    }

    private static ItemStack unbundle(ItemStack stack) {
        check(stack.is(Items.BUNDLE), "lost bundle");
        return stack.get(DataComponents.BUNDLE_CONTENTS).itemCopyStream().findFirst().orElseThrow();
    }

    private static EntityMaid unpack(ServerLevel level, ItemStack stack, int n) {
        var tag = stack.get(InitDataComponent.MAID_INFO).copyTag();
        var maid = new EntityMaid(level);
        MaidItemStorageHelper.loadMaid(stack, maid, tag);
        inspect(maid, n);
        return maid;
    }

    private static void inspect(EntityMaid maid, int n) {
        check(maid != null && maid.isAlive() && id(n).equals(maid.getUUID())
                && owner(n).equals(maid.getOwnerReference().getUUID()), "identity " + n);
        check(maid.getName().getString().equals("青梅🍵"), "unicode " + n);
        check(maid.getModelId().equals("touhou_little_maid:kirisame_marisa")
                && maid.getSoundPackId().equals("fixture_voice"), "model/voice " + n);
        var chat = maid.getAiChatManager();
        check(chat.customSetting.equals("fixture-" + n) && chat.getHistory().size() == 2
                && chat.getHistory().getDeque().getFirst().message().equals("reply-" + n)
                && chat.getHistory().getDeque().getLast().message().equals("seed-" + n), "chat history " + n);
        check(maid.getTask().getUid().toString().equals("touhou_little_maid:farm"), "task " + n);
        var att = (AttachmentTarget) maid;
        var config = att.getAttachedOrThrow(InitDataAttachment.CONFIG);
        check(!config.tableFoodAllowed() && config.combatResponsePolicy().equals("self_defense"), "old config " + n);
        check(att.getAttachedOrThrow(InitDataAttachment.STATS).favorability() == 76, "favorability " + n);
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, maid.registryAccess());
        maid.saveWithoutId(output);
        var saved = output.buildResult();
        check(saved.getBooleanOr("IsYsmModel", false) && saved.getStringOr("YsmModelId", "").equals("fixture.model")
                && saved.getStringOr("YsmModelTexture", "").equals("fixture.png")
                && saved.getStringOr("YsmModelName", "").equals("青梅"), "legacy model " + n);
        check(!saved.getCompoundOrEmpty("fabric:attachments").contains("touhou_little_maid:backpack_state"), "unconsumed state " + n);
        check(maid.getExperience() == 120 + n, "xp " + n + " actual " + maid.getExperience());
        var gems = ItemUtil.getStack(maid.getMaidInv(), 2);
        check(gems.is(Items.DIAMOND) && gems.getCount() == n + 2
                && gems.getHoverName().getString().equals("旧世界 " + n), "gems " + n);
        check(ItemUtil.getStack(maid.getMaidInv(), 35).getCount() == 14 && ItemUtil.getStack(maid.getMaidInv(), 34).isEmpty(),
                "tail slot " + n);
        check(ItemUtil.getStack(maid.getMaidBauble(), 2).is(InitItems.MUTE_BAUBLE)
                && ItemUtil.getStack(maid.getItemManager().getTaskInv(), 8).getCount() == 7
                && ItemUtil.getStack(maid.getItemManager().getHideInv(), 0).getCount() == 5, "extra slots " + n);
        check(maid.getMainHandItem().is(Items.DIAMOND_HOE) && maid.getItemBySlot(EquipmentSlot.HEAD).is(Items.GOLDEN_HELMET),
                "equipment " + n);
        if (n == 6 && !ItemUtil.getStack(maid.getMaidInv(), 8).isEmpty()) {
            var crop = ItemUtil.getStack(maid.getMaidInv(), 8);
            check(n == 6 && crop.getCount() == 9 && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(crop.getItem())
                    .toString().equals("farmersdelight:tomato"), "nested crop");
            System.out.println("TLM_PROBE CHECK nested crop=9");
        }
        if (n == 1 || n == 5) {
            var furnace = maid.getBackpackManager().getFurnaceData();
            check(furnace.getItem(0).isEmpty() && furnace.getItem(1).is(Items.COAL)
                    && furnace.getItem(1).getCount() == 4 && furnace.getItem(2).is(Items.GOLD_INGOT)
                    && furnace.getItem(2).getCount() == n, "sparse furnace " + n);
        }
        if (n == 2 || n == 6) {
            var tank = maid.getBackpackManager().getTankData();
            var fluid = tank.fluidTag();
            check(fluid.getLongOr("amount", -1) == 162013
                    && fluid.getCompoundOrEmpty("variant").getStringOr("fluid", "").equals("minecraft:water")
                    && tank.getItem(0).is(Items.FLINT) && tank.getItem(1).isEmpty(), "tank " + n);
        }
    }

    static boolean use(ServerPlayer player, ItemStack stack, int x) {
        var pos = new BlockPos(x, 79, 10);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        return stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction();
    }

    private static void checkExtras(ServerLevel level, ServerPlayer player) {
        var archive = MaidArchive.get(level);
        check(archive.find(id(17)) != null, "stored film missing");
        check(level.getEntity(id(21)) instanceof EntityMaid wild && wild.getOwnerReference() == null
                && archive.find(id(21)) == null, "wild maid changed owner");
        check(((AttachmentTarget) player).getAttachedOrThrow(InitDataAttachment.CHAT_TOKENS).get() == 1234,
                "old chat token balance");
        var shrine = (BlockEntityShrine) level.getBlockEntity(new BlockPos(12, 80, 14));
        var stored = shrine.getStorageItem();
        check(stored.is(InitItems.FILM) && stored.get(InitDataComponent.MAID_INFO).copyTag().read("UUID", UUIDUtil.CODEC)
                .filter(id(17)::equals).isPresent(), "shrine film");
        var pot = (DecoratedPotBlockEntity) level.getBlockEntity(new BlockPos(5, 80, 14));
        var guest = unpack(level, pot.getTheItem(), 18);
        check(((AttachmentTarget) guest).getAttachedOrThrow(InitDataAttachment.GAME).getWinCount("cchess") == 1,
                "board wins");
        int ships = 0;
        for (var e : level.getAllEntities()) {
            if (e instanceof ChestBoat ship) {
                unpack(level, unbox(ship.getItem(26)), 19);
                ships++;
            }
        }
        check(ships == 1, "chest boat");
        var cabinet = (Container) level.getBlockEntity(new BlockPos(8, 80, 14));
        unpack(level, unbundle(cabinet.getItem(26)), 20);
        System.out.println("TLM_PROBE CHECK shrine pot boat cabinet wild-maid chat-tokens board-wins");
    }

    private static void offline(ServerLevel level) throws java.io.IOException {
        LegacyRegistries.compare(level, false);
        LegacyAuditCases.run(level);
        var archive = MaidArchive.get(level);
        var nether = level.getServer().getLevel(Level.NETHER);
        check(!level.hasChunkAt(BARREL) && !nether.hasChunkAt(CRATE), "scan loaded distant chunks");
        check(archive.entries(level).size() == 20, "maid count");
        for (int n = 1; n <= 20; n++) {
            var row = archive.find(id(n));
            String state = switch (n) {
                case 1, 14 -> "active";
                case 2, 3 -> "unloaded";
                case 4, 7, 9, 11, 12, 19 -> "slab";
                case 10, 15, 17 -> "film";
                default -> "photo";
            };
            check(row != null && state.equals(row.state()) && row.owner().equals(owner(n)), "archive " + n + " " + row);
            if (n == 10 || n == 15 || n == 17) continue;
            var slots = archive.items(level, row);
            int number = n;
            check(slots.stream().anyMatch(s -> s.group().equals("bag") && s.index() == 2
                    && s.stack().is(Items.DIAMOND) && s.stack().getCount() == number + 2), "archived inventory " + n);
        }
        var player = owner(level);
        var saved = level.getServer().getPlayerList().loadPlayerData(player.nameAndId()).orElseThrow();
        player.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
        check(((AttachmentTarget) player).getAttachedOrThrow(InitDataAttachment.POWER_NUM).get() == 4.25f
                && ((AttachmentTarget) player).getAttachedOrThrow(InitDataAttachment.MAID_NUM).get() == 20, "player data");
        check(player.getOffhandItem().is(Items.MAP) && player.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET),
                "player equipment");
        unpack(level, unbox(player.getInventory().getItem(31)), 7);
        unpack(level, unbundle(player.getEnderChestInventory().getItem(20)), 8);
        checkExtras(level, player);
        var backups = MaidBackupsManager.getMaidBackupFiles(player, id(2));
        check(backups.size() == 1 && MaidBackupsManager.getMaidIndexMap(player).containsKey(id(2)), "original backup index");
        unpack(level, MaidItemStorageHelper.createMaidPhoto(level,
                MaidBackupsManager.getMaidBackFile(player, id(2), backups.getFirst())), 2);
        var index = MaidWorldData.get(level);
        check(index.uniqueOwner(OWNER, id(2)) && index.uniqueOwner(SECOND, id(3)) && !index.containsMaid(id(5)), "location index");
        check(index.getInfos(OWNER).stream().anyMatch(x -> x.entityId().equals(id(2)) && x.timestamp() == 123456789L),
                "location timestamp");
        check(index.getTombstones(OWNER).stream().anyMatch(r -> r.maidId().filter(id(10)::equals).isPresent()), "grave link");
        check(index.getTombstones(OWNER).stream().anyMatch(r -> r.maidId().filter(id(15)::equals).isPresent()
                && r.dimension().equals("minecraft:the_nether")), "unloaded grave link");
        check(!level.hasChunkAt(BARREL) && !nether.hasChunkAt(CRATE), "preview loaded distant chunks");
        level.getServer().getPlayerList().op(player.nameAndId());
        var entry = archive.find(id(11));
        check(archive.recall(player, entry) == MaidArchive.Result.SUCCESS && archive.recall(player, entry) == MaidArchive.Result.CHANGED,
                "offline slab recall");
        var photo = player.getMainHandItem();
        check(photo.is(InitItems.PHOTO) && unpack(level, photo, 11).archiveGeneration == 1, "photo generation");
        check(!nether.hasChunkAt(CRATE), "recall loaded container");
        check(use(player, photo, 11) && player.getMainHandItem().isEmpty(), "release recalled photo");
    }

    static boolean converted(ItemStack item) {
        var data = item.get(InitDataComponent.MAID_INFO);
        return data != null && data.copyTag().getIntOr(LegacyEncounter.CONVERTED, 0) == 1;
    }

    // FakePlayer.openMenu intentionally does nothing. Use the vanilla initial synchronization path.
    static void open(ServerPlayer player, Container inventory) throws Exception {
        var menu = inventory.getContainerSize() == 54 ? ChestMenu.sixRows(9, player.getInventory(), inventory)
                : ChestMenu.threeRows(9, player.getInventory(), inventory);
        var init = ServerPlayer.class.getDeclaredMethod("initMenu", AbstractContainerMenu.class);
        init.setAccessible(true);
        init.invoke(player, menu);
        menu.broadcastChanges();
        menu.removed(player);
    }

    private static void untouched(ServerLevel level) throws Exception {
        var nether = level.getServer().getLevel(Level.NETHER);
        var archive = MaidArchive.get(level);
        var index = MaidWorldData.get(level);
        check(!level.hasChunkAt(BARREL) && !nether.hasChunkAt(CRATE), "preloaded far regions");
        var chest = (Container) level.getBlockEntity(CHEST);
        check(!converted(chest.getItem(19)) && !converted(chest.getItem(22)), "closed chest changed");
        for (int n = 1; n <= 21; n++) {
            var row = archive.find(id(n));
            boolean seen = List.of(1, 9, 10, 13, 14).contains(n);
            check((row != null) == seen, "first-load archive " + n + " " + row);
        }
        check(index.containsMaid(id(5)) && index.containsMaid(id(2)), "old pointers were swept");
        check(index.getTombstones(OWNER).size() == 1
                && index.getTombstones(OWNER).getFirst().maidId().orElseThrow().equals(id(10)), "grave not linked");
        int graves = 0, drops = 0;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof EntityTombstone grave) {
                check(grave.maidId().equals(id(10)), "wrong grave");
                for (int i = 0; i < grave.getItems().size(); i++) {
                    var item = ItemUtil.getStack(grave.getItems(), i);
                    if (item.is(InitItems.FILM)) check(converted(item), "unchanged grave film");
                }
                graves++;
            }
            if (entity instanceof ItemEntity drop && drop.getItem().is(InitItems.SMART_SLAB_HAS_MAID)) {
                check(converted(drop.getItem()), "unchanged drop");
                unpack(level, drop.getItem(), 9);
                drops++;
            }
        }
        check(graves == 1 && drops == 1 && level.getEntity(id(10)) == null, "death replay or lost drop");
        inspect((EntityMaid) level.getEntity(id(1)), 1);
        inspect((EntityMaid) level.getEntity(id(14)), 14);
        check(level.getEntity(id(21)) instanceof EntityMaid wild && !wild.legacyBlocked() && wild.getOwnerReference() == null,
                "wild maid");
        var player = owner(level);
        var old = level.getServer().getPlayerList().loadPlayerData(player.nameAndId()).orElseThrow();
        player.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), old));
        check(!converted(unbox(player.getInventory().getItem(31))) && !converted(unbundle(player.getEnderChestInventory().getItem(20))),
                "offline inventory touched");
        check(archive.find(id(7)) == null && archive.find(id(8)) == null, "non-visible inventory became authoritative");
        var backups = MaidBackupsManager.getMaidBackupFiles(player, id(2));
        unpack(level, MaidItemStorageHelper.createMaidPhoto(level,
                MaidBackupsManager.getMaidBackFile(player, id(2), backups.getFirst())), 2);
        check(archive.find(id(2)) == null && !level.hasChunkAt(BARREL), "backup preview registered");
        System.out.println("TLM_PROBE CHECK loaded=5 (maid,passenger,drop,grave,armor stand) unopened inventory/chest/remote untouched");
    }

    private static void partialSave(ServerLevel level, String stage) throws Exception {
        boolean hasItems = stage.equals("lagging_archive") || stage.equals("consistent");
        boolean hasArchive = stage.equals("lagging_player") || stage.equals("consistent");
        boolean hasChest = !stage.equals("discover");
        var player = owner(level);
        var old = level.getServer().getPlayerList().loadPlayerData(player.nameAndId()).orElseThrow();
        player.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), old));
        var archive = MaidArchive.get(level);
        var world = MaidWorldData.get(level);
        var chest = (Container) level.getBlockEntity(CHEST);
        var box = player.getInventory().getItem(31).copy();
        var bag = player.getEnderChestInventory().getItem(20).copy();
        var photo = chest.getItem(19).copy();
        check(converted(unbox(box)) == hasItems && converted(unbundle(bag)) == hasItems && converted(photo) == hasChest,
                "unexpected partial save fixture");
        check(world.containsMaid(id(5)) == !hasItems, "unexpected position fixture");
        for (int n : List.of(5, 7, 8)) check((archive.find(id(n)) != null) == hasArchive, "wrong archive " + n);
        archive.setDirty(false);
        player.initInventoryMenu();
        check(archive.find(id(7)) != null && converted(unbox(player.getInventory().getItem(31))), "player repair");
        open(player, player.getEnderChestInventory());
        check(archive.find(id(8)) != null && converted(unbundle(player.getEnderChestInventory().getItem(20))), "ender repair");
        open(player, chest);
        check(archive.find(id(5)) != null && converted(chest.getItem(19)) && !world.containsMaid(id(5)), "position repair");
        check(archive.isDirty() == !hasArchive, "unnecessary or missing archive write");
        if (hasItems) check(ItemStack.matches(box, player.getInventory().getItem(31))
                && ItemStack.matches(bag, player.getEnderChestInventory().getItem(20)), "converted items changed");
        if (hasChest) check(ItemStack.matches(photo, chest.getItem(19)), "converted photo changed");
        unpack(level, unbox(player.getInventory().getItem(31)), 7);
        unpack(level, unbundle(player.getEnderChestInventory().getItem(20)), 8);
        unpack(level, chest.getItem(19), 5);
        check(archive.find(id(12)) == null && archive.find(id(4)) == null && !level.hasChunkAt(BARREL),
                "repair leaked to closed inventory");
        check(((AttachmentTarget) player).getAttachedOrThrow(InitDataAttachment.POWER_NUM).get() == 4.25f
                && ((AttachmentTarget) player).getAttachedOrThrow(InitDataAttachment.MAID_NUM).get() == 20, "player data");
        savePlayer(player);
        System.out.println("TLM_PROBE CHECK independent save " + stage + " player=" + hasItems + " chest=" + hasChest
                + " archive=" + hasArchive + " repaired 5,7,8 without opening far inventory");
    }

    static ItemStack alternate(ItemStack original, int n) {
        var item = original.copy();
        var tag = item.get(InitDataComponent.MAID_INFO).copyTag();
        tag.store("UUID", UUIDUtil.CODEC, id(n));
        item.set(InitDataComponent.MAID_INFO, CustomData.of(tag));
        return item;
    }

    private static void guards(ServerLevel level, boolean saved) throws Exception {
        var player = owner(level);
        var archive = MaidArchive.get(level);
        var index = MaidWorldData.get(level);
        var chest = (Container) level.getBlockEntity(CHEST);
        if (!saved) {
            var photo = chest.getItem(19).copy();
            var entry = index.getInfos(OWNER).stream().filter(row -> row.entityId().equals(id(5))).findFirst().orElseThrow();
            index.addInfo(new MaidInfo(entry.dimension(), BARREL, OWNER, id(5), 1L, entry.name()));
            open(player, chest);
            check(!converted(chest.getItem(19)) && archive.find(id(5)) == null && index.containsMaid(id(5))
                    && !level.hasChunkAt(BARREL), "remote location was retired");
            index.addInfo(new MaidInfo(entry.dimension(), CHEST, SECOND, id(5), 1L, entry.name()));
            open(player, chest);
            check(!converted(chest.getItem(19)) && archive.find(id(5)) == null && index.uniqueOwner(SECOND, id(5)),
                    "different owner's location was retired");
            index.addInfo(entry);
            open(player, chest);
            check(converted(chest.getItem(19)) && archive.find(id(5)) != null && !index.containsMaid(id(5)),
                    "local stale location not retired");

            player.initInventoryMenu();
            var stack = new ItemStack(Items.SHULKER_BOX);
            stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(alternate(photo, 31), alternate(photo, 1))));
            var before = stack.copy();
            player.getInventory().setItem(23, stack);
            player.inventoryMenu.broadcastChanges();
            check(ItemStack.matches(stack, before) && archive.find(id(31)) == null && level.getEntity(id(1)) != null,
                    "partial commit on live conflict");
            stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(alternate(photo, 31), alternate(photo, 31))));
            before = stack.copy();
            player.inventoryMenu.broadcastChanges();
            check(ItemStack.matches(stack, before) && archive.find(id(31)) == null, "duplicate carrier committed");
            var bag = new ItemStack(Items.BUNDLE);
            var mutable = new BundleContents.Mutable(new BundleContents(List.of(ItemStackTemplate.fromNonEmptyStack(alternate(photo, 31)))));
            mutable.toggleSelectedItem(0);
            bag.set(DataComponents.BUNDLE_CONTENTS, mutable.toImmutable());
            var apple = new ItemStack(Items.APPLE, 3);
            apple.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("untouched"));
            stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(apple, ItemStack.EMPTY, bag)));
            player.inventoryMenu.broadcastChanges();
            var selected = unbox(stack);
            check(selected.get(DataComponents.BUNDLE_CONTENTS).getSelectedItemIndex() == 0
                    && ItemStack.matches(stack.get(DataComponents.CONTAINER).copyOne(), apple)
                    && converted(unbundle(selected)) && archive.find(id(31)) != null, "nested selection or neighbor changed");
            player.getInventory().setItem(23, ItemStack.EMPTY);

            var home = (EntityMaid) level.getEntity(id(1));
            check(ItemUtil.getStack(home.getMaidInv(), 1).isEmpty(), "fixture occupied");
            ItemsUtil.setStackInSlot(home.getMaidInv(), 1, alternate(photo, 32));
            var backpack = new FurnaceBackpackContainer(27, player.getInventory(), home.getId());
            var init = ServerPlayer.class.getDeclaredMethod("initMenu", AbstractContainerMenu.class);
            init.setAccessible(true);
            init.invoke(player, backpack);
            backpack.broadcastChanges();
            backpack.removed(player);

            var conflicting = alternate(photo, 31).get(InitDataComponent.MAID_INFO).copyTag();
            conflicting.store("Owner", UUIDUtil.CODEC, SECOND);
            var body = EntityType.create(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), conflicting),
                    level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false)).orElseThrow();
            check(level.addFreshEntity(body), "conflicting record discarded");
            var convertedCopy = chest.getItem(19).copy();
            check(use(player, chest.removeItemNoUpdate(19), 7), "first release");
            var maid = (EntityMaid) level.getEntity(id(5));
            check(maid.archiveGeneration == 1, "missing generation");
            var carrier = new ItemStack(InitItems.PHOTO);
            MaidItemStorageHelper.saveMaid(carrier, maid, tag -> {});
            maid.discard();
            check(!use(player, photo, 8) && !use(player, convertedCopy, 9) && !photo.isEmpty() && !convertedCopy.isEmpty()
                    && level.getEntity(id(5)) == null, "legacy copy redeemed after storage");
            check(use(player, carrier, 7), "current carrier rejected");
            System.out.println("TLM_PROBE CHECK remote and owner conflicts held, duplicate/live group atomic, selection intact, replays rejected");
        }
        var resident = (EntityMaid) level.getEntity(id(1));
        check(converted(ItemUtil.getStack(resident.getMaidInv(), 1)) && archive.find(id(32)) != null
                && ItemUtil.getStack(resident.getMaidInv(), 2).getCount() == 3, "maid inventory copy not committed");
        System.out.println("TLM_PROBE CHECK furnace backpack menu wrote actual carrier, neighbor intact, restart=" + saved);
        var conflict = (EntityMaid) level.getEntity(id(31));
        check(conflict != null && conflict.legacyBlocked() && archive.find(id(31)).owner().equals(OWNER)
                && archive.find(id(31)).state().equals("photo"), "live conflict overwrote carrier");
        check(archive.recall(player, archive.find(id(31))) == MaidArchive.Result.CHANGED, "conflicting record recalled");
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        conflict.saveWithoutId(out);
        var raw = out.buildResult();
        check(raw.read("Owner", UUIDUtil.CODEC).orElseThrow().equals(SECOND) && raw.contains("MaidInventory")
                && !raw.contains("MaidAutomation"), "original conflicting entity overwritten");
        check(!level.hasChunkAt(BARREL) && archive.find(id(5)).generation() == 1, "conflict touched remote chunk");
        System.out.println("TLM_PROBE CHECK conflicting raw entity and first carrier owner remain separate, restart=" + saved);
    }

    private static void network(ServerLevel level, String stage) {
        var archive = MaidArchive.get(level);
        var chest = (Container) level.getBlockEntity(CHEST);
        var player = level.getServer().getPlayerList().getPlayer(OWNER);
        if (stage.equals("persisted")) {
            check(player == null, "still connected");
            player = owner(level);
            var data = level.getServer().getPlayerList().loadPlayerData(player.nameAndId()).orElseThrow();
            player.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
        }
        check(player != null && ((AttachmentTarget) player).getAttachedOrThrow(InitDataAttachment.POWER_NUM).get() == 4.25f
                && ((AttachmentTarget) player).getAttachedOrThrow(InitDataAttachment.MAID_NUM).get() == 20, "player identity");
        if (stage.equals("persisted")) LegacyCarrierCases.wire(player, stage);
        boolean ender = stage.equals("ender") || stage.equals("persisted");
        boolean moved = !stage.equals("joined") && !stage.equals("chest");
        check(archive.find(id(7)) != null && converted(unbox(player.getInventory().getItem(31))), "login inventory");
        check((archive.find(id(5)) != null) == !stage.equals("joined"), "chest discovery");
        check((archive.find(id(8)) != null) == ender && converted(unbundle(player.getEnderChestInventory().getItem(20))) == ender,
                "ender chest discovery");
        check(chest.getItem(19).isEmpty() == moved, "physical chest slot");
        int photos = 0;
        for (var item : player.getInventory().getNonEquipmentItems()) {
            if (item.is(InitItems.PHOTO) && converted(item)) {
                unpack(level, item, 5);
                photos += item.getCount();
            }
        }
        check(photos == (moved ? 1 : 0), "photo quantity " + photos);
        check(!level.hasChunkAt(BARREL) && (archive.find(id(4)) != null) == stage.equals("persisted"),
                "unexpected early remote discovery or missing saved record");
        System.out.println("TLM_PROBE CHECK real login " + stage + " P=4.25 maids=20 box=7 chest=" + !stage.equals("joined")
                + " photos moved=" + photos + " ender=" + ender);
    }

    private static void networkBarrel(ServerLevel level, String stage) {
        boolean closed = stage.equals("barrel_closed");
        boolean taken = stage.equals("barrel_taken");
        boolean saved = stage.equals("barrel_saved");
        var archive = MaidArchive.get(level);
        check(level.hasChunkAt(BARREL) && !level.getServer().getLevel(Level.NETHER).hasChunkAt(CRATE), "unexpected chunks");
        inspect((EntityMaid) level.getEntity(id(2)), 2);
        check(archive.find(id(2)) != null && archive.find(id(11)) == null, "wrong remote discovery");
        var barrel = (Container) level.getBlockEntity(BARREL);
        check(barrel.getItem(12).is(Items.EMERALD) && barrel.getItem(12).getCount() == 61, "barrel neighbor");
        for (int i = 0; i < 27; i++) {
            if (i != 12 && i != 26) check(barrel.getItem(i).isEmpty(), "unexpected occupied slot " + i);
        }
        var player = level.getServer().getPlayerList().getPlayer(OWNER);
        if (saved) {
            check(player == null, "unexpected login after restart");
            player = owner(level);
            var data = level.getServer().getPlayerList().loadPlayerData(player.nameAndId()).orElseThrow();
            player.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
        }
        check(player != null && player.containerMenu.getCarried().isEmpty(), "box left on cursor");
        var boxes = player.getInventory().getNonEquipmentItems().stream().filter(s -> s.is(Items.SHULKER_BOX)).toList();
        // The oversized wire test adds its own, distinct box in slot 21 after returning the barrel box.
        if (saved) {
            LegacyCarrierCases.wire(player, stage);
            check(player.getInventory().getItem(21).is(Items.SHULKER_BOX), "wire control missing");
        }
        check(boxes.size() == (taken || saved ? 2 : 1) && barrel.getItem(26).isEmpty() == taken, "lost or duplicated box");
        var original = player.getInventory().getItem(31);
        unpack(level, unbox(original), 7);
        var shell = taken ? boxes.stream().filter(s -> s != original).findFirst().orElseThrow() : barrel.getItem(26);
        var bag = unbox(shell);
        var slab = unbundle(bag);
        check(shell.getCount() == 1 && bag.get(DataComponents.BUNDLE_CONTENTS).size() == 1
                && slab.is(InitItems.SMART_SLAB_HAS_MAID) && slab.getCount() == 1, "barrel carrier count");
        check(converted(slab) != closed, "barrel conversion timing");
        for (int n : List.of(4, 6)) {
            var row = archive.find(id(n));
            check(closed ? row == null : row != null && row.owner().equals(OWNER)
                    && row.state().equals(n == 4 ? "slab" : "photo")
                    && row.generation() == 0 && row.revision() == 0, "carrier archive " + n);
        }
        if (!closed) {
            var nested = unbox(ItemUtil.getStack(unpack(level, slab, 4).getMaidInv(), 28));
            check(nested.is(InitItems.PHOTO) && converted(nested), "deep photo");
            unpack(level, nested, 6);
        }
        System.out.println("TLM_PROBE CHECK real " + stage + " entity=2 barrel[12]=61 barrel[26]="
                + (taken ? "empty" : "box") + " inventoryBoxes=" + boxes.size()
                + " apples=3 slab4+photo6=" + (closed ? "undiscovered" : "converted") + " nether=unloaded");
    }

    private static void placedContainers(ServerLevel level, ServerPlayer player, boolean saved) throws Exception {
        var archive = MaidArchive.get(level);
        var shulker = (Container) level.getBlockEntity(new BlockPos(2, 80, 6));
        var pos = new BlockPos(2, 80, 2);
        var state = level.getBlockState(pos);
        var both = ChestBlock.getContainer((ChestBlock) state.getBlock(), state, level, pos, false);
        check(both != null && both.getContainerSize() == 54, "not a double chest");
        int frames = 0;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof ItemFrame frame) {
                check(converted(frame.getItem()) && frame.getRotation() == 3 && archive.find(id(31)) != null, "item frame");
                unpack(level, frame.getItem(), 31);
                frames++;
            }
        }
        check(frames == 1, "missing or duplicate frame");
        for (int n : List.of(32, 33, 34)) check((archive.find(id(n)) != null) == saved, "placed container timing " + n);
        if (!saved) {
            open(player, shulker);
            check(archive.find(id(32)) != null && archive.find(id(33)) == null && archive.find(id(34)) == null,
                    "closed double chest");
            open(player, both);
        }
        var left = ((Container) level.getBlockEntity(pos)).getItem(0);
        var right = ((Container) level.getBlockEntity(pos.east())).getItem(26);
        var contents = unbundle(shulker.getItem(20));
        check(converted(left) && converted(right) && converted(contents), "physical container slots");
        unpack(level, contents, 32);
        unpack(level, left, 33);
        unpack(level, right, 34);
        System.out.println("TLM_PROBE CHECK real frame rotation=3, placed shulker[20], double chest both halves, saved=" + saved);
    }

    private static void handoff(ServerLevel level, boolean saved) throws Exception {
        var archive = MaidArchive.get(level);
        var smith = (EntityMaid) level.getEntity(id(22));
        var porter = (EntityMaid) level.getEntity(id(24));
        inspect(smith, 22);
        inspect(porter, 24);
        var furnace = smith.getBackpackManager().getFurnaceData();
        var tank = porter.getBackpackManager().getTankData();
        var stash = (Container) level.getBlockEntity(new BlockPos(13, 80, 9));
        var feed = (Container) level.getBlockEntity(new BlockPos(13, 82, 10));
        var hopper = (Container) level.getBlockEntity(new BlockPos(13, 81, 10));
        var chest = (Container) level.getBlockEntity(new BlockPos(13, 80, 10));
        var player = owner(level);
        var data = level.getServer().getPlayerList().loadPlayerData(player.nameAndId()).orElseThrow();
        player.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
        check(feed.isEmpty() && hopper.isEmpty() && chest.getItem(0).getCount() == 1, "hopper transfer incomplete");
        check(converted(unbundle(unbox(chest.getItem(0)))) == saved && converted(player.getOffhandItem()) == saved,
                "sealed chest or offline player timing");
        if (!saved) {
            for (int n = 26; n <= 30; n++) check(archive.find(id(n)) == null, "premature discovery " + n);
            boolean smithReady = converted(unbundle(furnace.getItem(0))) && archive.find(id(23)) != null;
            boolean porterReady = converted(unbundle(tank.getItem(0))) && archive.find(id(25)) != null;
            player.initInventoryMenu();
            open(player, chest);
            var drop = new ItemEntity(level, 13, 81, 12, stash.removeItemNoUpdate(9));
            drop.setUnlimitedLifetime();
            drop.setNoGravity(true);
            drop.setDeltaMovement(Vec3.ZERO);
            check(level.addFreshEntity(drop), "failed to drop sealed box");
            var init = ServerPlayer.class.getDeclaredMethod("initMenu", AbstractContainerMenu.class);
            init.setAccessible(true);
            // The first stack is already here at menu creation. The other changes after initial sync.
            stash.setItem(22, furnace.removeItemNoUpdate(0));
            furnace.setItem(0, stash.removeItemNoUpdate(6));
            var menu = new FurnaceBackpackContainer(34, player.getInventory(), smith.getId());
            init.invoke(player, menu);
            menu.broadcastChanges();
            menu.removed(player);
            var fluids = new TankBackpackContainer(35, player.getInventory(), porter.getId());
            init.invoke(player, fluids);
            stash.setItem(24, tank.removeItemNoUpdate(0));
            tank.setItem(0, stash.removeItemNoUpdate(7));
            fluids.broadcastChanges();
            fluids.removed(player);
            stash.setChanged();
            System.out.println("TLM_PROBE CHECK discovery on load furnace=" + smithReady + " tank=" + porterReady
                    + " menu furnace=" + converted(unbundle(furnace.getItem(0))) + " tank=" + converted(unbundle(tank.getItem(0)))
                    + " hopper=" + converted(unbundle(unbox(chest.getItem(0))))
                    + " drop=" + converted(unbundle(unbox(drop.getItem()))) + " offhand=" + converted(player.getOffhandItem()));
            check(smithReady && porterReady, "legacy functional slots absent on load");
            // Act before the next inventory broadcast. This covers items taken out of a deferred slot.
            check(archive.find(id(35)) == null && !converted(stash.getItem(10)), "photo registered before use");
            var photo = stash.removeItemNoUpdate(10);
            var original = photo.copy();
            check(use(player, photo, 8) && player.getMainHandItem().isEmpty(), "photo use before synchronization");
            check(!use(player, original, 9) && !player.getMainHandItem().isEmpty(), "unconverted photo replay");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            stash.setChanged();
            savePlayer(player);
        }
        inspect((EntityMaid) level.getEntity(id(35)), 35);
        check(stash.getItem(10).isEmpty() && archive.find(id(35)).generation() == 1, "old photo release");
        check(stash.getItem(6).isEmpty() && stash.getItem(7).isEmpty() && stash.getItem(9).isEmpty(), "duplicated stash");
        check(furnace.getItem(1).getCount() == 4 && furnace.getItem(1).is(Items.COAL)
                && furnace.getItem(2).getCount() == 22 && furnace.getItem(2).is(Items.GOLD_INGOT), "furnace neighbors");
        check(tank.getItem(1).is(Items.FLINT) && tank.fluidTag().getLongOr("amount", -1) == 162013, "tank changed");
        int drops = 0;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof ItemEntity item && item.getItem().is(Items.SHULKER_BOX)) {
                var slab = unbundle(unbox(item.getItem()));
                check(converted(slab), "dropped box");
                unpack(level, slab, 29);
                drops++;
            }
        }
        check(drops == 1, "lost or duplicated shulker");
        var carriers = List.of(unbundle(stash.getItem(22)), unbundle(stash.getItem(24)), unbundle(furnace.getItem(0)),
                unbundle(tank.getItem(0)), unbundle(unbox(chest.getItem(0))), player.getOffhandItem());
        int index = 0;
        for (int n : List.of(23, 25, 26, 27, 28, 30)) {
            var item = carriers.get(index++);
            check(converted(item) && item.getCount() == 1, "carrier " + n);
            unpack(level, item, n);
        }
        placedContainers(level, player, saved);
        for (int n = 22; n <= 34; n++) {
            var entry = archive.find(id(n));
            check(entry != null && OWNER.equals(entry.owner()) && entry.generation() == 0, "handoff archive " + n);
        }
        check(!level.hasChunkAt(BARREL) && archive.find(id(4)) == null, "unrelated barrel touched");
        System.out.println("TLM_PROBE CHECK handoff saved=" + saved
                + " ids=22..34 tank=162013 coal=4 gold=22 drops=1 photo35=used-before-sync generation=1");
    }

    private static Batch batch;
    private static Concurrent concurrent;

    private static final class Concurrent {
        private final Batch[] menus = new Batch[4];
        private final ServerPlayer[] players = new ServerPlayer[menus.length];
        private int largest;
        private int rounds;
        private final int[] slices = new int[9];
        private int total;
        private long maximum;

        Concurrent(ServerLevel level) throws Exception {
            var init = ServerPlayer.class.getDeclaredMethod("initMenu", AbstractContainerMenu.class);
            init.setAccessible(true);
            var template = ((Container) level.getBlockEntity(CHEST)).getItem(19).copy();
            for (int n = 0; n < menus.length; n++) {
                var player = FakePlayer.get(level, new GameProfile(id(6100 + n), "Reader" + n));
                players[n] = player;
                var storage = new net.minecraft.world.CompoundContainer(new net.minecraft.world.SimpleContainer(27),
                        new net.minecraft.world.SimpleContainer(27));
                for (int i = 0; i < 54; i++) {
                    var box = new ItemStack(Items.SHULKER_BOX);
                    box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                            new ItemStack(Items.APPLE, 3), ItemStack.EMPTY, alternate(template, 2000 + n * 54 + i))));
                    storage.setItem(i, box);
                }
                var menu = ChestMenu.sixRows(20 + n, player.getInventory(), storage);
                init.invoke(player, menu);
                menu.broadcastChanges();
                menus[n] = new Batch(level, menu, storage);
                total += menus[n].committed;
            }
            largest = total;
            rounds = 1;
            check(total == 8, "concurrent first slice " + total);
            slices[total]++;
        }

        void sync(ServerLevel level) {
            if (total >= 216 || rounds > 40 || menus[0].tick == level.getServer().getTickCount() && menus[0].committed < 54) return;
            int count = 0;
            long nanos = 0;
            for (var menu : menus) {
                int prior = menu.committed;
                menu.maxNanos = 0;
                menu.sync(level);
                count += menu.committed - prior;
                nanos += menu.maxNanos;
            }
            if (count == 0) return;
            check(count > 0 && count <= 8, "shared budget exceeded " + count);
            slices[count]++;
            largest = Math.max(largest, count);
            maximum = Math.max(maximum, nanos);
            total += count;
            rounds++;
        }

        void verify(ServerLevel level) {
            // In order, 13 x (4+4), (2+2+4), 12 x (4+4), (2+4), (2).
            // The last menu cannot spend the two spare slots above its own limit of four.
            check(total == 216 && largest == 8 && rounds == 28 && slices[8] == 26 && slices[6] == 1 && slices[2] == 1,
                    "shared budget " + total + "/" + largest + "/" + rounds + " " + java.util.Arrays.toString(slices));
            for (int n = 0; n < menus.length; n++) {
                var menu = menus[n];
                check(menu.largest == 4 && menu.committed == 54, "individual budget " + n);
                for (int i = 0; i < 54; i++) {
                    check(converted(unbox(menu.inventory.getItem(i)))
                            && MaidArchive.get(level).find(id(2000 + 54 * n + i)) != null, "lost concurrent record");
                }
                menu.menu.removed(players[n]);
            }
            check(!level.hasChunkAt(BARREL), "concurrent player triggered distant chunk");
            System.out.println("TLM_PROBE CHECK 4 simultaneous menus, all 216 committed in " + rounds
                    + " slices, max per menu=4, shared peak=" + largest + " max deferred CPU us=" + maximum / 1000);
        }
    }

    private static final class Batch {
        final ChestMenu menu;
        final Container inventory;
        private int tick;
        private int passes;
        private int committed;
        private int largest;
        private long maxNanos;

        Batch(ServerLevel level, ChestMenu menu, Container inventory) {
            this.menu = menu;
            this.inventory = inventory;
            tick = level.getServer().getTickCount();
            count();
        }

        void count() {
            int seen = 0;
            for (int i = 0; i < 54; i++) if (converted(unbox(inventory.getItem(i)))) seen++;
            largest = Math.max(largest, seen - committed);
            committed = seen;
        }

        void sync(ServerLevel level) {
            if (committed == 54 || passes >= 54 || tick == level.getServer().getTickCount()) return;
            tick = level.getServer().getTickCount();
            passes++;
            var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
            long start = cpu.getCurrentThreadCpuTime();
            menu.broadcastChanges();
            maxNanos = Math.max(maxNanos, cpu.getCurrentThreadCpuTime() - start);
            count();
        }
    }

    private static void overhead(ServerLevel level) throws Exception {
        var player = owner(level);
        var template = ((Container) level.getBlockEntity(CHEST)).getItem(19).copy();
        var inventory = new net.minecraft.world.CompoundContainer(new net.minecraft.world.SimpleContainer(27),
                new net.minecraft.world.SimpleContainer(27));
        var init = ServerPlayer.class.getDeclaredMethod("initMenu", AbstractContainerMenu.class);
        init.setAccessible(true);
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        check(cpu.isCurrentThreadCpuTimeSupported(), "thread CPU counter unavailable");
        if (!cpu.isThreadCpuTimeEnabled()) cpu.setThreadCpuTimeEnabled(true);
        for (int i = 0; i < 54; i++) {
            var box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                    new ItemStack(Items.APPLE, 3), ItemStack.EMPTY, alternate(template, 1000 + i))));
            inventory.setItem(i, box);
        }
        long start = cpu.getCurrentThreadCpuTime();
        var menu = ChestMenu.sixRows(14, player.getInventory(), inventory);
        init.invoke(player, menu);
        menu.broadcastChanges();
        long first = cpu.getCurrentThreadCpuTime() - start;
        batch = new Batch(level, menu, inventory);
        check(batch.committed == 4, "unexpected first slice " + batch.committed);
        var old = inventory.getItem(53);
        var next = old.copy();
        next.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.APPLE, 3),
                ItemStack.EMPTY, alternate(template, 1100))));
        inventory.setItem(53, next);
        System.out.println("TLM_PROBE CHECK first open 54 legacy records, committed=" + batch.committed + " CPU us=" + first / 1000);
    }

    private static void overheadFinish(ServerLevel level) throws Exception {
        var archive = MaidArchive.get(level);
        var player = owner(level);
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        var init = ServerPlayer.class.getDeclaredMethod("initMenu", AbstractContainerMenu.class);
        init.setAccessible(true);
        int loaded = level.getChunkSource().getLoadedChunksCount();
        var menu = batch.menu;
        var inventory = batch.inventory;
        check(batch.largest == 4 && batch.committed == 54 && batch.passes == 13, "budget or progress " + batch.committed);
        check(archive.find(id(1053)) == null && archive.find(id(1100)) != null, "registered old contents after replacement");
        for (int i = 0; i < 53; i++) check(archive.find(id(1000 + i)) != null && converted(unbox(inventory.getItem(i))),
                "incomplete dense discovery " + i);
        System.out.println("TLM_PROBE CHECK deferred passes=" + batch.passes + " largest=" + batch.largest
                + " max CPU us=" + batch.maxNanos / 1000 + " slot replacement safe");
        batch = null;
        archive.setDirty(false);
        long start;
        var slot = new ItemStack(Items.STONE, 5);
        inventory.setItem(0, slot);
        menu.broadcastChanges();
        for (String scenario : List.of("unchanged", "change", "reopen")) {
            int batch = scenario.equals("reopen") ? 1 : 100;
            long[] times = new long[120];
            for (int sample = -20; sample < times.length; sample++) {
                start = cpu.getCurrentThreadCpuTime();
                for (int pass = 0; pass < batch; pass++) {
                    if (scenario.equals("reopen")) {
                        menu.removed(player);
                        menu = ChestMenu.sixRows(14, player.getInventory(), inventory);
                        init.invoke(player, menu);
                    } else if (scenario.equals("change")) {
                        slot.setCount(1 + (pass & 1));
                    }
                    menu.broadcastChanges();
                }
                if (sample >= 0) times[sample] = (cpu.getCurrentThreadCpuTime() - start) / batch;
            }
            java.util.Arrays.sort(times);
            System.out.println("TLM_PROBE CHECK 54 slots " + scenario + " batch=" + batch + " groups=120 CPU ns/call median="
                    + times[60] + " p95=" + times[113]);
        }
        menu.removed(player);
        check(!archive.isDirty() && archive.find(id(5)) == null && loaded == level.getChunkSource().getLoadedChunksCount()
                && !level.hasChunkAt(BARREL), "unexpected scan, archive write or chunk load");
        System.out.println("TLM_PROBE CHECK repeated opens: no dirty archive, no new chunks");
    }

    private static void menus(ServerLevel level) throws Exception {
        untouched(level);
        var a = MaidArchive.get(level);
        var player = owner(level);
        player.initInventoryMenu();
        check(a.find(id(7)) != null && converted(unbox(player.getInventory().getItem(31))), "player inventory not converted");
        check(a.find(id(8)) == null, "unopened ender chest");
        open(player, player.getEnderChestInventory());
        check(a.find(id(8)) != null && converted(unbundle(player.getEnderChestInventory().getItem(20))), "ender chest");
        check(((AttachmentTarget) player).getAttachedOrThrow(InitDataAttachment.POWER_NUM).get() == 4.25f
                && ((AttachmentTarget) player).getAttachedOrThrow(InitDataAttachment.MAID_NUM).get() == 20, "player data");
        var chest = (Container) level.getBlockEntity(CHEST);
        var ghost = new net.minecraft.world.SimpleContainer(27);
        ghost.setItem(5, chest.getItem(19).copy());
        open(player, ghost);
        check(a.find(id(5)) == null && !converted(ghost.getItem(5)), "preview was registered");
        var index = MaidWorldData.get(level);
        open(player, chest);
        check(converted(chest.getItem(19)) && a.find(id(5)) != null && !index.containsMaid(id(5)), "stale photo");
        check(!converted(chest.getItem(22)) && a.find(id(4)) == null && a.find(id(6)) == null, "display registered");
        var saved = chest.getItem(19).copy();
        var entry = a.find(id(5));
        a.setDirty(false);
        for (int i = 0; i < 5; i++) open(player, chest);
        check(!a.isDirty() && a.find(id(5)) == entry && ItemStack.matches(saved, chest.getItem(19)), "registered twice");
        var cabinet = (Container) level.getBlockEntity(new BlockPos(8, 80, 14));
        open(player, cabinet);
        for (var entity : level.getAllEntities()) {
            if (entity instanceof MinecartChest cart) open(player, cart);
            if (entity instanceof ChestBoat boat) open(player, boat);
        }
        for (int n : List.of(12, 19, 20)) check(a.find(id(n)) != null, "vehicle or mod cabinet " + n);
        var shrine = (BlockEntityShrine) level.getBlockEntity(new BlockPos(12, 80, 14));
        var pot = (DecoratedPotBlockEntity) level.getBlockEntity(new BlockPos(5, 80, 14));
        check(a.find(id(17)) == null && a.find(id(18)) == null, "sealed one-slot blocks");
        // Move to a player slot to exercise changing inventory contents after initial sync.
        var guest = shrine.extractStorageItem();
        player.getInventory().setItem(24, guest);
        player.getInventory().setItem(25, pot.getTheItem());
        pot.setTheItem(ItemStack.EMPTY);
        player.inventoryMenu.broadcastChanges();
        check(a.find(id(17)) != null && a.find(id(18)) != null, "changes after opening inventory");
        shrine.insertStorageItem(player.getInventory().removeItemNoUpdate(24));
        pot.setTheItem(player.getInventory().removeItemNoUpdate(25));
        pot.setChanged();
        player.inventoryMenu.broadcastChanges();
        savePlayer(player);
        check(!level.hasChunkAt(BARREL) && !level.getServer().getLevel(Level.NETHER).hasChunkAt(CRATE), "remote chunks forced");
        System.out.println("TLM_PROBE CHECK menu inventory, ender, chest, cart, boat, cabinet, shrine, pot; preview ignored; reopen idempotent");
    }

    private static void remote(ServerLevel level) throws Exception {
        var nether = level.getServer().getLevel(Level.NETHER);
        var a = MaidArchive.get(level);
        var barrel = (Container) level.getBlockEntity(BARREL);
        var crate = (Container) nether.getBlockEntity(CRATE);
        for (int n : List.of(2, 3, 15, 16)) check(a.find(id(n)) != null, "far entity or grave " + n);
        for (int n : List.of(4, 6, 11)) check(a.find(id(n)) == null, "closed barrel opened by chunk load " + n);
        var player = owner(level);
        open(player, barrel);
        check(converted(unbundle(unbox(barrel.getItem(26)))) && a.find(id(4)) != null && a.find(id(6)) != null, "deep box");
        var inside = unpack(level, unbundle(unbox(barrel.getItem(26))), 4);
        var nested = unbox(ItemUtil.getStack(inside.getMaidInv(), 28));
        check(converted(nested), "nested carrier missed");
        unpack(level, nested, 6);
        check(a.find(id(11)) == null, "cross-dimension sweep");
        open(owner(nether), crate);
        check(converted(crate.getItem(21)) && a.entries(level).size() == 20, "remote container");
        level.getServer().getPlayerList().op(player.nameAndId());
        var entry = a.find(id(11));
        check(a.recall(player, entry) == MaidArchive.Result.SUCCESS && a.recall(player, entry) == MaidArchive.Result.CHANGED,
                "recall after discovery");
        check(use(player, player.getMainHandItem(), 11), "recalled photo");
        afterLoad(level, false);
        System.out.println("TLM_PROBE CHECK 20 distinct UUIDs, grave, nested carriers, recall, release, restore and consumption");
    }

    private static void recheck(ServerLevel level) {
        var world = MaidWorldData.get(level);
        check(world.getTombstones(OWNER).size() == 1 && world.getTombstones(OWNER).getFirst().maidId().orElseThrow().equals(id(15)),
                "duplicate grave index");
        var archive = MaidArchive.get(level);
        check(archive.entries(level).size() == 20, "restart duplicates");
        for (int n = 1; n <= 20; n++) {
            var row = archive.find(id(n));
            check(row != null && row.id().equals(id(n)) && row.owner().equals(owner(n)), "after restart " + n);
            // Emit only synthetic fixture IDs. Compare these against the preflight TSV from the same source save.
            System.out.println("TLM_PROBE CHECK encountered " + row.id() + " " + row.owner() + " " + row.state());
        }
        check(converted(unbox(ItemUtil.getStack(((EntityMaid) level.getEntity(id(4))).getMaidInv(), 28))), "nested rewrite not saved");
        System.out.println("TLM_PROBE CHECK on-demand restart, records=20, remaining graves=1");
    }

    private static void missing(ServerLevel level) throws Exception {
        var barrel = (Container) level.getBlockEntity(BARREL);
        var before = barrel.getItem(26).copy();
        var player = owner(level);
        open(player, barrel);
        var stack = unbundle(unbox(barrel.getItem(26)));
        check(ItemStack.matches(before, barrel.getItem(26)) && !converted(stack) && !use(player, stack, 8)
                && !stack.isEmpty(), "missing dependency consumed carrier");
        check(MaidArchive.get(level).find(id(4)) == null && MaidArchive.get(level).find(id(6)) == null, "partial archive");
        // Reuse the original inner maid with an actual optional-mod stack. Both damaged entities
        // must persist without ever being exposed as an empty, healthy inventory.
        var tag = ((Container) level.getBlockEntity(CHEST)).getItem(19).get(InitDataComponent.MAID_INFO).copyTag();
        tag.store("UUID", UUIDUtil.CODEC, id(72));
        var crop = new CompoundTag();
        crop.putString("id", "farmersdelight:tomato");
        crop.putInt("count", 9);
        tag.getCompoundOrEmpty("MaidInventory").getListOrEmpty("stacks").set(8, crop);
        var grave = new CompoundTag();
        grave.store("UUID", UUIDUtil.CODEC, id(73));
        grave.store("OwnerId", UUIDUtil.CODEC, OWNER);
        grave.putString("id", "touhou_little_maid:tombstone");
        grave.put("Pos", tag.getListOrEmpty("Pos").copy());
        var bag = new CompoundTag();
        var list = new ListTag();
        for (int i = 0; i < 256; i++) list.add(i == 139 ? crop.copy() : new CompoundTag());
        bag.put("stacks", list);
        grave.put("TombstoneItems", bag);
        for (var input : List.of(tag, grave)) {
            var original = input.copy();
            var entity = EntityType.create(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), input),
                    level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false)).orElseThrow();
            check(level.addFreshEntity(entity), "damaged entity not preserved");
            var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            entity.saveWithoutId(out);
            var written = out.buildResult();
            if (entity instanceof EntityMaid maid) {
                check(maid.legacyBlocked() && MaidArchive.get(level).find(id(72)) == null, "broken live entity archived");
                check(original.get("MaidInventory").equals(written.get("MaidInventory"))
                        && original.get("fabric:attachments").equals(written.get("fabric:attachments"))
                        && !written.contains("MaidAutomation"), "blocked inventory was rewritten");
            } else {
                var tomb = (EntityTombstone) entity;
                check(tomb.legacyBlocked() && original.get("TombstoneItems").equals(written.get("TombstoneItems")),
                        "broken grave rewritten");
                check(!tomb.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO).consumesAction()
                        && !tomb.isRemoved(), "broken grave claimed");
            }
        }
        LegacyCarrierCases.missing(level, barrel, ((Container) level.getBlockEntity(CHEST)).getItem(19));
        System.out.println("TLM_PROBE CHECK missing mod preserves original nested stack, damaged live maid and grave");
    }

    private static void recovered(ServerLevel level) throws Exception {
        var archive = MaidArchive.get(level);
        var maid = (EntityMaid) level.getEntity(id(72));
        var tomb = (EntityTombstone) level.getEntity(id(73));
        check(!maid.legacyBlocked() && archive.find(id(72)) != null && !tomb.legacyBlocked(), "did not resume");
        for (var stack : List.of(ItemUtil.getStack(maid.getMaidInv(), 8), ItemUtil.getStack(tomb.getItems(), 139))) {
            check(stack.getCount() == 9 && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem())
                    .toString().equals("farmersdelight:tomato"), "unresolved crop");
        }
        var barrel = (Container) level.getBlockEntity(BARREL);
        check(!converted(unbundle(unbox(barrel.getItem(26)))), "barrel rolled forward early");
        LegacyCarrierCases.recovered(level, barrel, ((Container) level.getBlockEntity(CHEST)).getItem(19));
        var restored = unpack(level, unbundle(unbox(barrel.getItem(26))), 4);
        unpack(level, unbox(ItemUtil.getStack(restored.getMaidInv(), 28)), 6);
        check(archive.find(id(4)) != null && archive.find(id(6)) != null, "recovery missing archive");
        System.out.println("TLM_PROBE CHECK installed missing mod, recovered actual tomato stacks: maid 8, grave 139 and deep carrier");
    }

    static void savePlayer(ServerPlayer player) {
        try {
            var list = player.level().getServer().getPlayerList();
            var field = net.minecraft.server.players.PlayerList.class.getDeclaredField("playerIo");
            field.setAccessible(true);
            ((PlayerDataStorage) field.get(list)).save(player);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void afterLoad(ServerLevel level, boolean restart) {
        var player = owner(level);
        var nether = level.getServer().getLevel(Level.NETHER);
        var chest = (Container) level.getBlockEntity(CHEST);
        var barrel = (Container) level.getBlockEntity(BARREL);
        var crate = (Container) nether.getBlockEntity(CRATE);
        check(barrel.getItem(12).getCount() == 61 && barrel.getItem(12).is(Items.EMERALD), "barrel neighbor");
        var kit = chest.getItem(22).get(InitDataComponent.MAID_INFO).copyTag();
        check(kit.read("UUID", UUIDUtil.CODEC).orElseThrow().equals(id(4)), "kit data");
        check(((BlockEntityGarageKit) level.getBlockEntity(new BlockPos(3, 80, 8))).getExtraData().equals(kit)
                && ((BlockEntityStatue) level.getBlockEntity(new BlockPos(4, 80, 8))).getExtraMaidData().equals(kit),
                "display copies changed");
        var chess = chest.getItem(21);
        var state = chess.get(InitDataComponent.BOARD_STATE);
        check(state != null && state.display().author().equals("Old author") && state.display().description().equals("legacy.title")
                && ((ItemBoardState) chess.getItem()).position(chess).isPresent(), "board");
        var stale = crate.getItem(21).copy();
        check(stale.is(InitItems.SMART_SLAB_HAS_MAID) && !use(player, stale, 13)
                && player.getMainHandItem().is(InitItems.SMART_SLAB_HAS_MAID), "stale slab released");
        if (!restart) {
            var old = chest.getItem(19);
            var data = unpack(level, old, 5).getBackpackManager().getFurnaceData().getDataAccess();
            check(data.get(0) == 93 && data.get(2) == 72 && data.get(3) == 200, "oven timers");
            var stranger = FakePlayer.get(level, new GameProfile(SECOND, "Guest"));
            // A photo can be placed by a helper, but it must keep the original owner.
            check(use(stranger, chest.removeItemNoUpdate(19), 5) && stranger.getMainHandItem().isEmpty(), "old photo");
            chest.setChanged();
            var shell = barrel.getItem(26);
            var bag = unbox(shell);
            var slab = unbundle(bag);
            check(!use(stranger, slab.copy(), 8) && stranger.getMainHandItem().is(InitItems.SMART_SLAB_HAS_MAID),
                    "stranger released slab");
            check(slab.is(InitItems.SMART_SLAB_HAS_MAID) && use(player, slab, 8)
                    && player.getMainHandItem().is(InitItems.SMART_SLAB_EMPTY), "old slab");
            bag.set(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY);
            var slots = new java.util.ArrayList<>(shell.get(DataComponents.CONTAINER).allItemsCopyStream().toList());
            slots.set(2, bag);
            shell.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(slots));
            barrel.setItem(26, shell);
            barrel.setChanged();
        }
        var emptyBag = unbox(barrel.getItem(26));
        check(chest.getItem(19).isEmpty() && emptyBag.is(Items.BUNDLE)
                && emptyBag.get(DataComponents.BUNDLE_CONTENTS).isEmpty(), "saved consumption");
        for (int n : List.of(1, 2, 3, 4, 5, 11)) inspect((EntityMaid) (n == 3 ? nether : level).getEntity(id(n)), n);
        var nested = (EntityMaid) level.getEntity(id(4));
        unpack(level, unbox(ItemUtil.getStack(nested.getMaidInv(), 28)), 6);
        var rider = (EntityMaid) level.getEntity(id(14));
        inspect(rider, 14);
        check(rider.isPassenger(), "lost passenger");
        EntityTombstone original = null;
        int remote = 0;
        for (var e : nether.getAllEntities()) {
            if (e instanceof EntityTombstone grave) {
                check(id(15).equals(grave.maidId()) && grave.getOwnerId().equals(OWNER), "remote grave id");
                int gold = 0, inner = 0;
                for (int i = 0; i < grave.getItems().size(); i++) {
                    var stack = ItemUtil.getStack(grave.getItems(), i);
                    if (stack.is(Items.GOLD_INGOT)) gold += stack.getCount();
                    if (stack.is(InitItems.FILM)) {
                        // 1.0.24's blacklist can keep the box inside the film rather than the top-level grave.
                        var raw = stack.get(InitDataComponent.MAID_INFO).copyTag();
                        MaidItemStorageHelper.sanitizeFilmMaidData(raw);
                        var originalMaid = new EntityMaid(nether);
                        MaidItemStorageHelper.loadMaid(stack, originalMaid, raw);
                        unpack(level, unbox(ItemUtil.getStack(originalMaid.getMaidInv(), 29)), 16);
                        inner++;
                    }
                }
                check(gold == 15 && inner == 1, "grave inventory lost gold=" + gold + " inner=" + inner);
                remote++;
            }
        }
        check(remote == 1, "missing or duplicate remote grave");
        int carts = 0;
        int stands = 0;
        int graves = 0;
        int drops = 0;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof ItemEntity e && e.getItem().is(InitItems.SMART_SLAB_HAS_MAID)) {
                unpack(level, e.getItem(), 9);
                drops++;
            }
            if (entity instanceof MinecartChest cart) {
                unpack(level, unbox(cart.getItem(25)), 12);
                carts++;
            }
            if (entity instanceof ArmorStand stand) {
                unpack(level, stand.getOffhandItem(), 13);
                stands++;
            }
            if (entity instanceof EntityTombstone grave) {
                original = grave;
                check(id(10).equals(grave.maidId()), "grave id");
                var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
                grave.saveWithoutId(out);
                var items = out.buildResult().getCompoundOrEmpty("TombstoneItems").getListOrEmpty("stacks");
                check(items.stream().filter(t -> t.asCompound().orElseThrow().getStringOr("id", "").equals("touhou_little_maid:film")).count() == 1,
                        "film count");
                check(items.stream().anyMatch(t -> t.asCompound().orElseThrow().getStringOr("id", "").equals("minecraft:diamond")
                        && t.asCompound().orElseThrow().getIntOr("count", 0) == 12), "tombstone inventory");
                graves++;
            }
        }
        check(graves == (restart ? 0 : 1) && drops == 1 && stands == 1 && carts == 1
                && MaidArchive.get(level).entries(level).size() == 20, "stale or duplicate");
        var persisted = level.getServer().getPlayerList().loadPlayerData(player.nameAndId()).orElseThrow();
        player.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), persisted));
        unpack(level, unbox(player.getInventory().getItem(31)), 7);
        unpack(level, unbundle(player.getEnderChestInventory().getItem(20)), 8);
        checkExtras(level, player);
        var loot = (Container) level.getBlockEntity(new BlockPos(10, 80, 14));
        if (loot != null) {
            var lava = new java.util.ArrayList<Long>();
            for (int slot = 0; slot < loot.getContainerSize(); slot++) {
                var drop = loot.getItem(slot);
                if (drop.isEmpty()) continue;
                check(drop.is(InitItems.TANK_BACKPACK), "unexpected old loot");
                var amount = drop.get(InitDataComponent.TANK_BACKPACK_TAG);
                check(amount.getCompoundOrEmpty("variant").getStringOr("fluid", "").equals("minecraft:lava"), "tank loot");
                lava.add(amount.getLongOr("amount", 0));
            }
            lava.sort(Long::compareTo);
            check(lava.equals(List.of(243000L, 324000L, 729000L)), "incorrect amounts " + lava);
            System.out.println("TLM_PROBE CHECK old tank loot=" + lava);
        }
        if (!restart) {
            check(original.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO).consumesAction() && original.isRemoved(),
                    "cannot collect old grave");
        }
        int tanks = 0;
        int diamonds = 0;
        int films = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            var stack = player.getInventory().getItem(i);
            if (stack.is(InitItems.FILM)) {
                films++;
                check(!restart && ItemFilm.tryFilmToMaid(stack, level, new BlockPos(2, 80, 11), player)
                        && stack.isEmpty(), "release film");
            } else if (stack.is(InitItems.TANK_BACKPACK)) {
                check(stack.get(InitDataComponent.TANK_BACKPACK_TAG).getLongOr("amount", -1) == 162013, "grave fluid");
                tanks++;
            } else if (stack.is(Items.DIAMOND)) diamonds += stack.getCount();
        }
        check(tanks == 1 && diamonds == 12 && films == (restart ? 0 : 1), "tombstone contents");
        // The original death penalty is already in the film (76 -> 74).
        var revived = (EntityMaid) level.getEntity(id(10));
        check(revived != null && revived.isAlive() && revived.getOwnerReference().getUUID().equals(OWNER)
                && revived.getName().getString().equals("青梅🍵") && revived.getExperience() == 0
                && revived.getFavorability() == 74 && revived.getMainHandItem().isEmpty()
                && ItemUtil.getStack(revived.getMaidInv(), 2).isEmpty()
                && revived.getBackpackManager().getTankData().fluidTag().getLongOr("amount", 0) == 0,
                "revival lost identity or duplicated grave");
        if (!restart) savePlayer(player);
    }
}
