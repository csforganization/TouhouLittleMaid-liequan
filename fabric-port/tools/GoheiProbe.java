package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** Server-only fixture. Query the active data pack and the same selection helpers as EnchantmentMenu. */
public final class GoheiProbe implements DedicatedServerModInitializer {
    private static final Set<String> GOHEI = Set.of("touhou_little_maid:impeding", "touhou_little_maid:speedy",
            "touhou_little_maid:enders_ender", "touhou_little_maid:trajectory_correction", "minecraft:quick_charge", "minecraft:multishot", "minecraft:unbreaking");

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_gohei").requires(source -> source.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
                    boolean ok = check(registry, InitItems.HAKUREI_GOHEI, GOHEI);
                    ok &= check(registry, InitItems.SANAE_GOHEI, GOHEI);
                    ok &= check(registry, Items.CROSSBOW, Set.of("minecraft:piercing", "minecraft:quick_charge",
                            "minecraft:multishot", "minecraft:unbreaking"));
                    // Never join the server: use a survival inventory for vanilla menu transactions.
                    var player = new ServerPlayer(ctx.getSource().getServer(), level,
                            new GameProfile(UUID.randomUUID(), "GoheiProbe"), ClientInformation.createDefault());
                    ok &= !player.hasInfiniteMaterials();
                    var table = ContainerLevelAccess.create(level, new BlockPos(8, 80, 8));
                    for (Item item : List.of(InitItems.HAKUREI_GOHEI, InitItems.SANAE_GOHEI, Items.CROSSBOW)) {
                        ok &= checkAnvil(registry, player, item);
                        ok &= checkTable(registry, player, table, item);
                    }
                    var ender = registry.getOrThrow(EnchantmentKeys.ENDERS_ENDER);
                    ok &= ender.is(EnchantmentTags.NON_TREASURE) && !ender.is(EnchantmentTags.TREASURE)
                            && ender.is(EnchantmentTags.TRADEABLE) && ender.is(EnchantmentTags.ON_RANDOM_LOOT);
                    System.out.println("TLM_GOHEI result=" + ok + " treasure=" + ender.is(EnchantmentTags.TREASURE)
                            + " tradeable=" + ender.is(EnchantmentTags.TRADEABLE) + " loot=" + ender.is(EnchantmentTags.ON_RANDOM_LOOT));
                    return ok ? 1 : 0;
                })));
    }

    private static boolean check(Registry<Enchantment> registry, Item item, Set<String> expected) {
        ItemStack stack = item.getDefaultInstance();
        var enchantable = stack.get(DataComponents.ENCHANTABLE);
        var pool = registry.getOrThrow(EnchantmentTags.IN_ENCHANTING_TABLE);
        var candidates = new TreeSet<String>();
        var rolled = new TreeSet<String>();
        for (int level = 1; level <= 35; level++) {
            for (var entry : EnchantmentHelper.getAvailableEnchantmentResults(level, stack, pool.stream())) {
                candidates.add(entry.enchantment().unwrapKey().orElseThrow().identifier().toString());
            }
        }
        // A tag alone can produce candidates even when the table rejects an unenchanted stack.
        int cost = EnchantmentHelper.getEnchantmentCost(RandomSource.create(42L), 2, 15, stack);
        var random = RandomSource.create(42L);
        for (int i = 0; i < 512; i++) {
            for (var entry : EnchantmentHelper.selectEnchantment(random, stack, cost, pool.stream())) {
                rolled.add(entry.enchantment().unwrapKey().orElseThrow().identifier().toString());
            }
        }
        System.out.println("TLM_GOHEI " + BuiltInRegistries.ITEM.getKey(item) + " enchantable=" + stack.isEnchantable()
                + " value=" + enchantable + " cost=" + cost + " candidates=" + candidates + " rolled=" + rolled);
        return stack.isEnchantable() && enchantable != null && enchantable.value() == 1 && cost == 30
                && candidates.equals(expected) && rolled.equals(expected);
    }

    private static boolean checkAnvil(Registry<Enchantment> registry, ServerPlayer player, Item item) {
        boolean gohei = item != Items.CROSSBOW;
        var costs = new ArrayList<Integer>();
        for (ResourceKey<Enchantment> key : List.of(EnchantmentKeys.IMPEDING, EnchantmentKeys.SPEEDY,
                EnchantmentKeys.ENDERS_ENDER, EnchantmentKeys.TRAJECTORY_CORRECTION, Enchantments.QUICK_CHARGE, Enchantments.MULTISHOT,
                Enchantments.PIERCING, Enchantments.MENDING, Enchantments.SHARPNESS)) {
            var holder = registry.getOrThrow(key);
            var menu = new AnvilMenu(0, player.getInventory());
            menu.getSlot(0).set(item.getDefaultInstance());
            menu.getSlot(1).set(EnchantmentHelper.createBook(new EnchantmentInstance(holder, 1)));
            var output = menu.getSlot(2).getItem();
            if (!output.isEmpty() && (!output.is(item) || EnchantmentHelper.getItemEnchantmentLevel(holder, output) != 1)) {
                throw new IllegalStateException("Wrong anvil output for " + key + ": " + output);
            }
            costs.add(output.isEmpty() ? 0 : menu.getCost());
        }
        System.out.println("TLM_ANVIL " + BuiltInRegistries.ITEM.getKey(item) + " level1BookCosts=" + costs);
        return (gohei ? costs.equals(List.of(1, 2, 4, 2, 1, 2, 0, 2, 0)) : costs.equals(List.of(0, 0, 0, 0, 1, 2, 1, 2, 0)))
                && registry.getOrThrow(EnchantmentKeys.IMPEDING).value().getAnvilCost() == 2
                && registry.getOrThrow(EnchantmentKeys.SPEEDY).value().getAnvilCost() == 4
                && registry.getOrThrow(EnchantmentKeys.ENDERS_ENDER).value().getAnvilCost() == 8;
    }

    private static boolean checkTable(Registry<Enchantment> registry, ServerPlayer player, ContainerLevelAccess access, Item item) {
        player.setExperienceLevels(30);
        var menu = new EnchantmentMenu(0, player.getInventory(), access);
        menu.getSlot(0).set(item.getDefaultInstance());
        menu.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI, 2));
        int offer = menu.costs[2];
        boolean denied = !menu.clickMenuButton(player, 2) && menu.getGoldCount() == 2
                && player.experienceLevel == 30 && menu.getSlot(0).getItem().isEnchantable();
        menu.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI, 3));
        var clue = registry.get(menu.enchantClue[2]);
        int level = menu.levelClue[2];
        boolean applied = menu.clickMenuButton(player, 2);
        var output = menu.getSlot(0).getItem();
        System.out.println("TLM_TABLE " + BuiltInRegistries.ITEM.getKey(item) + " offer=" + offer + " denied2=" + denied
                + " applied3=" + applied + " xp=" + player.experienceLevel + " lapis=" + menu.getGoldCount()
                + " clue=" + clue.map(ref -> ref.key().identifier()) + ":" + level);
        return offer == 30 && denied && applied && player.experienceLevel == 27 && menu.getGoldCount() == 0
                && output.is(item) && !output.isEnchantable() && level > 0 && clue.isPresent()
                && EnchantmentHelper.getItemEnchantmentLevel(clue.get(), output) == level;
    }
}
