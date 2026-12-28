package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidStealEdibleMoveBlockTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidStealEdibleUseTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.CakeEdible;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.MaidEdibleBlockAction;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.Type;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;

import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.MaidEdibleBlockAction.*;

/** Isolated dedicated server. Search first, then change the site or inventory before arrival. */
public final class EdibleProbe implements ILittleMaid {
    public EdibleProbe() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String phase : new String[]{"start", "retry", "reload"}) {
                dispatcher.register(Commands.literal("tlm_edible_" + phase).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel(), phase);
                        System.out.println("TLM_CAKE done=" + phase);
                        return 1;
                    } catch (RuntimeException e) {
                        e.printStackTrace();
                        System.out.println("TLM_CAKE failed=" + phase);
                        return 0;
                    }
                }));
            }
        });
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static ItemStack cake(int id) {
        var item = new ItemStack(Items.CAKE);
        item.set(DataComponents.CUSTOM_NAME, Component.literal("cake-" + id));
        return item;
    }

    private static EntityMaid spawn(ServerLevel level, int id, BlockPos pos, int dx, boolean supply) {
        var maid = new EntityMaid(level);
        maid.setUUID(new UUID(0, 4300 + id));
        maid.setPos(pos.getX() + dx + .5, pos.getY() - (dx == 0 ? 0 : 1), pos.getZ() + .5);
        // Run the component directly with the worker standing on the prepared stone floor.
        maid.setOnGround(true);
        maid.setNoAi(true);
        maid.setHomeModeEnable(true);
        maid.setHomeTo(pos.below(), 3);
        maid.setPersistenceRequired();
        maid.setFavorability(0);
        maid.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        if (supply) check(ItemsUtil.insertItemStacked(maid.getAvailableBackpackInv(), cake(id), false, null).isEmpty(), "inventory");
        check(level.addFreshEntity(maid), "spawn " + id);
        return maid;
    }

    private static void target(ServerLevel level, EntityMaid maid, BlockPos p, MaidEdibleBlockAction action) {
        var brain = maid.getBrain();
        if (action == TRY_PLACE) brain.setMemory(InitBrains.MAID_EDIBLE_BLOCK_ACTION, TRY_STEAL);
        check(new MaidStealEdibleMoveBlockTask(.6f).tryStart(level, maid, level.getGameTime()), "search " + p);
        check(brain.isMemoryValue(InitBrains.MAID_EDIBLE_BLOCK_ACTION, action), "wrong action " + p);
        check(brain.getMemory(InitBrains.TARGET_POS).orElseThrow().currentBlockPosition().equals(p), "wrong site " + p);
        check(!brain.hasMemoryValue(MemoryModuleType.WALK_TARGET), "unnecessary walk to nearby cabinet " + p);
    }

    private static void act(ServerLevel level, EntityMaid maid, int id) {
        var use = new MaidStealEdibleUseTask(2);
        long now = level.getGameTime();
        check(use.tryStart(level, maid, now), "tryStart " + id);
        for (int tick = 0; tick <= 8 && use.getStatus() == net.minecraft.world.entity.ai.behavior.Behavior.Status.RUNNING; tick++) {
            use.tickOrStop(level, maid, now + tick);
        }
        var brain = maid.getBrain();
        System.out.println("TLM_ACTION id=" + id + " target=" + brain.getMemory(InitBrains.TARGET_POS).isPresent()
                + " walk=" + brain.getMemory(MemoryModuleType.WALK_TARGET).isPresent());
    }

    private static BlockPos pos(int i) {
        return new BlockPos(2 + 4 * ((i - 1) % 4), 81, 2 + 4 * ((i - 1) / 4));
    }

    private static void run(ServerLevel level, String phase) {
        for (int i = 1; i <= 8; i++) {
            BlockPos p = pos(i);
            if (phase.equals("start")) {
                level.setBlockAndUpdate(p.below(), InitBlocks.SNACK_CABINET.defaultBlockState());
                var a = spawn(level, i, p, -1, i <= 5 || i == 8);
                check(new CakeEdible().shouldPlaceTo(a, p, level.getBlockState(p), cake(i)), "stand " + i);
                if (i == 6 || i == 7) level.setBlockAndUpdate(p, Blocks.CAKE.defaultBlockState().setValue(CakeBlock.BITES, i == 6 ? 6 : 0));
                target(level, a, p, i <= 5 || i == 8 ? TRY_PLACE : TRY_STEAL);
                switch (i) {
                    case 2 -> spawn(level, 9, p, 0, false);
                    case 3 -> level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
                    case 4 -> level.setBlockAndUpdate(p.below(), Blocks.STONE.defaultBlockState());
                    case 5, 6 -> {
                        var b = spawn(level, i + 5, p, 1, i == 5);
                        target(level, b, p, i == 5 ? TRY_PLACE : TRY_STEAL);
                        act(level, a, i);
                        act(level, b, i + 5);
                    }
                    case 8 -> check(ItemStack.matches(ItemsUtil.extractItem(a.getAvailableBackpackInv(), 0, 1, false, null), cake(i)), "lost input");
                }
                if (i != 5 && i != 6) act(level, a, i);
                if (i == 7) {
                    target(level, a, p, TRY_STEAL);
                    check(!new MaidStealEdibleUseTask(2).tryStart(level, a, level.getGameTime()), "same tick second bite");
                    check(level.getBlockState(p).getValue(CakeBlock.BITES) == 1 && a.getFavorability() == 1, "early bite");
                    System.out.println("TLM_PROBE duplicate bite blocked; first bite and credit preserved");
                }
                continue;
            }
            if (i == 7 && phase.equals("retry")) {
                var a = (EntityMaid) level.getEntity(new UUID(0, 4307));
                act(level, a, i);
                check(a.getFavorability() == 1, "duplicate credit");
            }
            var state = level.getBlockState(p);
            System.out.println("TLM_SITE phase=" + phase + " id=" + i + " block=" + state.getBlock()
                    + " bites=" + (state.is(Blocks.CAKE) ? state.getValue(CakeBlock.BITES) : -1)
                    + " above=" + level.getBlockState(p.above()).getBlock());
        }
        if (phase.equals("start")) return;
        for (int id = 1; id <= 11; id++) {
            var m = (EntityMaid) level.getEntity(new UUID(0, 4300 + id));
            check(m.getMainHandItem().is(Items.IRON_SWORD) && m.getOffhandItem().isEmpty(), "hands " + id);
            var inv = m.getAvailableBackpackInv();
            int total = 0;
            for (int slot = 0; slot < inv.size(); slot++) {
                ItemStack stack = ItemUtil.getStack(inv, slot);
                if (stack.isEmpty()) continue;
                check(ItemStack.matches(stack, cake(id)), "changed item " + id);
                total++;
            }
            System.out.println("TLM_STOCK phase=" + phase + " id=" + id + " cakes=" + total + " points=" + m.getFavorability()
                    + " ready=" + m.getFavorabilityManager().canAdd(Type.STEAL_EDIBLE_BLOCK.getTypeName()));
        }
    }
}
