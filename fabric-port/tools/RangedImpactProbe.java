package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.api.event.ProjectileImpactEvent;
import com.github.tartaricacid.touhoulittlemaid.api.task.IRangedAttackTask;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidSnowballTargetTask;
import com.github.tartaricacid.touhoulittlemaid.entity.data.AttackListData;
import com.github.tartaricacid.touhoulittlemaid.entity.misc.MonsterType;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import com.github.tartaricacid.touhoulittlemaid.entity.task.*;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Console-only. Use real task shots; line up the flight after launch to isolate impact from random spread. */
public final class RangedImpactProbe implements DedicatedServerModInitializer {
    private static final UUID OWNER = UUID.fromString("c6de4cbd-59ca-3417-af5a-6760e70d8788");
    private Entity snowballHit;

    @Override
    public void onInitializeServer() {
        ProjectileImpactEvent.CALLBACK.register(event -> {
            if (event.getProjectile() instanceof Snowball && event.getRayTraceResult() instanceof EntityHitResult hit) {
                snowballHit = hit.getEntity();
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String lane : List.of("open", "friendly", "ignored", "same", "other", "owner", "team", "guest")) {
                dispatcher.register(Commands.literal("tlm_lane_" + lane).requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    try {
                        if (lane.equals("same")) {
                            snowball(level, maid(level, 10.5, OWNER), "moving");
                            snowball(level, maid(level, 3.5, OWNER), "near");
                            snowball(level, maid(level, 10.5, OWNER), "snow");
                            snowball(level, maid(level, 10.5, OWNER), "cow");
                        } else if (lane.equals("owner")) {
                            snowball(level, level.getServer().getPlayerList().getPlayerByName("TlmTest"), "owner");
                        }
                        for (String weapon : List.of("bow", "crossbow", "trident", "danmaku", "piercing")) {
                            shot(level, lane, weapon);
                        }
                        System.out.println("TLM_LANE done=" + lane);
                        return 1;
                    } catch (RuntimeException error) {
                        error.printStackTrace();
                        System.out.println("TLM_LANE failed=" + lane + " " + error);
                        return 0;
                    }
                }));
            }
        });
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException(reason);
    }

    private static <T extends Mob> T spawn(ServerLevel level, T mob, double x) {
        mob.setPos(x, 80, 8.5);
        mob.setNoAi(true);
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
        mob.setHealth(100);
        check(level.addFreshEntity(mob), "spawn");
        return mob;
    }

    private static EntityMaid maid(ServerLevel level, double x, UUID owner) {
        var maid = new EntityMaid(level);
        maid.setTame(true, false);
        maid.setOwnerReference(EntityReference.of(owner));
        return spawn(level, maid, x);
    }

    // Let the idle task aim and throw from its actual spawn position, including the first collision tick.
    private void snowball(ServerLevel level, LivingEntity target, String lane) {
        ServerConfig.ACTIVITY_POWER_CHANCE.set(0);
        ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
        var shooter = maid(level, 2.5, OWNER);
        var snow = shooter.blockPosition().east();
        if (lane.equals("snow")) level.setBlockAndUpdate(snow, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 4));
        shooter.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        shooter.getBrain().setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                new NearestVisibleLivingEntities(level, shooter, List.of(target)));
        var task = new MaidSnowballTargetTask(50);
        shooter.getRandom().setSeed(42);
        check(task.tryStart(level, shooter, 0), "snowball start");
        check(shooter.getFavorability() == 0, "reward before throw");
        task.tickOrStop(level, shooter, 1);
        task.tickOrStop(level, shooter, 2);
        var balls = level.getEntitiesOfClass(Snowball.class, shooter.getBoundingBox().inflate(1));
        check(balls.size() == 1, "snowball count " + balls.size());
        var ball = balls.getFirst();
        double height = ball.getY() - shooter.getY();
        check(height > 0 && Math.abs(ball.getY() - shooter.getEyeY()) < 0.2 && ball.getOwner() == shooter,
                "snowball spawn position or owner");
        check(shooter.getFavorability() == 1, "throw should award exactly once");
        if (lane.equals("moving")) shooter.move(MoverType.SELF, new Vec3(0.35, 0, 0));
        var expected = lane.equals("cow") ? spawn(level, new Cow(EntityTypes.COW, level), 5.5) : target;
        snowballHit = null;
        int ticks = 0;
        while (ticks < 12 && ball.isAlive()) {
            ball.tick();
            ticks++;
        }
        System.out.println("TLM_SNOW lane=" + lane + " height=" + height + " ticks=" + ticks + " self=" + (snowballHit == shooter)
                + " expected=" + expected.getType() + " hit=" + (snowballHit == expected) + " removed=" + !ball.isAlive());
        check(snowballHit == expected && !ball.isAlive(), "snowball missed or hit shooter");
        check(shooter.getFavorability() == 1, "impact granted a second reward");
        check(expected.getLastHurtByMob() != shooter && ball.getOwner() == null, "play provoked retaliation");
        snowballHit = null;
        shooter.discard();
        if (lane.equals("snow")) level.removeBlock(snow, false);
        if (expected != target) expected.discard();
        if (target instanceof EntityMaid) target.discard();
    }

    private static Projectile launch(ServerLevel level, EntityMaid maid, Cow cow, String weapon) {
        IRangedAttackTask task = switch (weapon) {
            case "bow" -> new TaskBowAttack();
            case "trident" -> new TaskTridentAttack();
            case "danmaku" -> new TaskDanmakuAttack();
            default -> new TaskCrossBowAttack();
        };
        var stack = new ItemStack(switch (weapon) {
            case "bow" -> Items.BOW;
            case "trident" -> Items.TRIDENT;
            case "danmaku" -> InitItems.HAKUREI_GOHEI;
            default -> Items.CROSSBOW;
        });
        if (stack.is(Items.CROSSBOW)) {
            if (weapon.equals("piercing")) stack.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.PIERCING), 3);
            stack.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.of(new ItemStackTemplate(Items.ARROW)));
            check(CrossbowItem.isCharged(stack), "not loaded");
        }
        maid.setItemSlot(EquipmentSlot.MAINHAND, stack);
        if (weapon.equals("bow")) maid.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.ARROW));
        maid.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, cow);
        maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(cow));
        task.performRangedAttack(maid, cow, 1);
        var shots = level.getEntitiesOfClass(Projectile.class, maid.getBoundingBox().inflate(3), p -> p.getOwner() == maid);
        check(shots.size() == 1, weapon + " count=" + shots.size());
        var p = shots.getFirst();
        check((p instanceof EntityDanmaku) == weapon.equals("danmaku") && (p instanceof ThrownTrident) == weapon.equals("trident"), "type");
        check(!(p instanceof AbstractArrow a) || a.getPierceLevel() == (weapon.equals("piercing") ? 3 : 0), "pierce level");
        check(!(p instanceof ThrownTrident t) || t.pickup == AbstractArrow.Pickup.CREATIVE_ONLY, "trident duplication");
        check(maid.getMainHandItem() == stack && maid.getOffhandItem().isEmpty() && !CrossbowItem.isCharged(stack), "ammo");
        return p;
    }

    private static void shot(ServerLevel level, String lane, String weapon) {
        boolean piercing = weapon.equals("piercing");
        var shooter = maid(level, 2.5, OWNER);
        var cow = spawn(level, new Cow(EntityTypes.COW, level), 10.5);
        LivingEntity blocker = switch (lane) {
            case "same" -> maid(level, 6.5, OWNER);
            case "other" -> maid(level, 6.5, new UUID(0, 1234));
            case "ignored" -> spawn(level, new Sheep(EntityTypes.SHEEP, level), 6.5);
            case "owner" -> level.getServer().getPlayerList().getPlayerByName("TlmTest");
            case "guest", "team" -> level.getServer().getPlayerList().getPlayerByName("TlmGuest");
            default -> null;
        };
        if (blocker != null) {
            check(Math.abs(blocker.getX() - 6.5) < 0.01 && Math.abs(blocker.getZ() - 8.5) < 0.01, "lane position");
            if (lane.equals("guest")) {
                // Isolate each non-allied positive control from the previous hit's immunity frames.
                blocker.setHealth(20);
                blocker.invulnerableTime = 0;
                blocker.setDeltaMovement(0, 0, 0);
            }
        } else check(lane.equals("open") || lane.equals("friendly"), "missing player");
        float before = blocker == null ? 0 : blocker.getHealth();
        var front = piercing ? spawn(level, new Cow(EntityTypes.COW, level), 5.25) : null;
        var list = (AttachmentTarget) shooter;
        var key = BuiltInRegistries.ENTITY_TYPE.getKey(cow.getType());
        list.setAttached(AttackListData.TYPE, new AttackListData(Map.of(key, MonsterType.HOSTILE)));
        var p = launch(level, shooter, cow, weapon);
        if (lane.equals("friendly")) list.setAttached(AttackListData.TYPE, new AttackListData(Map.of(key, MonsterType.FRIENDLY)));
        p.setPos(4, 80.8, 8.5);
        p.setDeltaMovement(piercing ? 3.15 : p.getDeltaMovement().length(), 0, 0);
        int ticks = 0;
        while (ticks < 20 && p.isAlive() && cow.getHealth() == 100) {
            p.tick();
            ticks++;
        }
        System.out.println("TLM_FLIGHT lane=" + lane + " weapon=" + weapon + " id=" + p.getId()
                + " online=" + (shooter.getOwner() != null) + " allied=" + (blocker != null && shooter.isAlliedTo(blocker))
                + " wear=" + shooter.getMainHandItem().getDamageValue() + " front=" + (front == null ? 0 : 100 - front.getHealth())
                + " blocked=" + (blocker == null ? 0 : before - blocker.getHealth()) + " target=" + (100 - cow.getHealth())
                + " ticks=" + ticks + " x=" + p.getX());
        if (p.isAlive()) p.discard();
        if (front != null) front.discard();
        if (blocker instanceof Mob) blocker.discard();
        cow.discard();
        shooter.discard();
    }
}
