package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.StockpotBlockEntity;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.UUID;

/** 仅酒馆与森罗同时安装时由龙头的水源回调使用。 */
public final class StockpotTap {
    private static final GameProfile TAP = new GameProfile(UUID.fromString("28ad262d-264d-43b7-a5fa-3f21b8cb31f2"), "LiequanTap");
    private static boolean unsupported;

    private StockpotTap() {}

    static boolean available() {
        return !unsupported;
    }

    public static boolean accepts(Level level, BlockPos pos, BlockState source, BlockState target) {
        if (unsupported || !source.is(Blocks.WATER_CAULDRON)
                || !Kitchen.Kind.SOUP.block.equals(BuiltInRegistries.BLOCK.getKey(target.getBlock()))
                || !KitchenWater.connected(level, pos)) return false;
        try {
            return level.getBlockEntity(pos.below()) instanceof StockpotBlockEntity pot
                    && pot.getStatus() == 0 && !pot.hasLid() && pot.isEmpty();
        } catch (LinkageError error) {
            unavailable(error);
            return false;
        }
    }

    public static void fill(ServerLevel level, BlockPos pos, BlockState source, BlockState target) {
        if (!accepts(level, pos, source, target)) return;
        // 汤锅只接受手持容器。由独立的临时交互者接收退桶，绝不借用玩家或女仆的物品。
        var player = FakePlayer.get(level, TAP);
        if (!player.getMainHandItem().isEmpty()) return;
        player.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        try {
            if (level.getBlockEntity(pos.below()) instanceof StockpotBlockEntity pot) {
                pot.addSoupBase(level, player, new ItemStack(Items.WATER_BUCKET));
            }
        } catch (LinkageError error) {
            unavailable(error);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
    }

    private static void unavailable(LinkageError error) {
        if (!unsupported) TouhouLittleMaid.LOGGER.warn("Stockpot tap interaction unavailable ({})", error.getClass().getSimpleName());
        unsupported = true;
    }
}
