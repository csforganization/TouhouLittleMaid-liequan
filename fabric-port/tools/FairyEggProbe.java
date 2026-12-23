package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.monster.EntityFairy;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/** Use Mob.interact, not a direct call to the offspring callback. */
public final class FairyEggProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String stage : new String[]{"spawn", "reload"}) {
                dispatcher.register(Commands.literal("tlm_fairy_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    if (stage.equals("spawn")) spawn(level);
                    for (var e : level.getAllEntities()) {
                        if (!(e instanceof EntityFairy f)) continue;
                        System.out.println("TLM_CHILD " + f.getUUID() + " " + f.getName().getString() + " "
                                + f.getFairyTypeOrdinal() + " " + f.isBaby() + " " + f.getBbHeight() + " "
                                + f.getAttributeValue(Attributes.FLYING_SPEED) + " "
                                + f.getAttribute(Attributes.FOLLOW_RANGE).getModifiers().size());
                    }
                    System.out.println("TLM_FAIRY " + stage);
                    return 1;
                }));
            }
        });
    }

    private static void spawn(ServerLevel level) {
        var parent = new EntityFairy(level);
        parent.setPos(8.5, 80, 8.5);
        parent.finalizeSpawn(level, level.getCurrentDifficultyAt(parent.blockPosition()), EntitySpawnReason.SPAWN_ITEM_USE, null);
        parent.setBaby(false);
        parent.setCustomName(Component.literal("Parent"));
        parent.setNoAi(true);
        parent.setPersistenceRequired();
        level.addFreshEntity(parent);
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "EggTest"),
                ClientInformation.createDefault());
        for (int i = 0; i <= 16; i++) {
            var hand = i % 2 == 0 ? MAIN_HAND : OFF_HAND;
            var stack = new ItemStack(i == 0 ? Items.COW_SPAWN_EGG : InitItems.FAIRY_SPAWN_EGG, 2);
            stack.set(DataComponents.CUSTOM_NAME, Component.literal("Egg" + i));
            player.getAbilities().instabuild = i > 8;
            player.setItemInHand(hand, stack);
            var result = parent.interact(player, hand, Vec3.ZERO);
            System.out.println("TLM_EGG " + i + " " + hand + " " + result.consumesAction() + " " + stack.getCount());
            for (var e : level.getAllEntities()) {
                if (e instanceof EntityFairy f && !f.isNoAi()) {
                    f.setPersistenceRequired();
                    f.setNoAi(true);
                    f.setPos(2.5 + 3 * ((i - 1) % 4), 80, 2.5 + 3 * ((i - 1) / 4));
                }
            }
        }
    }
}
