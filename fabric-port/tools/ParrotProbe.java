package dev.liequan.smoke;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.parrot.Parrot;

/** Invoke vanilla selection in a frozen scene. Never supply a sound, a target or a packet. */
public final class ParrotProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_parrot").requires(source -> source.getEntity() == null)
                        .executes(ctx -> imitate(ctx.getSource().getLevel()))));
    }

    private static int imitate(ServerLevel level) {
        Parrot bird = null;
        Mob target = null;
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof Mob mob) || !mob.isAlive() || mob.getY() < 50 || mob.getY() > 110) continue;
            if (!mob.isNoAi()) throw new IllegalStateException("Unexpected mob on the sound platform");
            if (mob instanceof Parrot found) {
                if (bird != null) throw new IllegalStateException("Multiple parrots");
                bird = found;
            } else {
                if (target != null) throw new IllegalStateException("Multiple candidates");
                target = mob;
            }
        }
        if (bird == null || target == null) throw new IllegalStateException("Missing parrot or candidate");
        int attempts = 0;
        boolean imitated;
        do {
            attempts++;
            imitated = Parrot.imitateNearbyMobs(level, bird);
        } while (!imitated && attempts < 128);
        System.out.println("TLM_MIMIC result " + BuiltInRegistries.ENTITY_TYPE.getKey(target.getType())
                + " silent=" + target.isSilent() + " birdSilent=" + bird.isSilent()
                + " imitated=" + imitated + " attempts=" + attempts);
        return imitated ? 1 : 0;
    }
}
