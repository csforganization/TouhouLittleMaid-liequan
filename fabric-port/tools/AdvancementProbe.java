package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.datagen.advancement.BaseAdvancement;
import com.github.tartaricacid.touhoulittlemaid.datagen.advancement.ChallengeAdvancement;
import com.github.tartaricacid.touhoulittlemaid.datagen.advancement.FavorabilityAdvancement;
import com.github.tartaricacid.touhoulittlemaid.datagen.advancement.MaidBaseAdvancement;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.commands.Commands;

import java.util.TreeMap;
import java.util.function.Consumer;

/** Compare the built-in generators and the actual reloadable progression without granting anything. */
public final class AdvancementProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_progression").requires(source -> source.getEntity() == null).executes(ctx -> {
                    var server = ctx.getSource().getServer();
                    var lookup = server.registryAccess();
                    var ops = lookup.createSerializationContext(JsonOps.INSTANCE);
                    var generated = new TreeMap<String, JsonElement>();
                    Consumer<AdvancementHolder> save = holder -> {
                        var json = Advancement.CODEC.encodeStart(ops, holder.value()).getOrThrow();
                        if (generated.put(holder.id().toString(), json) != null) {
                            throw new IllegalStateException("Duplicate generated node " + holder.id());
                        }
                    };
                    BaseAdvancement.generate(lookup, save);
                    MaidBaseAdvancement.generate(lookup, save);
                    FavorabilityAdvancement.generate(save);
                    ChallengeAdvancement.generate(save);
                    var live = new TreeMap<String, JsonElement>();
                    for (var holder : server.getAdvancements().getAllAdvancements()) {
                        if (holder.id().getNamespace().equals("touhou_little_maid")) {
                            live.put(holder.id().toString(), Advancement.CODEC.encodeStart(ops, holder.value()).getOrThrow());
                        }
                    }
                    var mismatch = generated.entrySet().stream().filter(e -> !e.getValue().equals(live.get(e.getKey())))
                            .map(e -> e.getKey()).toList();
                    System.out.println("TLM_ADVANCEMENTS " + new Gson().toJson(live.keySet()) + " generated="
                            + generated.size() + " mismatch=" + new Gson().toJson(mismatch));
                    return 1;
                })));
    }
}
