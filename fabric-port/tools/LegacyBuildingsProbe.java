package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityAltar;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityGomoku;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityPicnicMat;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBox;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityChair;
import com.github.tartaricacid.touhoulittlemaid.entity.monster.EntityFairy;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The same tests compile separately against the original and replacement JARs. */
public final class LegacyBuildingsProbe implements DedicatedServerModInitializer {
    private static final BlockPos POST = new BlockPos(4, 82, 6);
    private static final BlockPos CENTER = new BlockPos(3, 90, 3);
    private static final UUID OWNER = new UUID(14, 52);
    private static final Path BEFORE = Path.of("original-buildings.nbt");
    private static final AABB AREA = new AABB(0, 79, 0, 16, 99, 16);

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String stage : List.of("build", "record", "load", "take")) {
                dispatcher.register(Commands.literal("tlm_buildings_" + stage).requires(s -> s.getEntity() == null)
                        .executes(ctx -> {
                            try {
                                var level = ctx.getSource().getLevel();
                                if (stage.equals("build")) build(level);
                                else compare(level, stage.equals("record"));
                                if (stage.equals("take")) take(level);
                                System.out.println("TLM_PROBE PASS buildings " + stage);
                                return 1;
                            } catch (Throwable failure) {
                                failure.printStackTrace();
                                System.out.println("TLM_PROBE FAIL buildings " + stage);
                                return 0;
                            }
                        }));
            }
        });
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void build(ServerLevel level) {
        var first = FakePlayer.get(level, new GameProfile(OWNER, "OldBuilder"));
        var hand = InteractionHand.MAIN_HAND;
        var gohei = new ItemStack(InitItems.HAKUREI_GOHEI);
        first.setItemInHand(hand, gohei);
        var click = new BlockPos(8, 83, 4);
        gohei.useOn(new UseOnContext(first, hand, new BlockHitResult(Vec3.atCenterOf(click), Direction.UP, click, false)));
        check(level.getBlockEntity(POST) instanceof BlockEntityAltar, "old altar did not form");
        var gomoku = (BlockEntityGomoku) level.getBlockEntity(new BlockPos(9, 90, 9));
        gomoku.setChessData(7, 7, 1);
        gomoku.setChessData(8, 7, 2);
        gomoku.setChanged();
        var chair = new EntityChair(level);
        chair.setPos(13.5, 90, 13.5);
        chair.setOwner(first);
        chair.setModelId("custom:old_cushion");
        chair.setMountedHeight(1.25f);
        chair.setNoGravity(true);
        check(level.addFreshEntity(chair), "old chair missing");
    }

    private static <T extends Entity> T auxiliary(ServerLevel level, Class<T> type, CompoundTag rows, String... fields) {
        var found = level.getEntitiesOfClass(type, AREA);
        check(found.size() == 1, "wrong " + type.getSimpleName() + " count " + found.size());
        var entity = found.getFirst();
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        entity.saveWithoutId(out);
        var saved = out.buildResult();
        check(!saved.contains("LiequanHeldEntityData"), "valid entity held " + type.getSimpleName());
        var values = new CompoundTag();
        values.putString("UUID", entity.getStringUUID());
        for (var field : fields) {
            check(saved.contains(field), "missing old entity field " + field);
            values.put(field, saved.get(field));
        }
        rows.put(type.getSimpleName(), values);
        return entity;
    }

    private static void compare(ServerLevel level, boolean record) throws Exception {
        var rows = new CompoundTag();
        int altars = 0;
        int mats = 0;
        int posts = 0;
        for (var pos : BlockPos.betweenClosed(0, 80, 0, 15, 92, 15)) {
            var block = level.getBlockEntity(pos);
            if (block == null) continue;
            var data = block.saveCustomOnly(level.registryAccess());
            check(!data.contains("LiequanHeldBlockData"), "valid block held at " + pos + " " + data.keySet());
            if (block instanceof BlockEntityAltar altar) {
                altars++;
                if (altar.isCanPlaceItem()) posts++;
            }
            if (block instanceof BlockEntityPicnicMat mat) {
                mats++;
                check(CENTER.equals(mat.getCenterPos()), "mat center " + pos);
            }
            rows.put(pos.toShortString(), data);
        }
        check(altars == 38 && posts == 6 && mats == 25, "wrong structure " + altars + "/" + posts + "/" + mats);
        check(rows.size() == 72, "wrong block count " + rows.size());
        check(rows.getCompoundOrEmpty(new BlockPos(1, 90, 13).toShortString()).getStringOr("BedColor", "").equals("blue"), "old bed");
        check(rows.getCompoundOrEmpty(new BlockPos(3, 90, 10).toShortString()).getCompoundOrEmpty("ExtraData").getIntOr("Age", 0) == -34,
                "old kit display data");
        check(rows.getCompoundOrEmpty(new BlockPos(5, 90, 10).toShortString()).getCompoundOrEmpty("ExtraMaidData")
                .getStringOr("id", "").equals("minecraft:cat"), "old sculpture data");
        var broom = auxiliary(level, EntityBroom.class, rows, "Owner");
        check(broom.getOwnerReference().getUUID().equals(OWNER), "old broom owner");
        var box = auxiliary(level, EntityBox.class, rows, "TextureIndex", "OpenStage");
        check(box.getTextureIndex() == 5 && box.getOpenStage() == 0, "old box");
        var fairy = auxiliary(level, EntityFairy.class, rows, "FairyType", "IsBaby");
        check(fairy.getFairyTypeOrdinal() == 5 && fairy.isBaby(), "old fairy");
        var seats = level.getEntitiesOfClass(EntityChair.class, AREA);
        check(seats.size() == 1, "chair count " + seats.size());
        var chair = seats.getFirst();
        check(chair.getMountedHeight() == 1.25f && chair.getModelId().equals("custom:old_cushion")
                && chair.getOwnerReference().getUUID().equals(OWNER), "chair data");
        rows.putString("Chair", chair.getStringUUID());
        if (record) {
            check(!Files.exists(BEFORE), "would replace reference");
            NbtIo.writeCompressed(rows, BEFORE);
        } else {
            var before = NbtIo.readCompressed(BEFORE, NbtAccounter.create(4L << 20));
            check(rows.keySet().equals(before.keySet()) && rows.get("Chair").equals(before.get("Chair")), "identity");
            var changes = new ArrayList<String>();
            for (var key : before.keySet()) {
                var now = rows.getCompoundOrEmpty(key);
                for (var field : before.getCompoundOrEmpty(key).entrySet()) {
                    if (!field.getValue().equals(now.get(field.getKey()))) changes.add(key + "/" + field.getKey());
                }
            }
            check(changes.isEmpty(), "changed original fields " + changes);
        }
        System.out.println("TLM_PROBE CHECK 72 blocks, 38 altar/6 posts, 25 mats, 3 games, beacon, switcher,"
                + " bed, keyboard, statue, kit, 4 entity identities and settings");
    }

    private static void take(ServerLevel level) {
        var player = FakePlayer.get(level, new GameProfile(OWNER, "OldBuilder"));
        var altar = (BlockEntityAltar) level.getBlockEntity(POST);
        var all = List.copyOf(altar.getBlockPosList().getData());
        check(all.size() == 38 && altar.getStorageItem().is(Items.DIAMOND), "missing old offering");
        InitBlocks.ALTAR.playerWillDestroy(level, POST, level.getBlockState(POST), player);
        level.setBlock(POST, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        for (var pos : all) {
            if (pos.equals(POST)) continue;
            var state = level.getBlockState(pos);
            check(!state.isAir() && !state.is(InitBlocks.ALTAR), "did not unform " + pos);
        }
        var corner = CENTER.offset(2, 0, 2);
        InitBlocks.PICNIC_MAT.playerWillDestroy(level, corner, level.getBlockState(corner), player);
        var drops = level.getEntitiesOfClass(ItemEntity.class, AREA).stream().map(ItemEntity::getItem).toList();
        check(drops.stream().filter(s -> s.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum() == 1, "diamond drop");
        var baskets = drops.stream().filter(s -> s.is(InitItems.PICNIC_BASKET)).toList();
        check(baskets.size() == 1, "basket count");
        var food = baskets.getFirst().get(net.minecraft.core.component.DataComponents.CONTAINER).allItemsCopyStream().toList();
        check(food.size() == 9 && food.get(8).is(Items.APPLE) && food.get(8).getCount() == 11, "basket slot");
        System.out.println("TLM_PROBE CHECK one diamond, 37 altar materials restored, basket slot 8 x11");
    }
}
