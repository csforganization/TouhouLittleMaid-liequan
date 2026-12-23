package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.google.gson.Gson;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** Read-only snapshot from the running server, including data-driven and reloadable entries. */
public final class RegistryProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_registries").requires(source -> source.getEntity() == null).executes(ctx -> {
                    var result = new TreeMap<String, List<String>>();
                    var lookup = ctx.getSource().getServer().reloadableRegistries().lookup();
                    lookup.listRegistries().forEach(registry -> {
                        var ids = registry.listElementIds().map(key -> key.identifier())
                                .filter(id -> id.getNamespace().equals("touhou_little_maid"))
                                .map(id -> id.getPath()).sorted().toList();
                        result.put(registry.key().identifier().toString(), ids);
                    });
                    System.out.println("TLM_REGISTRIES " + new Gson().toJson(result));
                    return 1;
                })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_spawn").requires(source -> source.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    System.out.println("TLM_SPAWN fairy=" + InitEntities.FAIRY.canSpawn(level)
                            + " husk=" + EntityTypes.HUSK.canSpawn(level) + " maid=" + InitEntities.MAID.canSpawn(level));
                    return 1;
                })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_tags").requires(source -> source.getEntity() == null)
                        .then(Commands.argument("keys", StringArgumentType.greedyString()).executes(ctx -> {
                            var keys = Set.of(StringArgumentType.getString(ctx, "keys").split(" "));
                            var result = new TreeMap<String, List<String>>();
                            var lookup = ctx.getSource().getServer().reloadableRegistries().lookup();
                            lookup.listRegistries().forEach(registry -> {
                                var id = registry.key().identifier();
                                if (!id.getNamespace().equals("minecraft")) return;
                                var prefix = id.getPath() + "/";
                                registry.listElementIds().map(key -> prefix + key.identifier()).filter(keys::contains)
                                        .forEach(key -> result.put(key, List.of()));
                                registry.listTags().forEach(tag -> {
                                    var key = prefix + "#" + tag.key().location();
                                    if (keys.contains(key) && tag.isBound()) {
                                        result.put(key, tag.stream().map(h -> h.unwrapKey().orElseThrow().identifier().toString())
                                                .sorted().toList());
                                    }
                                });
                            });
                            System.out.println("TLM_TAGS " + new Gson().toJson(result));
                            return 1;
                        }))));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_removed").requires(source -> source.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    var player = new ServerPlayer(ctx.getSource().getServer(), level,
                            new GameProfile(UUID.randomUUID(), "ListProbe"), ClientInformation.createDefault());
                    var stack = InitItems.MONSTER_LIST.getDefaultInstance();
                    player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                    var lines = stack.getTooltipLines(Item.TooltipContext.of(level), player, TooltipFlag.NORMAL);
                    boolean ok = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("touhou_little_maid:monster_list")
                            && stack.getMaxStackSize() == 1 && lines.size() == 2
                            && lines.get(1).getContents() instanceof TranslatableContents text
                            && text.getKey().equals("tooltips.touhou_little_maid.monster_list.desc")
                            && TextColor.fromLegacyFormat(ChatFormatting.DARK_RED).equals(lines.get(1).getStyle().getColor())
                            && stack.use(level, player, InteractionHand.MAIN_HAND) == InteractionResult.PASS
                            && stack.getCount() == 1 && player.getMainHandItem() == stack;
                    System.out.println("TLM_REMOVED " + ok + " stack=" + stack.getMaxStackSize() + " lines=" + lines);
                    return ok ? 1 : 0;
                })));
    }
}
