package com.github.tartaricacid.touhoulittlemaid.compat.kaleidoscope.crop;

import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.entity.task.crop.FieldCrops;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.github.tartaricacid.touhoulittlemaid.util.TaskEquipUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** 由原镰刀负责范围、清扫附魔、粒子和耐久。只在女仆本次使用期间过滤每一格。 */
public final class SickleHarvest {
    private static final Identifier SICKLE = Identifier.parse("kaleidoscope_cookery:sickle");
    private static final TagKey<Block> BLACKLIST = TagKey.create(Registries.BLOCK,
            Identifier.parse("kaleidoscope_cookery:sickle_harvest_blacklist"));

    private record Sweep(EntityMaid maid, TaskNormalFarm farm, Player worker) {}
    private static final ScopedValue<Sweep> CURRENT = ScopedValue.newInstance();

    /** 仅在可选联动的逐格拦截实际生效后，才允许调用有范围破坏能力的工具。 */
    public interface Guarded {}

    private SickleHarvest() {}

    public static boolean sickle(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof Guarded && SICKLE.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    private static boolean supports(BlockState state) {
        if (state.is(BLACKLIST) || state.is(TagBlock.MAID_HAND_PICK_CROPS) || state.is(TagBlock.MAID_FARM_EXCLUDED)) return false;
        if (state.is(Blocks.NETHER_WART)) return true;
        // 原镰刀重置茶树年龄时会抹掉含水状态，含水茶树改走采摘交互。
        if (FieldCrops.specialHarvest(state)) return FieldCrops.isTea(state) && state.getFluidState().isEmpty();
        return state.getBlock() instanceof CropBlock && !FieldCrops.skipBase(state) && !FieldCrops.handPick(state);
    }

    public static boolean offhand(EntityMaid maid, BlockState state) {
        return sickle(maid.getOffhandItem()) && !sickle(maid.getMainHandItem()) && supports(state);
    }

    private static boolean inRange(ServerLevel level, EntityMaid maid, BlockPos pos) {
        if (!level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        if (maid.hasHome()) return maid.isWithinHome(pos);
        var owner = maid.getOwner();
        return owner != null && owner.isAlive() && !owner.isSpectator() && owner.level() == level
                && pos.closerToCenterThan(owner.position(), Math.min(8, maid.getHomeRadius()));
    }

    public static boolean allowed(ServerLevel level, Player player, BlockPos pos) {
        if (!CURRENT.isBound() || CURRENT.get().worker != player) return true;
        var sweep = CURRENT.get();
        var maid = sweep.maid;
        if (!inRange(level, maid, pos)) return false;
        var crop = level.getBlockState(pos);
        return !crop.isAir() && supports(crop) && sweep.farm.canHarvest(maid, pos, crop) && maid.canDestroyBlock(pos);
    }

    public static boolean tryHarvest(TaskNormalFarm farm, EntityMaid maid, BlockPos pos, BlockState state) {
        if (!(maid.level() instanceof ServerLevel level) || !(BuiltInRegistries.ITEM.getOptional(SICKLE).orElse(null) instanceof Guarded)
                || !supports(state) || !farm.canHarvest(maid, pos, state)) return false;
        // 搜索之后主人可能已离开。失效目标也不能退回单株收割，或让空挥消耗耐久。
        if (!pos.closerToCenterThan(maid.position(), 5) || !inRange(level, maid, pos) || !maid.canDestroyBlock(pos)) return true;
        var hand = InteractionHand.MAIN_HAND;
        if (!sickle(maid.getMainHandItem())) {
            if (sickle(maid.getOffhandItem())) hand = InteractionHand.OFF_HAND;
            else if (maid.getMainHandItem().getItem() instanceof HoeItem
                    || !TaskEquipUtil.tryEquipCarried(maid, SickleHarvest::sickle)) return false;
        }
        var tool = maid.getItemInHand(hand);
        if (maid.getCombatManager().cooldowns().isOnCooldown(tool) || maid.isUsingItem()) return true;
        // 清扫 III 最远可达五格。逐格拦截在取方块前检查加载状态，区块边缘也能使用镰刀。
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        var group = maid.getCombatManager().cooldowns().getCooldownGroup(tool);
        var remaining = MaidInteraction.collectDrops(maid, new AABB(pos).inflate(6, 2, 6), () ->
                MaidInteraction.perform(maid, pos, tool, false, worker -> {
                    if (!level.mayInteract(worker, pos)) return;
                    try {
                        ScopedValue.where(CURRENT, new Sweep(maid, farm, worker)).run(() ->
                                tool.useOn(new UseOnContext(worker, InteractionHand.MAIN_HAND, hit)));
                    } finally {
                        // FakePlayer 由同一维度的女仆共用，工具间隔由实际操作者维护。
                        worker.getCooldowns().removeCooldown(group);
                    }
                }));
        maid.setItemInHand(hand, remaining);
        maid.getCombatManager().cooldowns().addCooldown(group, 10);
        return true;
    }
}
