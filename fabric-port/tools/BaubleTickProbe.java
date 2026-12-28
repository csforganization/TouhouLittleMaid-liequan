package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.bauble.IMaidBauble;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.handler.BaubleItemHandler;
import com.github.tartaricacid.touhoulittlemaid.item.bauble.BaubleManager;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/** A third-party extension with an inherited tick, a passive charm, and a self-consuming charm. */
public final class BaubleTickProbe implements ILittleMaid {
    private static final StringBuilder TRACE = new StringBuilder();

    public BaubleTickProbe() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_bauble_ticks").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS bauble ticks");
                    } catch (Throwable problem) {
                        problem.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + problem);
                    }
                    return 1;
                })));
    }

    private static class Active implements IMaidBauble {
        @Override
        public void onTick(EntityMaid maid, ItemStack stack) {
            TRACE.append(stack.getCount());
        }
    }

    @Override
    public void bindMaidBauble(BaubleManager manager) {
        manager.bind(Items.STICK, new Active() {});
        manager.bind(Items.FLINT, new IMaidBauble() {
            @Override
            public void onTick(EntityMaid maid, ItemStack stack) {
                TRACE.append('F');
                stack.shrink(1);
            }
        });
        manager.bind(Items.QUARTZ, new IMaidBauble() {});
        manager.bind(Items.PAPER, new IMaidBauble() {
            @Override
            public void onTick(EntityMaid maid, ItemStack stack) {
                TRACE.append('P');
                stack.shrink(1);
                ItemsUtil.setStackInSlot(maid.getMaidBauble(), 7, new ItemStack(Items.STICK, 8));
            }
        });
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message + " " + TRACE);
    }

    private static void tick(EntityMaid maid, String expected) {
        TRACE.setLength(0);
        maid.tick();
        check(TRACE.toString().equals(expected), "expected " + expected);
    }

    private static void magnet(ServerLevel level, EntityMaid maid) {
        maid.getMaidBauble().clearAll();
        maid.setNoGravity(true);
        maid.setDeltaMovement(Vec3.ZERO);
        maid.setTame(true, false);
        maid.setOwnerReference(EntityReference.of(new UUID(171, 211)));
        maid.setPickup(true);
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.ITEM_MAGNET_BAUBLE));
        int expected = 0;
        for (int round = 0; round < 3; round++) {
            boolean disabled = round == 1;
            ServerConfig.DISABLED_BAUBLES.set(disabled ? List.of("touhou_little_maid:item_magnet_bauble") : List.of());
            var drop = new ItemEntity(level, maid.getX() + 4, maid.getY(), maid.getZ(), new ItemStack(Items.DIAMOND, 3));
            drop.setNoPickUpDelay();
            drop.setNoGravity(true);
            drop.setDeltaMovement(Vec3.ZERO);
            check(level.addFreshEntity(drop), "spawn magnet item");
            try {
                for (int i = 0; i < 60; i++) {
                    maid.tickCount++;
                    if (!disabled && (maid.tickCount + maid.getId()) % 60 == 0) expected += 3;
                    tick(maid, "");
                    int count = maid.getMaidInv().copyToList().stream().filter(s -> s.is(Items.DIAMOND))
                            .mapToInt(ItemStack::getCount).sum();
                    check(count == expected, "magnet round " + round + " tick " + i + " expected " + expected + " got " + count);
                }
                check(drop.isRemoved() != disabled, "magnet item state");
            } finally {
                if (!drop.isRemoved()) drop.discard();
            }
        }
        check(expected == 6, "magnet period");
        System.out.println("TLM_METRIC magnet period=60 distance=4 enabled=3 disabled=0 reenabled=3 total=6");
    }

    private static void run(ServerLevel level) {
        var before = ServerConfig.DISABLED_BAUBLES.get();
        var maid = new EntityMaid(level);
        maid.setNoAi(true);
        maid.setPos(8.5, 80, 8.5);
        if (!level.addFreshEntity(maid)) throw new AssertionError("Spawn failed");
        try {
            var gear = maid.getMaidBauble();
            ItemsUtil.setStackInSlot(gear, 29, new ItemStack(Items.STICK, 9));
            ItemsUtil.setStackInSlot(gear, 4, new ItemStack(Items.FLINT, 2));
            ItemsUtil.setStackInSlot(gear, 5, new ItemStack(Items.QUARTZ));
            ItemsUtil.setStackInSlot(gear, 1, new ItemStack(Items.STICK));
            tick(maid, "1F9");
            ServerConfig.DISABLED_BAUBLES.set(List.of("minecraft:stick"));
            tick(maid, "F");
            check(!gear.containsItem(Items.STICK) && !gear.containsItem(Items.FLINT), "disabled or consumed");
            ServerConfig.DISABLED_BAUBLES.set(before);
            tick(maid, "19");
            ItemsUtil.setStackInSlot(gear, 7, new ItemStack(Items.PAPER));
            tick(maid, "1P9");
            tick(maid, "189");
            check(!gear.containsItem(Items.PAPER), "replaced slot");
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            gear.serialize(output);
            var saved = output.buildResult();
            gear.clearAll();
            tick(maid, "");
            gear.deserialize(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
            tick(maid, "189");
            TRACE.setLength(0);
            check(gear.fireEvent((bauble, stack) -> {
                TRACE.append(stack.is(Items.QUARTZ) ? "Q" : "S");
                if (!stack.is(Items.QUARTZ)) return false;
                stack.shrink(1);
                return true;
            }), "cancellation ignored");
            check(TRACE.toString().equals("SQ") && !gear.containsItem(Items.QUARTZ), "short circuit");
            var contents = NonNullList.withSize(144, ItemStack.EMPTY);
            contents.set(143, new ItemStack(Items.QUARTZ));
            contents.set(65, new ItemStack(Items.QUARTZ));
            var wide = new BaubleItemHandler(contents);
            check(wide.getBaubleSlot(BaubleManager.getBauble(Items.QUARTZ)) == 65, "large accessory inventory");
            ItemsUtil.setStackInSlot(wide, 65, ItemStack.EMPTY);
            check(wide.containsItem(Items.QUARTZ) && wide.getBaubleSlot(BaubleManager.getBauble(Items.QUARTZ)) == 143, "duplicate");
            System.out.println("TLM_METRIC baubles order=1F9,F,19,1P9,189 resume=189 cancel=SQ duplicate=143");
            magnet(level, maid);
        } finally {
            ServerConfig.DISABLED_BAUBLES.set(before);
            maid.discard();
        }
    }
}
