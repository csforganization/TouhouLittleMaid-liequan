package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.admin.AdminSettings;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class RecallBellProbe implements DedicatedServerModInitializer {
    private static final BlockPos STORE = new BlockPos(2050, 80, 2050);
    private static final BlockPos RETURNED = new BlockPos(2, 80, 2);
    private static final UUID OTHER = new UUID(0, 29202);
    private static final String[] NAMES = {"雪见", "朝雾", "星野", "月影", "红叶", "琉璃", "桑葚", "春雪"};
    private static final String[] STATES = {"active", "stored", "slab", "photo", "film", "unloaded", "active", "active"};

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static UUID id(int i) {
        return new UUID(0, 8500 + i);
    }

    private static void create(ServerLevel level, int index, UUID owner, Container chest) {
        var maid = new EntityMaid(level);
        maid.setUUID(id(index));
        maid.setOwnerReference(EntityReference.of(owner));
        maid.setCustomName(Component.literal(index < 0 ? "禁用名字" : NAMES[index]));
        maid.setNoAi(true);
        maid.setNoGravity(true);
        maid.setPersistenceRequired();
        // Follow mode deliberately rescues the maid before a distant section unloads.
        if (index == 5) maid.setHomeModeEnable(true);
        boolean distant = index >= 2 && index <= 5;
        maid.snapTo(distant ? STORE.above() : new BlockPos(5 + index, 80, 5), 0, 0);
        ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, new ItemStack(Items.DIAMOND, 10 + index));
        if (index == 0) {
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, new ItemStack(Items.CHERRY_SAPLING, 3));
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 2, new ItemStack(Items.DIAMOND_HOE));
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 3, new ItemStack(Items.COOKED_BEEF, 12));
            ItemsUtil.setStackInSlot(maid.getMaidBauble(), 1, new ItemStack(InitItems.INVENTORY_ASTROLABE));
        }
        check(level.addFreshEntity(maid), "add " + index);
        if (index == 1) {
            maid.discard();
        } else if (index == 2 || index == 3) {
            var carrier = new ItemStack(index == 2 ? InitItems.SMART_SLAB_HAS_MAID : InitItems.PHOTO);
            MaidItemStorageHelper.saveMaid(carrier, maid, tag -> {});
            maid.discard();
            chest.setItem(index, carrier);
        } else if (index == 4) {
            maid.remove(Entity.RemovalReason.KILLED);
        }
    }

    private static void setup(ServerLevel level, ServerPlayer player) {
        level.setBlockAndUpdate(RETURNED, Blocks.BARREL.defaultBlockState());
        var chest = (Container) level.getBlockEntity(STORE);
        for (int i = 0; i < NAMES.length; i++) {
            create(i == 6 ? level.getServer().getLevel(Level.NETHER) : level, i, player.getUUID(), chest);
        }
        chest.setChanged();
    }

    private static void validate(ServerLevel level, ServerPlayer player) {
        var archive = MaidArchive.get(level);
        check(!level.hasChunkAt(STORE) && !loaded(level, 5), "distant storage or maid loaded");
        for (int i = 0; i < NAMES.length; i++) {
            var row = archive.find(id(i));
            check(row != null && row.state().equals(STATES[i]) && row.owner().equals(player.getUUID()), "row " + i + " " + row);
        }
    }

    private static boolean loaded(ServerLevel level, int i) {
        try {
            var field = ServerLevel.class.getDeclaredField("entityManager");
            field.setAccessible(true);
            return ((PersistentEntitySectionManager<?>) field.get(level)).isLoaded(id(i));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void accept(ServerLevel level, ServerPlayer player, int i) {
        var hand = (i & 1) == 0 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        var stack = player.getItemInHand(hand);
        var archive = MaidArchive.get(level);
        check(stack.is(InitItems.PHOTO) && stack.getCount() == 1, "receipt in wrong hand " + i);
        var tag = stack.get(InitDataComponent.MAID_INFO).copyTag();
        check(tag.read(Entity.TAG_UUID, UUIDUtil.CODEC).orElseThrow().equals(id(i))
                && tag.read("Owner", UUIDUtil.CODEC).orElseThrow().equals(player.getUUID()), "wrong owner or UUID");
        var entry = archive.find(id(i));
        check(entry.generation() == 1 && entry.state().equals("photo")
                && tag.getLongOr(MaidArchive.GENERATION, 0) == 1, "duplicate recall " + entry);
        for (var dimension : level.getServer().getAllLevels()) {
            check(!loaded(dimension, i), "old maid retained " + i);
        }
        check(!level.hasChunkAt(STORE), "loaded chest or maid chunk");
        check(player.getInventory().getFreeSlot() < 0, "expected full inventory");
        for (int slot = 0; slot < 36; slot++) {
            if (slot == player.getInventory().getSelectedSlot()) continue;
            var item = player.getInventory().getItem(slot);
            check(item.is(Items.STONE) && item.getCount() == 64, "collateral inventory edit");
        }
        check(hand == InteractionHand.OFF_HAND ? player.getMainHandItem().is(Items.STICK)
                : player.getOffhandItem().is(Items.FEATHER), "changed opposite hand");
        ((Container) level.getBlockEntity(RETURNED)).setItem(i, stack);
        player.setItemInHand(hand, ItemStack.EMPTY);
        player.inventoryMenu.broadcastChanges();
    }

    private static EntityMaid read(ServerLevel level, ItemStack stack, int index) {
        var maid = new EntityMaid(level);
        MaidItemStorageHelper.loadMaid(stack, maid, stack.get(InitDataComponent.MAID_INFO).copyTag());
        maid.snapTo(3.5 + index, 80, 8.5, 0, 0);
        check(maid.getUUID().equals(id(index)), "wrong stored copy");
        return maid;
    }

    private static void release(ServerLevel level) {
        var old = (Container) level.getBlockEntity(STORE);
        var results = (Container) level.getBlockEntity(RETURNED);
        for (int i : List.of(2, 3)) {
            var carrier = old.getItem(i);
            check(carrier.is(i == 2 ? InitItems.SMART_SLAB_HAS_MAID : InitItems.PHOTO), "storage was modified");
            check(!MaidItemStorageHelper.tryAddRestoredMaid(level, read(level, carrier, i)), "old carrier still usable");
        }
        for (int i = 0; i <= 6; i++) {
            check(!loaded(level, i), "old entity reappeared " + i);
            var maid = read(level, results.getItem(i), i);
            check(maid.archiveGeneration == 1 && MaidItemStorageHelper.tryAddRestoredMaid(level, maid), "release failed " + i);
            check(ItemUtil.getStack(maid.getMaidInv(), 0).getCount() == (i == 4 ? 0 : 10 + i), "wrong diamonds " + i);
            results.removeItemNoUpdate(i);
        }
        results.setChanged();
    }

    private static void verify(ServerLevel level) {
        var archive = MaidArchive.get(level);
        var all = archive.find(id(0)).owner();
        for (int i = 0; i <= 6; i++) {
            check(level.getEntity(id(i)) instanceof EntityMaid maid && maid.getOwnerReference().getUUID().equals(all)
                    && maid.archiveGeneration == 1 && ItemUtil.getStack(maid.getMaidInv(), 0).getCount() == (i == 4 ? 0 : 10 + i),
                    "reload " + i);
        }
        check(archive.find(id(-1)).owner().equals(OTHER) && archive.find(id(7)).owner().equals(OTHER), "foreign owners");
    }

    // Simulate another operator saving a new server limit while the test player is
    // offline or reviewing a recall. Only the isolated server console enters here.
    private static void global(double next) throws ReflectiveOperationException {
        var save = AdminSettings.class.getDeclaredMethod("save", Map.class, Map.class);
        save.setAccessible(true);
        var previous = Map.of("power_limit", (double) ServerConfig.playerPowerLimit());
        check((boolean) save.invoke(null, previous, Map.of("power_limit", next)), "server limit");
        check(ServerConfig.playerPowerLimit() == next, "limit after saving");
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            dispatcher.register(Commands.literal("tlm_bell_loaded").requires(s -> s.getEntity() == null).executes(ctx -> {
                var player = ctx.getSource().getServer().getPlayerList().getPlayerByName("TlmTest");
                boolean ready = player != null && player.isAlive() && player.connection.hasClientLoaded()
                        && !player.isInvulnerableTo(player.level(), player.damageSources().genericKill());
                System.out.println("TLM_BELL ready=" + ready);
                return ready ? 1 : 0;
            }));
            for (var action : List.of("foreign", "setup", "check", "transfer", "release", "verify", "take0",
                    "take1", "take2", "take3", "take4", "take5", "take6", "limit5", "limit8",
                    "global5", "global8", "global25", "offline", "persisted")) {
                dispatcher.register(Commands.literal("tlm_bell_" + action).requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    var player = level.getServer().getPlayerList().getPlayerByName("TlmTest");
                    try {
                        switch (action) {
                            case "foreign" -> create(level, -1, OTHER, null);
                            case "setup" -> setup(level, player);
                            case "limit5" -> PowerAttachment.setMaximum(player, 5);
                            case "limit8" -> PowerAttachment.setMaximum(player, 8);
                            case "global5" -> global(5);
                            case "global8" -> global(8);
                            case "global25" -> global(2.5);
                            case "offline" -> {
                                check(player == null && ServerConfig.playerPowerLimit() == 8, "player still online");
                                global(2.5);
                            }
                            case "persisted" -> check(ServerConfig.playerPowerLimit() == 2.5f, "lost cap");
                            case "check" -> validate(level, player);
                            case "transfer" -> {
                                var maid = (EntityMaid) level.getEntity(id(7));
                                maid.setOwnerReference(EntityReference.of(OTHER));
                                MaidArchive.get(level).track(maid, false);
                            }
                            case "release" -> release(level);
                            case "verify" -> verify(level);
                            default -> accept(level, player, Integer.parseInt(action.substring(4)));
                        }
                        System.out.println("TLM_BELL PASS " + action);
                        return 1;
                    } catch (Throwable e) {
                        e.printStackTrace();
                        System.out.println("TLM_BELL FAIL " + action + " " + e);
                        return 0;
                    }
                }));
            }
        });
    }
}
