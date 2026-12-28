package dev.liequan.smoke;

import com.evandev.reliable_recipes.platform.Services;
import com.evandev.reliable_recipes.recipe.RecipeUndoCache;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;

/** Only the transient recipe installed by chef_screen.py is changed, in an isolated server instance. */
public final class LiveRecipeProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (boolean remove : new boolean[]{true, false}) {
                var action = remove ? "remove" : "restore";
                dispatcher.register(Commands.literal("tlm_live_" + action).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        change(ctx.getSource().getLevel(), remove);
                        System.out.println("TLM_PROBE PASS live " + action);
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL live " + action + " " + error);
                    }
                    return 1;
                }));
            }
        });
    }

    private static void change(ServerLevel level, boolean remove) {
        var server = level.getServer();
        var player = server.getPlayerList().getPlayerByName("TlmTest");
        var id = Identifier.parse("summer_market:picnic");
        var key = ResourceKey.create(Registries.RECIPE, id);
        var book = Cookbook.get(level);
        if ((book.find(id) != null) != remove || player == null) throw new AssertionError("Initial state");
        if (remove) {
            if (RecipeUndoCache.removeRecipe(server.getRecipeManager(), key) == null
                    || !Services.PLATFORM.sendDeleteRecipePacketToPlayer(player, key)) throw new AssertionError("Removal");
        } else {
            var recipe = RecipeUndoCache.restoreRecipe(server.getRecipeManager(), key);
            if (recipe == null) throw new AssertionError("Undo");
            Services.PLATFORM.sendAddRecipePacketToPlayer(player, recipe);
        }
        var next = Cookbook.get(level);
        if (next == book || (next.find(id) == null) != remove) throw new AssertionError("Stale cookbook");
    }
}
