package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition;
import com.github.tartaricacid.touhoulittlemaid.datapack.resources.BoardStateDataReloadListener;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.BoardState;
import com.github.tartaricacid.touhoulittlemaid.item.ItemBoardState;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Dedicated-server fixture: inspect loaded pools, then actually unpack one disposable chest. */
public final class LootProbe implements DedicatedServerModInitializer {
    private static final BlockPos DRAW = new BlockPos(8, 80, 8);
    private static final BlockPos KEEP = new BlockPos(10, 80, 8);

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            dispatcher.register(Commands.literal("tlm_test_loot").requires(source -> source.getEntity() == null)
                    .executes(ctx -> {
                        snapshot(ctx.getSource().getLevel());
                        return 1;
                    }));
            dispatcher.register(Commands.literal("tlm_test_layers").requires(source -> source.getEntity() == null)
                    .executes(ctx -> {
                        layers(ctx.getSource().getLevel());
                        return 1;
                    }));
            dispatcher.register(Commands.literal("tlm_test_kept").requires(source -> source.getEntity() == null)
                    .executes(ctx -> {
                        var chest = (ChestBlockEntity) ctx.getSource().getLevel().getBlockEntity(KEEP);
                        System.out.println("TLM_KEPT " + new Gson().toJson(board(chest.getItem(0))));
                        return 1;
                    }));
        });
    }

    private static void snapshot(ServerLevel level) {
        var registry = level.getServer().reloadableRegistries();
        var ops = registry.lookup().createSerializationContext(JsonOps.INSTANCE);
        var additions = new TreeMap<String, List<JsonObject>>();
        registry.lookup().lookupOrThrow(Registries.LOOT_TABLE).listElementIds().forEach(key -> {
            if (!key.identifier().getNamespace().equals("minecraft")) return;
            var table = registry.getLootTable(key);
            if (table.getParamSet() != LootContextParamSets.CHEST && table.getParamSet() != LootContextParamSets.FISHING) return;
            var json = LootTable.DIRECT_CODEC.encodeStart(ops, table).getOrThrow().getAsJsonObject();
            var pools = new ArrayList<JsonObject>();
            if (json.has("pools")) {
                for (var pool : json.getAsJsonArray("pools")) {
                    if (pool.toString().contains("touhou_little_maid:")) pools.add(pool.getAsJsonObject());
                }
            }
            additions.put(key.identifier().toString(), pools);
        });
        var chest = (ChestBlockEntity) level.getBlockEntity(DRAW);
        var rolls = new TreeMap<String, List<Roll>>();
        for (var key : List.of(BuiltInLootTables.WOODLAND_MANSION, BuiltInLootTables.PILLAGER_OUTPOST,
                BuiltInLootTables.STRONGHOLD_LIBRARY, BuiltInLootTables.VILLAGE_CARTOGRAPHER)) {
            var samples = new ArrayList<Roll>();
            for (int i = 1; i <= 128; i++) samples.add(unpack(chest, key, 104729L * i));
            rolls.put(key.identifier().toString(), samples);
        }
        Gson gson = new Gson();
        System.out.println("TLM_POOLS " + gson.toJson(additions));
        System.out.println("TLM_ROLLS " + gson.toJson(rolls));
        var sizes = new TreeMap<String, Integer>();
        for (var type : BoardPosition.Type.values()) sizes.put(type.name(), BoardStateDataReloadListener.get(type).size());
        System.out.println("TLM_SIZES " + gson.toJson(sizes));
    }

    private record Board(String id, BoardState state) {}
    private record Roll(int cameras, int damage, int cakes, int orbs, int shrines, int power, int boards, Board board) {}

    private static Board board(ItemStack stack) {
        if (!(stack.getItem() instanceof ItemBoardState item) || stack.getCount() != 1) {
            throw new IllegalStateException("Not one puzzle: " + stack);
        }
        BoardState state = stack.get(InitDataComponent.BOARD_STATE);
        if (state != null && item.position(stack).isEmpty()) throw new IllegalStateException("Invalid board: " + state);
        return new Board(BuiltInRegistries.ITEM.getKey(item).toString(), state);
    }

    private static void layers(ServerLevel level) {
        var chest = (ChestBlockEntity) level.getBlockEntity(DRAW);
        var kept = (ChestBlockEntity) level.getBlockEntity(KEEP);
        var samples = new TreeMap<String, List<Board>>();
        for (String name : List.of("positive", "zero", "large", "empty", "absent")) {
            var key = ResourceKey.create(Registries.LOOT_TABLE, IdentifierUtil.modLoc("test/" + name));
            var draws = new ArrayList<Board>();
            for (int i = 1; i <= 64; i++) {
                Roll roll = unpack(chest, key, 104729L * i);
                if (roll.boards != 1) throw new IllegalStateException("Expected one board for " + key);
                draws.add(roll.board);
                if (i == 1 && name.equals("positive") && kept.getItem(0).isEmpty()) {
                    for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                        if (chest.getItem(slot).getItem() instanceof ItemBoardState) {
                            kept.setItem(0, chest.getItem(slot).copy());
                        }
                    }
                }
            }
            samples.put(name, draws);
        }
        System.out.println("TLM_LAYERS " + new Gson().toJson(samples));
    }

    private static Roll unpack(ChestBlockEntity chest, ResourceKey<LootTable> key, long seed) {
        chest.clearContent();
        chest.setLootTable(key, seed);
        int cameras = 0, damage = 0, cakes = 0, orbs = 0, shrines = 0, power = 0, boards = 0;
        Board puzzle = null;
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            var stack = chest.getItem(slot);
            if (stack.isEmpty()) continue;
            if (stack.is(InitItems.CAMERA)) {
                cameras += stack.getCount();
                damage = stack.getDamageValue();
            } else if (stack.is(Items.CAKE)) cakes += stack.getCount();
            else if (stack.is(InitItems.ULTRAMARINE_ORB_ELIXIR)) orbs += stack.getCount();
            else if (stack.is(InitItems.SHRINE)) shrines += stack.getCount();
            else if (stack.is(InitItems.POWER_POINT)) power += stack.getCount();
            else if (stack.getItem() instanceof ItemBoardState) {
                boards += stack.getCount();
                puzzle = board(stack);
            }
        }
        if (chest.getLootTable() != null) throw new IllegalStateException("Chest did not unpack " + key);
        return new Roll(cameras, damage, cakes, orbs, shrines, power, boards, puzzle);
    }
}
