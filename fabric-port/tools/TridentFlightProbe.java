package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.api.event.ProjectileImpactEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskTridentAttack;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;

import java.util.UUID;

/** Test server only. Fire the real task once; leave the projectile and all subsequent ticks alone. */
public final class TridentFlightProbe implements DedicatedServerModInitializer {
    private long observed = -1;

    @Override
    public void onInitializeServer() {
        ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
            if (e instanceof ThrownTrident || e.getUUID().getMostSignificantBits() == 0) {
                System.out.println("TLM_LOAD " + level.getDifficulty() + " " + e.getUUID() + " " + e.getBoundingBox());
            }
        });
        ProjectileImpactEvent.CALLBACK.register(event -> {
            if (event.getProjectile() instanceof ThrownTrident p) {
                var hit = event.getRayTraceResult();
                System.out.println("TLM_CONTACT " + p.getUUID() + " " + p.tickCount + " " + event.isCanceled() + " "
                        + (hit instanceof EntityHitResult h ? h.getEntity().getUUID() : hit.getType()));
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var level = server.overworld();
            if (level == null || level.getGameTime() == observed) return;
            observed = level.getGameTime();
            if (!(level.getEntity(new UUID(0, 18008)) instanceof EntityMaid maid)) return;
            for (var p : level.getEntitiesOfClass(ThrownTrident.class, maid.getBoundingBox().inflate(16),
                    shot -> shot.tickCount < 10 && shot.getOwner() == maid)) {
                var cow = level.getEntity(new UUID(0, 18018));
                System.out.println("TLM_TRACK " + p.tickCount + " " + p.position() + " "
                        + (cow == null ? "missing" : cow.canBeHitByProjectile() + " " + cow.getBoundingBox()));
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (int group : new int[]{0, 1}) {
                dispatcher.register(Commands.literal("tlm_trident_" + group).requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    for (int lane = 0; lane < 5; lane++) {
                        int key = 18000 + 5 * group + lane;
                        if (!(level.getEntity(new UUID(0, key)) instanceof EntityMaid m) || !m.entityTags().contains("flight")
                                || !(level.getEntity(new UUID(0, key + 10)) instanceof LivingEntity target)
                                || !m.getMainHandItem().is(Items.TRIDENT)) throw new IllegalStateException("fixture " + key);
                        new TaskTridentAttack().performRangedAttack(m, target, 1);
                        var shots = level.getEntitiesOfClass(ThrownTrident.class, m.getBoundingBox().inflate(3), t -> t.getOwner() == m);
                        if (shots.size() != 1) throw new IllegalStateException("launch " + key);
                        System.out.println("TLM_TRIDENT launch " + key + " " + shots.getFirst().getUUID());
                    }
                    System.out.println("TLM_TRIDENT done " + group);
                    return 1;
                }));
            }
        });
    }
}
