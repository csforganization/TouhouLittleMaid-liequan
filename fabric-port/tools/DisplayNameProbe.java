package dev.liequan.smoke;

import com.google.gson.Gson;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/** Send the real components, not strings resolved in the server's default language. */
public final class DisplayNameProbe implements DedicatedServerModInitializer {
    private static <T> void collect(Map<String, Component> result, Registry<T> registry, String kind,
                                    Function<T, Component> name) {
        for (var id : registry.keySet()) {
            if (id.getNamespace().equals("touhou_little_maid")) {
                result.put(kind + "/" + id.getPath(), name.apply(registry.get(id).orElseThrow().value()));
            }
        }
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_names").requires(source -> source.getEntity() == null).executes(ctx -> {
                    var names = new TreeMap<String, Component>();
                    collect(names, BuiltInRegistries.BLOCK, "block", block -> block.getName());
                    collect(names, BuiltInRegistries.ITEM, "item", item -> item.getDefaultInstance().getHoverName());
                    collect(names, BuiltInRegistries.ENTITY_TYPE, "entity", type -> type.getDescription());
                    collect(names, BuiltInRegistries.ATTRIBUTE, "attribute", a -> Component.translatable(a.getDescriptionId()));
                    var keys = new TreeMap<String, String>();
                    var players = ctx.getSource().getServer().getPlayerList().getPlayers();
                    names.forEach((id, component) -> {
                        if (component.getContents() instanceof TranslatableContents text) {
                            keys.put(id, text.getKey());
                        } else {
                            keys.put(id, "literal:" + component.getString());
                        }
                        players.forEach(p -> p.sendSystemMessage(Component.literal("TLM_NAME " + id + "=").append(component)));
                    });
                    players.forEach(p -> p.sendSystemMessage(Component.literal("TLM_NAMES_END " + names.size())));
                    System.out.println("TLM_KEYS " + new Gson().toJson(keys));
                    return names.size();
                })));
    }
}
