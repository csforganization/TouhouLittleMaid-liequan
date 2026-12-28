package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityAltar;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.CorrectionCone;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.DanmakuColor;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.DanmakuType;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public final class PlayerGoheiProbe implements DedicatedServerModInitializer {
    private static final AABB AREA = new AABB(0, 77, 0, 16, 85, 16);
    private static final InteractionHand MAIN = InteractionHand.MAIN_HAND;

    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_shot").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        test(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS player gohei");
                    } catch (Throwable err) {
                        err.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + err);
                    }
                    return 1;
                })));
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static List<EntityDanmaku> fire(ServerPlayer player, int ticks, int expected) {
        return fire(player, ticks, expected, MAIN);
    }

    private static List<EntityDanmaku> fire(ServerPlayer player, int ticks, int expected, InteractionHand hand) {
        var level = player.level();
        var weapon = player.getItemInHand(hand);
        for (int i = 0; i < ticks; i++) player.getCooldowns().tick();
        var use = weapon.use(level, player, hand);
        check(!player.isUsingItem() && weapon.getUseDuration(player) == 0, "unexpected draw");
        check(use.consumesAction() == (expected != 0), "instant use at +" + ticks);
        var shots = level.getEntitiesOfClass(EntityDanmaku.class, AREA);
        check(shots.size() == expected, "expected " + expected + " got " + shots.size());
        return shots;
    }

    private static Mob spawn(ServerLevel level, EntityType<? extends Mob> type, double x, double z) {
        var mob = type.create(level, EntitySpawnReason.COMMAND);
        mob.setNoAi(true);
        mob.snapTo(x, 80.25, z, 0, 0);
        check(level.addFreshEntity(mob), "spawn");
        return mob;
    }

    private static void fly(List<EntityDanmaku> shots) {
        for (int tick = 0; tick < 60; tick++) {
            for (var bullet : shots) {
                if (!bullet.isRemoved()) bullet.tick();
                check(bullet.getZ() < 34.02, "range " + bullet.getZ());
            }
        }
        check(shots.stream().allMatch(Entity::isRemoved), "orphan shot");
    }

    private static float power(ServerPlayer player) {
        return ((AttachmentTarget) player).getAttachedOrCreate(InitDataAttachment.POWER_NUM).get();
    }

    private static void cadence(ServerLevel level, int enchantment, double perLevel, int... expected) {
        var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "TlmCadence"));
        player.snapTo(8, 80, 2, 0, 0);
        var quick = EnchantmentKeys.getEnchantmentHolder(player.registryAccess(), Enchantments.QUICK_CHARGE);
        ServerConfig.GOHEI_QUICK_CHARGE.set(perLevel);
        int last = 0;
        for (int i = 0; i <= expected.length; i++) {
            var weapon = (i % 2 == 0 ? InitItems.SANAE_GOHEI : InitItems.HAKUREI_GOHEI).getDefaultInstance();
            if (enchantment > 0) weapon.enchant(quick, enchantment);
            player.setItemInHand(MAIN, weapon);
            if (last > 0) fire(player, last - 1, 0);
            if (i == 2) {
                ServerConfig.GOHEI_COST.set(5.0);
                fire(player, 1, 0);
                ServerConfig.GOHEI_COST.set(0.0);
            }
            fly(fire(player, last > 0 && i != 2 ? 1 : 0, 1));
            if (i < expected.length) last = expected[i];
        }
        System.out.println("TLM_SHOT quick=" + enchantment + " perLevel=" + perLevel + " ticks=" + Arrays.toString(expected));
    }

    private static void offhand(ServerLevel level) {
        var off = InteractionHand.OFF_HAND;
        check(ServerConfig.GOHEI_OFFHAND.get() && ServerConfig.canFireGohei(off), "offhand default");
        for (var item : List.of(InitItems.HAKUREI_GOHEI, InitItems.SANAE_GOHEI)) {
            var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "TlmOffhand"));
            player.snapTo(8, 80, 2, 0, 0);
            var left = item.getDefaultInstance();
            var right = (item == InitItems.HAKUREI_GOHEI ? InitItems.SANAE_GOHEI : InitItems.HAKUREI_GOHEI).getDefaultInstance();
            player.setItemInHand(off, left);
            player.setItemInHand(MAIN, right);
            player.getInventory().setItem(10, new ItemStack(InitItems.POWER_POINT, 2));
            ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(0));
            ServerConfig.GOHEI_OFFHAND.set(false);
            fire(player, 0, 0, off);
            check(!player.getCooldowns().isOnCooldown(left) && !player.getCooldowns().isOnCooldown(right)
                    && power(player) == 0 && left.getDamageValue() == 0 && player.getInventory().getItem(10).getCount() == 2,
                    "disabled offhand charged for the shot");
            ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(0.25f));
            fly(fire(player, 0, 1));
            ServerConfig.GOHEI_OFFHAND.set(true);
            fire(player, 9, 0, off);
            fly(fire(player, 1, 1, off));
            fire(player, 0, 0);
            check(left.getDamageValue() == 1 && right.getDamageValue() == 1 && power(player) == 0.05f, "hand costs");
            ServerConfig.GOHEI_ENABLED.set(false);
            fire(player, 10, 0, off);
            check(power(player) == 0.05f && !player.getCooldowns().isOnCooldown(left), "offhand bypassed master switch");
            ServerConfig.GOHEI_ENABLED.set(true);
        }
        System.out.println("TLM_SHOT PASS both gohei, offhand default, disabled costs, main hand, shared timer, master switch");
    }

    private static void altar(ServerLevel level) {
        var off = InteractionHand.OFF_HAND;
        for (int i = 0; i < 4; i++) {
            var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "TlmAltar"));
            var core = new BlockPos(8, 103 + 8 * i, 4);
            player.snapTo(8.5, core.getY() - 3, 2.5, 0, 0);
            var hit = new BlockHitResult(Vec3.atCenterOf(core), Direction.NORTH, core, false);
            var left = InitItems.SANAE_GOHEI.getDefaultInstance();
            var right = InitItems.HAKUREI_GOHEI.getDefaultInstance();
            player.setItemInHand(MAIN, right);
            player.setItemInHand(off, left);
            var cd = player.getCooldowns();
            if (i >= 2) {
                cd.addCooldown(left, 10);
                cd.addCooldown(right, 10);
                cd.tick();
            }
            float remaining = cd.getCooldownPercent(left, 0);
            ServerConfig.GOHEI_ENABLED.set(false);
            ServerConfig.GOHEI_OFFHAND.set(false);
            check(!player.gameMode.useItemOn(player, level, left, off, hit).consumesAction()
                    && level.getBlockEntity(core) == null, "disabled offhand activated an altar");
            var hand = i % 2 == 0 ? MAIN : off;
            ServerConfig.GOHEI_OFFHAND.set(hand == off);
            check(player.gameMode.useItemOn(player, level, player.getItemInHand(hand), hand, hit).consumesAction()
                    && level.getBlockEntity(core) instanceof BlockEntityAltar altar && altar.isRender(), "shooting switch blocked altar");
            check(cd.getCooldownPercent(left, 0) == remaining && cd.getCooldownPercent(right, 0) == remaining
                    && left.getDamageValue() == 0 && right.getDamageValue() == 0, "activation changed shot cooldown or durability");
            ServerConfig.GOHEI_ENABLED.set(true);
            ServerConfig.GOHEI_OFFHAND.set(true);
            if (i >= 2) {
                ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(1));
                check(!player.gameMode.useItem(player, level, left, off).consumesAction() && power(player) == 1,
                        "altar interaction allowed another shot during cooldown");
            }
        }
        System.out.println("TLM_SHOT PASS altar both hands, shooting disabled, offhand denied, cooldown intact");
    }

    private static void spread(ServerLevel level) {
        check(ServerConfig.GOHEI_SPREAD.get() == 1.0, "spread default");
        var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "TlmSpread"));
        var main = InitItems.HAKUREI_GOHEI.getDefaultInstance();
        var off = InitItems.SANAE_GOHEI.getDefaultInstance();
        for (var stack : List.of(main, off)) {
            stack.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.MULTISHOT), 1);
            stack.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), EnchantmentKeys.TRAJECTORY_CORRECTION), 4);
        }
        player.setItemInHand(MAIN, main);
        player.setItemInHand(InteractionHand.OFF_HAND, off);
        for (double cap : new double[]{1, 0.25, 15, 0}) {
            ServerConfig.GOHEI_SPREAD.set(cap);
            double peak = 0, mean = 0;
            int count = 0;
            for (float pitch : new float[]{0, -90, 90, 31.5f}) {
                player.snapTo(8, 80, 2, 37.5f, pitch);
                var forward = player.getLookAngle();
                var lateral = Vec3.directionFromRotation(0, player.getYRot() - 90);
                var normal = forward.cross(lateral).normalize();
                int[] coverage = new int[3];
                for (int n = 0; n < 32; n++) {
                    var hand = n % 2 == 0 ? MAIN : InteractionHand.OFF_HAND;
                    int damage = player.getItemInHand(hand).getDamageValue();
                    ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(1));
                    if (n != 0) fire(player, 9, 0, hand);
                    var shots = fire(player, n == 0 ? 10 : 1, 3, hand);
                    check(power(player) == 0.9f && player.getItemInHand(hand).getDamageValue() == damage + 1,
                            "spread changed cost");
                    shots.sort(Comparator.comparingInt(Entity::getId));
                    for (int i = 0; i < shots.size(); i++) {
                        var bullet = shots.get(i);
                        var velocity = bullet.getDeltaMovement();
                        var axis = velocity.normalize();
                        double angle = Math.toRadians(i == 0 ? 0 : i == 1 ? -10 : 10);
                        var fixed = forward.scale(Math.cos(angle)).add(lateral.scale(Math.sin(angle))).normalize();
                        check(Math.abs(velocity.length() - 1.6f) < 1e-7 && bullet.getDamage() == (i == 0 ? 6 : 3.9f)
                                && bullet.getMagicDamage() == (i == 0 ? 4 : 2.6f) && bullet.getTotalDamage() == (i == 0 ? 10 : 6.5f)
                                && bullet.getDanmakuType() == DanmakuType.BALL && bullet.correctionCone() == CorrectionCone.IV
                                && bullet.getColor() == (hand == MAIN ? DanmakuColor.RED : DanmakuColor.GREEN), "spread changed shot");
                        double deviation = Math.toDegrees(Math.atan2(axis.cross(fixed).length(), axis.dot(fixed)));
                        check(deviation <= cap + 1e-8, "outside random cone " + cap + " got " + deviation);
                        if (cap == 0) {
                            // The vanilla zero-uncertainty addition can turn -0.0 into +0.0.
                            var old = fixed.scale(1.6f);
                            check(velocity.x == old.x && velocity.y == old.y && velocity.z == old.z,
                                    "zero spread changed fixed trajectory " + velocity + " vs " + old);
                        }
                        double side = axis.dot(normal.cross(fixed)), height = axis.dot(normal);
                        coverage[i] |= (side < 0 ? 1 : 2) | (height < 0 ? 4 : 8);
                        peak = Math.max(peak, deviation);
                        mean += deviation;
                        count++;
                        bullet.discard();
                    }
                }
                if (cap > 0) for (int mask : coverage) check(mask == 15, "missing scatter direction " + pitch);
            }
            mean /= count;
            if (cap > 0) check(peak > cap * 0.95 && mean > cap * 0.55 && mean < cap * 0.77, "spread distribution");
            System.out.println("TLM_SHOT spread=" + cap + " bullets=" + count + " mean=" + mean + " peak=" + peak);
        }
    }

    private static void highLimit(ServerLevel level) {
        var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "LargeBalance"));
        player.snapTo(8, 80, 2, 0, 0);
        var stack = new ItemStack(InitItems.POWER_POINT, 5);
        player.getInventory().setItem(35, stack);
        // Large sequences exercise the actual preflight and debit without allocating a projectile per debit.
        try {
            var payment = Class.forName("com.github.tartaricacid.touhoulittlemaid.item.ItemGohei$Payment");
            var plan = payment.getDeclaredMethod("plan", ServerPlayer.class);
            var apply = payment.getDeclaredMethod("apply", ServerPlayer.class);
            plan.setAccessible(true);
            apply.setAccessible(true);
            for (double limit : new double[]{20, 1000}) {
                ServerConfig.PLAYER_POWER_LIMIT.set(limit);
                check(PowerAttachment.maximum(player) == limit, "global limit");
                ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment((float) limit));
                for (int remaining = (int) (limit * 10); remaining > 1; remaining--) {
                    var result = plan.invoke(null, player);
                    check(result != null, "denied with balance");
                    apply.invoke(result, player);
                    check(power(player) == (remaining - 1) / 10f, "drift at " + remaining + " " + power(player));
                }
                player.setItemInHand(MAIN, InitItems.HAKUREI_GOHEI.getDefaultInstance());
                fly(fire(player, 10, 1));
                check(power(player) == 0 && stack.getCount() == 5, "excessive debit");
            }
            ServerConfig.GOHEI_COST.set(0.000001);
            ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(1000));
            fly(fire(player, 10, 1));
            check(power(player) == Math.nextDown(1000f), "unrepresentable cost became free");
            ServerConfig.GOHEI_COST.set(0.1);
            ServerConfig.PLAYER_POWER_LIMIT.set(0.01);
            PowerAttachment.enforceMaximum(player);
            fire(player, 10, 0);
            check(stack.getCount() == 5 && power(player) == 0.01f, "cost above server cap");
            System.out.println("TLM_PROBE 200 + 10000 payments exact, final shots and no refill, tiny cost and low cap");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        } finally {
            ServerConfig.PLAYER_POWER_LIMIT.set(5.0);
            ServerConfig.GOHEI_COST.set(0.1);
        }
    }

    private static void test(ServerLevel level) {
        check(ServerConfig.GOHEI_QUICK_CHARGE.get() == 0.5, "wrong default");
        check(ServerConfig.GOHEI_COST.get() == 0.1 && ServerConfig.GOHEI_SIDE_DAMAGE.get() == 0.65, "wrong cost or damage");
        highLimit(level);
        spread(level);
        // Keep the exact straight-line and turn-budget fixtures comparable to 1.7.0.
        ServerConfig.GOHEI_SPREAD.set(0.0);
        offhand(level);
        altar(level);
        ServerConfig.GOHEI_COST.set(0.0);
        cadence(level, 0, 0.5, 10, 10);
        cadence(level, 1, 0.5, 10, 9, 10, 9);
        cadence(level, 2, 0.5, 9, 9, 9, 9);
        cadence(level, 3, 0.5, 9, 8, 9, 8);
        // A saved 1.7.0 setting must retain its exact cadence.
        cadence(level, 0, 0.75, 10, 10);
        cadence(level, 1, 0.75, 10, 9, 9, 9, 10, 9, 9, 9);
        cadence(level, 2, 0.75, 9, 8, 9, 8);
        cadence(level, 3, 0.75, 8, 8, 8, 7, 8, 8, 8, 7);
        cadence(level, 3, 0.0, 10, 10);
        cadence(level, 3, 2.0, 4, 4);
        cadence(level, 3, 1200.0, 1, 1);
        cadence(level, 3, 0.1, 10, 10, 10, 9, 10, 10, 9, 10, 10, 9);
        // Exercise the legacy interval and cost in the combined enchantment and cooldown checks below.
        ServerConfig.GOHEI_QUICK_CHARGE.set(0.75);
        ServerConfig.GOHEI_COST.set(0.05);
        var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "TlmShooter"));
        player.snapTo(8, 80, 2, 0, 0);
        player.setYHeadRot(0);
        player.setYRot(0);
        player.setOldPosAndRot();
        var weapon = InitItems.HAKUREI_GOHEI.getDefaultInstance();
        player.setItemInHand(MAIN, weapon);
        ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(0));
        fire(player, 20, 0);
        ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(0.25f));
        ServerConfig.GOHEI_ENABLED.set(false);
        fire(player, 20, 0);
        ServerConfig.GOHEI_ENABLED.set(true);
        check(power(player) == 0.25f && weapon.getDamageValue() == 0, "dry shot consumed power");
        var friend = spawn(level, EntityTypes.COW, 8, 5);
        friend.getAttribute(Attributes.MAX_HEALTH).setBaseValue(30);
        friend.setHealth(30);
        var enemy = spawn(level, EntityTypes.CREEPER, 8, 10);
        var ordinary = fire(player, 20, 1);
        check(ordinary.getFirst().correctionCone() == CorrectionCone.OFF, "ordinary shot marked");
        fly(ordinary);
        check(power(player) == 0.2f && weapon.getDamageValue() == 1, "cost applied incorrectly " + power(player));
        check(friend.getHealth() == friend.getMaxHealth() && enemy.getHealth() == 10, "target filter " + enemy.getHealth());
        enemy.discard();
        var switched = InitItems.SANAE_GOHEI.getDefaultInstance();
        player.setItemInHand(MAIN, switched);
        fire(player, 0, 0);
        fire(player, 9, 0);
        check(power(player) == 0.2f && switched.getDamageValue() == 0, "bypassed shared cooldown");
        player.setItemInHand(MAIN, weapon);
        ServerConfig.GOHEI_HOSTILE_ONLY.set(false);
        fly(fire(player, 1, 1));
        check(friend.getHealth() == friend.getMaxHealth() - 10, "neutral config");
        friend.discard();
        ServerConfig.GOHEI_HOSTILE_ONLY.set(true);
        var sanae = InitItems.SANAE_GOHEI.getDefaultInstance();
        var access = player.registryAccess();
        sanae.enchant(EnchantmentKeys.getEnchantmentHolder(access, EnchantmentKeys.TRAJECTORY_CORRECTION), 4);
        sanae.enchant(EnchantmentKeys.getEnchantmentHolder(access, Enchantments.QUICK_CHARGE), 3);
        sanae.enchant(EnchantmentKeys.getEnchantmentHolder(access, EnchantmentKeys.IMPEDING), 4);
        player.setItemInHand(MAIN, sanae);
        var flank = spawn(level, EntityTypes.CREEPER, 9, 12);
        var wall = new BlockPos(8, 81, 5);
        level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
        var blocked = fire(player, 14, 1);
        blocked.getFirst().tick();
        check(Math.abs(blocked.getFirst().getDeltaMovement().x) < 1e-6, "steered through wall");
        fly(blocked);
        check(flank.getHealth() == 20, "wall damage");
        level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
        fire(player, 7, 0);
        var guided = fire(player, 1, 1);
        var bullet = guided.getFirst();
        check(bullet.correctionCone() == CorrectionCone.IV, "missing correction");
        bullet.getEntityData().packDirty();
        bullet.tick();
        check(!bullet.getEntityData().isDirty(), "per-tick correction metadata");
        double turn = Math.toDegrees(Math.acos(bullet.getDeltaMovement().normalize().z));
        check(turn > 0 && turn <= 2.501, "turn " + turn);
        fly(guided);
        check(flank.getHealth() == 10 && flank.hasEffect(MobEffects.SLOWNESS), "guided damage " + flank.getHealth());
        flank.discard();
        sanae.enchant(EnchantmentKeys.getEnchantmentHolder(access, Enchantments.MULTISHOT), 1);
        sanae.enchant(EnchantmentKeys.getEnchantmentHolder(access, EnchantmentKeys.SPEEDY), 2);
        sanae.enchant(EnchantmentKeys.getEnchantmentHolder(access, EnchantmentKeys.ENDERS_ENDER), 1);
        var close = spawn(level, EntityTypes.CREEPER, 8, 3);
        var burst = fire(player, 14, 3);
        check(burst.stream().allMatch(s -> s.isHurtEnderman() && s.getDeltaMovement().length() > 2), "enchants");
        burst.sort(Comparator.comparingDouble(s -> Math.abs(s.getDeltaMovement().x)));
        for (var shot : burst) {
            close.invulnerableTime = 0;
            fly(List.of(shot));
        }
        check(close.getHealth() == 10 && power(player) == 0f && sanae.getDamageValue() == 3, "multishot " + close.getHealth());
        close.discard();
        fire(player, 30, 0);
        ServerConfig.GOHEI_COST.set(0.0);
        fly(fire(player, 20, 3));
        check(power(player) == 0, "zero-cost setting");
        var inv = player.getInventory();
        inv.setItem(10, new ItemStack(InitItems.POWER_POINT, 2));
        fly(fire(player, 8, 3));
        check(inv.getItem(10).getCount() == 2 && power(player) == 0, "zero cost ate a point");
        ServerConfig.GOHEI_COST.set(0.1);
        ServerConfig.GOHEI_AUTO_POWER.set(false);
        fire(player, 8, 0);
        check(inv.getItem(10).getCount() == 2 && power(player) == 0, "disabled refill spent items");
        ServerConfig.GOHEI_AUTO_POWER.set(true);
        fly(fire(player, 0, 3));
        float balance = power(player);
        check(balance >= 0.20f && balance <= 0.78f && inv.getItem(10).getCount() == 1, "refill " + balance);
        fly(fire(player, 8, 3));
        check(Math.abs(power(player) - balance + 0.1f) < 1e-5 && inv.getItem(10).getCount() == 1, "extra P item taken");
        ServerConfig.GOHEI_COST.set(5.0);
        int before = sanae.getDamageValue();
        balance = power(player);
        fire(player, 8, 0);
        check(inv.getItem(10).getCount() == 1 && power(player) == balance && sanae.getDamageValue() == before,
                "insufficient refill charged partial cost");
        inv.setItem(35, new ItemStack(InitItems.POWER_POINT, 20));
        fly(fire(player, 0, 3));
        check(power(player) == 0 && inv.getItem(10).isEmpty() && inv.getItem(35).getCount() < 20, "multiple P stacks");
        int remainingPoints = inv.getItem(35).getCount();
        PowerAttachment.setMaximum(player, 2.5f);
        ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(2.5f));
        fire(player, 8, 0);
        check(power(player) == 2.5f && inv.getItem(35).getCount() == remainingPoints, "refill above cap");
        PowerAttachment.setMaximum(player, 8);
        ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(8));
        fly(fire(player, 0, 3));
        check(power(player) == 3f && inv.getItem(35).getCount() == remainingPoints, "clamped balance at 5 P");
        PowerAttachment.setMaximum(player, 5);
        ((AttachmentTarget) player).setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(0));
        ServerConfig.GOHEI_COST.set(0.0);

        ServerConfig.GOHEI_INTERVAL.set(17);
        ServerConfig.GOHEI_QUICK_CHARGE.set(3.0);
        ServerConfig.GOHEI_DAMAGE.set(8.0);
        ServerConfig.GOHEI_MAGIC_DAMAGE.set(0.0);
        ServerConfig.GOHEI_BULLETS.set(2);
        ServerConfig.GOHEI_MULTISHOT.set(2);
        ServerConfig.GOHEI_SIDE_DAMAGE.set(0.5);
        ServerConfig.GOHEI_RANGE.set(3.0);
        ServerConfig.GOHEI_SPEEDY.set(0.0);
        ServerConfig.GOHEI_ENDERS_ENDER.set(false);
        player.setXRot(-90);
        var tuned = fire(player, 8, 4);
        player.setXRot(0);
        check(tuned.stream().map(b -> Math.round(b.getDeltaMovement().x * 100)).distinct().count() == 4
                && tuned.stream().allMatch(b -> b.getDeltaMovement().y > 1.5), "vertical spread");
        check(tuned.stream().filter(b -> b.getDamage() == 8).count() == 2
                && tuned.stream().filter(b -> b.getDamage() == 4).count() == 2
                && tuned.stream().allMatch(b -> b.getMagicDamage() == 0 && !b.isHurtEnderman() && Math.abs(b.getDeltaMovement().length() - 1.6) < 0.001),
                "tuned volley");
        fly(tuned);
        check(tuned.stream().allMatch(b -> b.getZ() < 5.01), "range overrun");
        fire(player, 7, 0);
        ServerConfig.GOHEI_RANGE.set(32.0);
        ServerConfig.GOHEI_MULTISHOT.set(0);
        ServerConfig.GOHEI_BULLETS.set(1);
        ServerConfig.GOHEI_ATTACK_HOSTILE.set(false);
        ServerConfig.GOHEI_HOSTILE_ONLY.set(false);
        var safe = spawn(level, EntityTypes.CREEPER, 8, 6);
        var neutral = spawn(level, EntityTypes.COW, 8, 10);
        fly(fire(player, 1, 1));
        check(safe.getHealth() == 20 && neutral.getHealth() == neutral.getMaxHealth() - 8, "attack hostile switch");
        neutral.discard();
        ServerConfig.GOHEI_ATTACK_HOSTILE.set(true);
        ServerConfig.GOHEI_IMPEDING_TICKS.set(5);
        ServerConfig.GOHEI_IMPEDING_LEVEL.set(3);
        fly(fire(player, 8, 1));
        var effect = safe.getEffect(MobEffects.SLOWNESS);
        check(safe.getHealth() == 12 && effect != null && effect.getDuration() == 20 && effect.getAmplifier() == 2, "slow settings");
        safe.discard();
        ServerConfig.GOHEI_CORRECTION.set(0.0);
        var side = spawn(level, EntityTypes.CREEPER, 9, 12);
        var disabled = fire(player, 8, 1);
        check(disabled.getFirst().correctionCone() == CorrectionCone.OFF, "disabled marker");
        fly(disabled);
        check(side.getHealth() == 20, "steering disabled");
        ServerConfig.GOHEI_CORRECTION.set(1.0);
        ServerConfig.GOHEI_TURN_LIMIT.set(1.0);
        var limited = fire(player, 8, 1);
        check(limited.getFirst().correctionCone() == CorrectionCone.IV, "initial marker");
        fly(limited);
        check(limited.getFirst().correctionCone() == CorrectionCone.OFF, "expired budget still displayed");
        double angle = Math.toDegrees(Math.acos(limited.getFirst().getDeltaMovement().normalize().z));
        check(angle > 0.95 && angle <= 1.001, "steering budget " + angle);
        side.discard();
    }
}
