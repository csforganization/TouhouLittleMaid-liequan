package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingItems;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;

/** Compare actual grouping against the previous ItemVariant rule. No real player or saved inventory. */
public final class KitchenStockProbe implements DedicatedServerModInitializer {
    private static final int REPEATS = 1024;
    private static volatile int count;
    private static MethodHandle compact;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_kitchen_stock").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        compact = MethodHandles.privateLookupIn(CookingItems.class, MethodHandles.lookup())
                                .findStatic(CookingItems.class, "compact", MethodType.methodType(List.class, List.class));
                        check();
                        System.out.println("TLM_PROBE PASS kitchen stock");
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                })));
    }

    @SuppressWarnings("unchecked")
    private static List<ItemStack> grouped(List<ItemStack> input) throws Throwable {
        return (List<ItemStack>) compact.invokeExact(input);
    }

    private static List<ItemStack> copies(List<ItemStack> source) {
        var result = new ArrayList<ItemStack>(source.size());
        for (var stack : source) result.add(stack.copy());
        return result;
    }

    private static void verify(List<ItemStack> source) throws Throwable {
        var expected = new LinkedHashMap<ItemVariant, Integer>();
        for (var stack : source) expected.merge(ItemVariant.of(stack), stack.getCount(), Integer::sum);
        var actual = grouped(copies(source));
        if (actual.size() != expected.size()) throw new AssertionError("variant count");
        int i = 0;
        for (var entry : expected.entrySet()) {
            var stack = actual.get(i++);
            if (!ItemVariant.of(stack).equals(entry.getKey()) || stack.getCount() != entry.getValue()) {
                throw new AssertionError("component/count/order at " + i);
            }
        }
    }

    private static void measure(String name, List<ItemStack> stacks) throws Throwable {
        verify(stacks);
        var metrics = new ServerMetrics();
        for (int round = -1; round < 4; round++) {
            int hash = 1;
            metrics.start();
            for (int i = 0; i < REPEATS; i++) {
                var actual = grouped(copies(stacks));
                hash = hash * 31 + actual.size() + actual.getFirst().getCount();
            }
            count = hash;
            if (round >= 0) metrics.finish(name, REPEATS);
        }
    }

    private static void check() throws Throwable {
        var types = BuiltInRegistries.ITEM.stream().filter(i -> i instanceof BlockItem && i != Items.AIR)
                .map(ItemStack::new).filter(s -> s.getMaxStackSize() == 64 && !s.has(DataComponents.CONTAINER))
                .limit(108).toList();
        if (types.size() != 108) throw new AssertionError("missing test stock");
        var named = new ArrayList<ItemStack>();
        var mixed = new ArrayList<ItemStack>();
        for (int i = 0; i < 32; i++) {
            var cod = new ItemStack(Items.COD, i + 1);
            cod.set(DataComponents.CUSTOM_NAME, Component.literal("Catch " + i % 7));
            named.add(cod);
            var sword = new ItemStack(Items.IRON_SWORD);
            sword.setDamageValue(i % 12);
            mixed.add(sword);
        }
        mixed.addAll(named);
        mixed.addAll(types);
        mixed.add(new ItemStack(Items.COD, 2));
        var full = new ArrayList<ItemStack>();
        for (int i = 0; i < 4; i++) {
            var box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(types.subList(i * 27, i * 27 + 27)));
            full.add(box);
            mixed.add(box);
        }
        full.addAll(types);
        verify(List.of());
        verify(List.of(new ItemStack(Items.COD)));
        var random = new Random(176);
        for (int i = 0; i < 512; i++) {
            Collections.shuffle(mixed, random);
            var batch = new ArrayList<ItemStack>();
            for (int n = random.nextInt(180); n > 0; n--) batch.add(mixed.get(random.nextInt(mixed.size())));
            verify(batch);
        }
        System.out.println("TLM_PROBE checked 512 component and quantity combinations, empty and single inputs");
        measure("small", List.of(new ItemStack(Items.BOWL), new ItemStack(Items.SUGAR), new ItemStack(Items.COD)));
        measure("full", full);
        var common = new ArrayList<ItemStack>();
        for (int i = 0; i < 108; i++) common.add(types.get(i % 7));
        measure("common", common);
        common.clear();
        for (int i = 0; i < 108; i++) common.add(types.get(i % 14));
        measure("sorting", common);
        measure("mixed", mixed);
        measure("repeat", Collections.nCopies(108, new ItemStack(Items.COD, 64)));
    }
}
