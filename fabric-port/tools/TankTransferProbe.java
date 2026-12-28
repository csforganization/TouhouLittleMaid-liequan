package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidConstants;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidStorage;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.fluid.base.SingleFluidStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;

import java.util.Locale;

/** Independent Fabric bucket providers. Only installed by the isolated transfer test. */
public final class TankTransferProbe implements ModInitializer {
    private enum Kind { PARTIAL, UNCHANGED, MISSING, FAIL_LOOKUP, FAIL_EXTRACT, FAIL_COMMIT, GOOD }

    private static final Item[] BUCKETS = new Item[Kind.values().length];
    private static final int[] CALLS = new int[Kind.values().length];

    @Override
    public void onInitialize() {
        for (var kind : Kind.values()) register(kind);
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_transfer_guard").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        exercise(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS fluid providers");
                    } catch (Throwable failure) {
                        failure.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + failure);
                    }
                    return 1;
                })));
    }

    private static void register(Kind kind) {
        var id = Identifier.fromNamespaceAndPath("summer_market", kind.name().toLowerCase(Locale.ROOT));
        var properties = new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)).stacksTo(1);
        var bucket = Registry.register(BuiltInRegistries.ITEM, id, new BucketItem(Fluids.WATER, properties));
        BUCKETS[kind.ordinal()] = bucket;
        FluidStorage.ITEM.registerForItems((stack, context) -> {
            CALLS[kind.ordinal()]++;
            if (kind == Kind.FAIL_LOOKUP) throw new IllegalStateException("test provider not ready");
            var storage = new SingleFluidStorage() {
                @Override
                protected long getCapacity(FluidVariant variant) {
                    return FluidConstants.BUCKET;
                }

                @Override
                public long extract(FluidVariant fluid, long maxAmount, TransactionContext tx) {
                    long amount = super.extract(fluid, maxAmount, tx);
                    if (amount == 0) return 0;
                    if (kind == Kind.UNCHANGED) return amount;
                    if (kind == Kind.MISSING) {
                        context.extract(ItemVariant.of(bucket), 1, tx);
                        return amount;
                    }
                    if (context.exchange(ItemVariant.of(Items.BUCKET), 1, tx) != 1) return 0;
                    if (kind == Kind.FAIL_EXTRACT) throw new IllegalStateException("interrupted after exchange");
                    if (kind == Kind.FAIL_COMMIT) tx.addOuterCloseCallback(result -> {
                        if (result == TransactionContext.Result.COMMITTED) throw new IllegalStateException("after commit");
                    });
                    return amount;
                }
            };
            storage.variant = FluidVariant.of(Fluids.WATER);
            storage.amount = kind == Kind.PARTIAL ? FluidConstants.BUCKET / 2 : FluidConstants.BUCKET;
            return storage;
        }, bucket);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static int count(EntityMaid maid, Item item) {
        return maid.getMaidInv().copyToList().stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static EntityMaid worker(ServerLevel level) {
        var maid = new EntityMaid(level);
        maid.snapTo(6.5, 80, 6.5, 0, 0);
        maid.setSchedule(MaidSchedule.ALL);
        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.TANK_BACKPACK)).orElseThrow());
        ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.IBUKI_GOURD));
        maid.getBackpackManager().automation().rule(MaidAutomation.Mode.TANK).enabled = true;
        return maid;
    }

    private static void exercise(ServerLevel level) {
        ServerConfig.TANK_INTERVAL.set(1);
        var maid = worker(level);
        var tank = maid.getBackpackManager().getTankData();
        var automation = maid.getBackpackManager().automation();
        for (int i = 0; i < BUCKETS.length; i++) ItemsUtil.setStackInSlot(maid.getMaidInv(), i, new ItemStack(BUCKETS[i]));
        for (int tick = 1; tick < 95; tick++) {
            maid.tickCount = tick;
            automation.tick(level);
            check(!Transaction.isOpen(), "unclosed transfer");
        }
        check(tank.getDataAccess().get(0) == 2000, "automatic water " + tank.getDataAccess().get(0));
        check(count(maid, Items.BUCKET) == 2, "automatic empty return");
        for (var kind : Kind.values()) {
            var type = BUCKETS[kind.ordinal()];
            boolean success = kind == Kind.GOOD || kind == Kind.FAIL_COMMIT;
            int calls = CALLS[kind.ordinal()];
            System.out.println("TLM_PROBE input=" + kind + " calls=" + calls + " balance=" + count(maid, type));
            check(calls > 0 && calls <= 3, "repeated input " + kind);
            check(count(maid, type) == (success ? 0 : 1), "changed " + kind);
        }
        var manual = worker(level);
        var data = manual.getBackpackManager().getTankData();
        for (var kind : new Kind[]{Kind.FAIL_LOOKUP, Kind.FAIL_EXTRACT, Kind.UNCHANGED}) {
            var original = new ItemStack(BUCKETS[kind.ordinal()]);
            data.setItem(0, original);
            check(data.getItem(0) == original && data.getDataAccess().get(0) == 0, "manual failure " + kind);
            data.removeItemNoUpdate(0);
        }
        data.setItem(0, new ItemStack(BUCKETS[Kind.FAIL_COMMIT.ordinal()]));
        check(data.getItem(0).isEmpty() && data.getDataAccess().get(0) == 1000 && count(manual, Items.BUCKET) == 1,
                "committed input consumed twice");
        data.setItem(1, new ItemStack(Items.BUCKET));
        check(data.getItem(1).isEmpty() && data.getDataAccess().get(0) == 0 && count(manual, Items.WATER_BUCKET) == 1,
                "manual draw after errors");
    }
}
