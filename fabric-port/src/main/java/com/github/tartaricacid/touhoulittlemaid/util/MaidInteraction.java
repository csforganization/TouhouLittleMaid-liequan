package com.github.tartaricacid.touhoulittlemaid.util;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 为只接受玩家的方块提供一次有界的服务端交互，不借用主人的身份、背包或权限。 */
public final class MaidInteraction {
    private static final GameProfile PROFILE = new GameProfile(UUID.fromString("31aebf27-cac2-485f-a30d-e1d78dfd97a6"), "LiequanWorker");

    private MaidInteraction() {}

    /** 斜跨区块角落时，即使两端已加载，中途也可能经过未加载区块。工作不为射线开区块。 */
    @Nullable
    public static BlockHitResult clip(EntityMaid maid, Vec3 eye, BlockPos pos, Vec3 point) {
        var level = maid.level();
        int x = Mth.floor(eye.x), z = Mth.floor(eye.z);
        if (!level.hasChunksAt(Math.min(x, pos.getX()), Math.min(z, pos.getZ()),
                Math.max(x, pos.getX()), Math.max(z, pos.getZ()))) return null;
        return level.clip(new ClipContext(eye, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, maid));
    }

    /** 棋盘与野餐垫的座位可能偏离中心两格。仅在入座前复查坐姿空间，避开棋盘自身的薄底座。 */
    public static boolean seatFree(EntityMaid maid, Vec3 seat) {
        var level = maid.level();
        double radius = maid.getBbWidth() * 0.5;
        var box = new AABB(seat.x - radius, seat.y + 0.05, seat.z - radius,
                seat.x + radius, seat.y + Math.max(0.8, maid.getBbHeight() * 0.8), seat.z + radius);
        if (!level.hasChunksAt(Mth.floor(box.minX), Mth.floor(box.minZ), Mth.floor(box.maxX), Mth.floor(box.maxZ))
                || !level.getWorldBorder().isWithinBounds(box) || !level.noBlockCollision(maid, box)) return false;
        var head = new Vec3(seat.x, box.maxY - 0.1, seat.z);
        var hit = clip(maid, maid.getEyePosition(), BlockPos.containing(head), head);
        return hit != null && hit.getType() == HitResult.Type.MISS;
    }

    /** 感知器会复用旧的可见性。只在准备出手时复查，避免关门后仍在隔墙挤奶或喂食。 */
    public static boolean visible(EntityMaid maid, LivingEntity target) {
        if (maid.level() != target.level() || !target.isAlive()) return false;
        var hit = clip(maid, maid.getEyePosition(), target.blockPosition(), target.getEyePosition());
        return hit != null && hit.getType() == HitResult.Type.MISS;
    }

    public static boolean visible(EntityMaid maid, Vec3 eye, BlockPos pos, Vec3 point) {
        var hit = clip(maid, eye, pos, point);
        return hit != null && (hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(pos));
    }

    public static boolean visible(EntityMaid maid, Vec3 eye, BlockPos pos) {
        return visible(maid, eye, pos, Vec3.atCenterOf(pos));
    }

    /** 仅捡起本次交互生成、没有指定归属的掉落物，仍遵守背包容量与拾取事件。 */
    public static ItemStack collectDrops(EntityMaid maid, AABB area, Supplier<ItemStack> action) {
        var level = (ServerLevel) maid.level();
        var before = level.getEntitiesOfClass(ItemEntity.class, area);
        var result = action.get();
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, area)) {
            if (before.contains(drop) || !drop.isAlive() || drop.getOwner() != null) continue;
            drop.setNoPickUpDelay();
            if (!WorkInventory.collect(maid, drop) && drop.isAlive()) drop.setDefaultPickUpDelay();
        }
        return result;
    }

    public static ItemStack use(EntityMaid maid, BlockPos pos, ItemStack held, boolean sneak) {
        return click(maid, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false), held, sneak);
    }

    public static ItemStack click(EntityMaid maid, BlockHitResult hit, ItemStack held, boolean sneak) {
        var pos = hit.getBlockPos();
        return perform(maid, pos, held, sneak, player -> {
            var level = player.level();
            var state = level.getBlockState(pos);
            var result = state.useItemOn(held, level, player, InteractionHand.MAIN_HAND, hit);
            if (result == net.minecraft.world.InteractionResult.TRY_WITH_EMPTY_HAND) {
                state.useWithoutItem(level, player, hit);
            }
        });
    }

    public static ItemStack perform(EntityMaid maid, BlockPos pos, ItemStack held, boolean sneak, Consumer<FakePlayer> action) {
        if (!(maid.level() instanceof ServerLevel level) || !level.isLoaded(pos)
                || !maid.isWithinHome(pos) || !pos.closerToCenterThan(maid.position(), 5)) return held;
        var player = FakePlayer.get(level, PROFILE);
        player.snapTo(maid.getX(), maid.getY(), maid.getZ(), maid.getYRot(), maid.getXRot());
        player.setShiftKeyDown(sneak);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        try {
            action.accept(player);
            return player.getMainHandItem();
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.setShiftKeyDown(false);
            var inv = player.getInventory();
            for (int slot = 0; slot < inv.getContainerSize(); slot++) {
                if (!inv.getItem(slot).isEmpty()) WorkInventory.give(maid, inv.removeItemNoUpdate(slot));
            }
        }
    }
}
