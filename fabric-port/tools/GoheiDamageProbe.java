package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.GoheiDamageSource;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskDanmakuAttack;
import com.github.tartaricacid.touhoulittlemaid.init.InitDamage;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class GoheiDamageProbe implements DedicatedServerModInitializer {
    private static final AABB RANGE = new AABB(0, 76, 0, 16, 85, 16);

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_gohei_damage").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        test(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS gohei damage");
                    } catch (Throwable error) {
                        error.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + error);
                    }
                    return 1;
                })));
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static void near(float expected, float actual, String why) {
        check(Math.abs(expected - actual) < 0.0001, why + " expected=" + expected + " actual=" + actual);
    }

    private static Mob target(ServerLevel level, EntityType<? extends Mob> type) {
        var mob = type.create(level, EntitySpawnReason.COMMAND);
        mob.setNoAi(true);
        mob.snapTo(8, 80, 10, 0, 0);
        return mob;
    }

    private static EntityDanmaku hit(ServerLevel level, LivingEntity shooter, LivingEntity victim,
                                     float normal, float magic, boolean ender, float expected) {
        var bullet = new EntityDanmaku(level, shooter).setDamage(normal).setMagicDamage(magic).setHurtEnderman(ender);
        var source = InitDamage.danmakuDamage(shooter, bullet);
        check(source.is(DamageTypeTags.IS_PROJECTILE) != ender && (source instanceof GoheiDamageSource) == (magic > 0),
                "unexpected damage tag/type");
        float before = victim.getHealth();
        victim.hurtServer(level, source, bullet.getTotalDamage());
        near(expected, before - victim.getHealth(), victim.getType() + " hit " + normal + "+" + magic);
        return bullet;
    }

    private static ServerPlayer player(ServerLevel level, String name) {
        ServerPlayer p = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), name));
        p.snapTo(8, 80, 2, 0, 0);
        p.setYHeadRot(0);
        p.setYRot(0);
        p.setOldPosAndRot();
        return p;
    }

    private static void test(ServerLevel level) {
        check(ServerConfig.GOHEI_DAMAGE.get() == 6 && ServerConfig.GOHEI_MAGIC_DAMAGE.get() == 4
                && ServerConfig.MAID_GOHEI_DAMAGE.get() == -1 && ServerConfig.MAID_GOHEI_MAGIC_DAMAGE.get() == 0, "defaults");
        ServerPlayer shooter = player(level, "Gohei");
        var plain = target(level, EntityTypes.CREEPER);
        var bullet = hit(level, shooter, plain, 6, 4, false, 10);
        check(plain.getLastDamageSource().getEntity() == shooter && plain.getLastDamageSource().getDirectEntity() == bullet,
                "attacker or direct source");
        int cooldown = plain.invulnerableTime;
        hit(level, shooter, plain, 6, 4, false, 0);
        hit(level, shooter, plain, 9, 6, false, 5);
        check(cooldown > 0 && plain.invulnerableTime == cooldown, "hurt cooldown reset");
        hit(level, shooter, target(level, EntityTypes.CREEPER), 3.9f, 2.6f, false, 6.5f);
        hit(level, shooter, target(level, EntityTypes.CREEPER), 6, 0, false, 6);
        hit(level, shooter, target(level, EntityTypes.WITCH), 6, 4, false, 6.6f);
        hit(level, shooter, target(level, EntityTypes.WITCH), 0, 4, false, 0.6f);
        var resistance = target(level, EntityTypes.CREEPER);
        resistance.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 100, 0));
        hit(level, shooter, resistance, 6, 4, false, 8);
        var absorption = target(level, EntityTypes.CREEPER);
        absorption.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 100, 0));
        near(4, absorption.getAbsorptionAmount(), "absorption setup");
        hit(level, shooter, absorption, 6, 4, false, 6);
        near(0, absorption.getAbsorptionAmount(), "double absorption");
        var armor = target(level, EntityTypes.CREEPER);
        armor.getAttribute(Attributes.ARMOR).setBaseValue(20);
        hit(level, shooter, armor, 6, 4, false, 5.92f);
        armor.invulnerableTime = 0;
        hit(level, shooter, armor, 0, 4, false, 4);
        System.out.println("TLM_METRIC gohei raw=10 side=6.5 witch=6.6 resistanceI=8 absorb4=6 armor20=5.92 immunity=10/0/5");

        // Use a real player for equipment durability. Apply item attributes before reading armor.
        for (int mode = 0; mode < 4; mode++) {
            var victim = new Player(level, new GameProfile(UUID.randomUUID(), "Armored" + mode)) {
                @Override public GameType gameMode() { return GameType.SURVIVAL; }
            };
            victim.snapTo(8, 80, 10, 180, 0);
            var chest = new ItemStack(Items.DIAMOND_CHESTPLATE);
            if (mode == 1 || mode == 2) chest.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(),
                    mode == 1 ? Enchantments.PROTECTION : Enchantments.PROJECTILE_PROTECTION), 4);
            victim.setItemSlot(EquipmentSlot.CHEST, chest);
            // Apply the real chestplate modifiers without advancing the world or a connection.
            chest.forEachModifier(EquipmentSlot.CHEST, (key, modifier) ->
                    victim.getAttribute(key).addTransientModifier(modifier));
            check(victim.getArmorValue() == 8, "chest attributes " + victim.getArmorValue());
            float normal = 6 * (1 - (8 - 6 / 2.5f) / 25);
            float expected = switch (mode) {
                case 0 -> normal + 4;
                case 1 -> (normal + 4) * 0.84f;
                case 2 -> normal * 0.68f + 4;
                default -> 4;
            };
            hit(level, shooter, victim, mode == 3 ? 0 : 6, 4, false, expected);
            check(chest.getDamageValue() == (mode == 3 ? 0 : 1), "armor wear " + chest.getDamageValue());
            if (mode == 2) {
                victim.invulnerableTime = 0;
                hit(level, shooter, victim, 6, 4, true, normal + 4);
            }
            System.out.println("TLM_METRIC gohei chest mode=" + mode + " loss=" + expected);
        }
        var blocking = new Player(level, new GameProfile(UUID.randomUUID(), "Blocking")) {
            @Override public GameType gameMode() { return GameType.SURVIVAL; }
            void raiseShield() {
                setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                startUsingItem(InteractionHand.OFF_HAND);
                useItemRemaining -= 12;
            }
        };
        blocking.snapTo(8, 80, 10, 180, 0);
        blocking.setYHeadRot(180);
        blocking.setOldPosAndRot();
        blocking.raiseShield();
        check(blocking.isBlocking(), "shield raised");
        hit(level, shooter, blocking, 6, 4, false, 0);
        check(blocking.getOffhandItem().getDamageValue() == 11, "shield wear " + blocking.getOffhandItem().getDamageValue());
        blocking.stopUsingItem();
        blocking.invulnerableTime = 0;
        hit(level, shooter, blocking, 6, 4, false, 10);
        var lethal = target(level, EntityTypes.CREEPER);
        lethal.setHealth(8);
        var last = hit(level, shooter, lethal, 6, 4, false, 8);
        check(lethal.isDeadOrDying() && lethal.getLastDamageSource().getEntity() == shooter
                && lethal.getLastDamageSource().getDirectEntity() == last, "lethal attribution");
        System.out.println("TLM_METRIC gohei shield blocked both, durability 11, unblocked 10, lethal credited");
        for (int mask = 0; mask <= 3; mask++) {
            var maid = new EntityMaid(level);
            maid.snapTo(8, 80, 10, 0, 0);
            if ((mask & 1) != 0) ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, InitItems.PROJECTILE_PROTECT_BAUBLE.getDefaultInstance());
            if ((mask & 2) != 0) ItemsUtil.setStackInSlot(maid.getMaidBauble(), 1, InitItems.MAGIC_PROTECT_BAUBLE.getDefaultInstance());
            hit(level, shooter, maid, 6, 4, false, (mask & 1) == 0 ? ((mask & 2) == 0 ? 10 : 6) : mask == 1 ? 4 : 0);
        }
        System.out.println("TLM_METRIC gohei baubles none=10 projectile=4 magic=6 both=0");
        testMaid(level, shooter);
        testShots(level, shooter);
    }

    private static void testMaid(ServerLevel level, ServerPlayer owner) {
        var maid = new EntityMaid(level);
        maid.snapTo(8, 80, 2, 0, 0);
        maid.setTame(true, false);
        maid.setOwner(owner);
        maid.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(5);
        List<LivingEntity> enemies = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            var mob = target(level, EntityTypes.ZOMBIE);
            mob.snapTo(6 + i, 80, 10, 0, 0);
            enemies.add(mob);
        }
        var task = new TaskDanmakuAttack();
        for (boolean custom : new boolean[]{false, true}) {
            if (custom) {
                ServerConfig.MAID_GOHEI_DAMAGE.set(3.25);
                ServerConfig.MAID_GOHEI_MAGIC_DAMAGE.set(2.5);
            }
            for (int count : new int[]{1, 3, 8, 32}) {
                var weapon = (custom ? InitItems.SANAE_GOHEI : InitItems.HAKUREI_GOHEI).getDefaultInstance();
                if (count == 3) weapon.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.MULTISHOT), 1);
                maid.setItemInHand(InteractionHand.MAIN_HAND, weapon);
                int seen = count == 32 ? 6 : count == 8 ? 2 : 1;
                maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, enemies.subList(0, seen));
                task.performRangedAttack(maid, enemies.getFirst(), 0.5f);
                var bullets = level.getEntitiesOfClass(EntityDanmaku.class, RANGE);
                check(bullets.size() == count, "expected " + count + " maid bullets, got " + bullets.size());
                float normal = custom ? 3.25f : count == 1 ? 7.5f : count == 32 ? 10.0f : 8.5f;
                for (var b : bullets) {
                    near(normal, b.getDamage(), "maid formula");
                    near(custom ? 2.5f : 0, b.getMagicDamage(), "maid magic");
                    b.discard();
                }
                check(weapon.getDamageValue() == 1, "maid durability");
            }
        }
        var victim = target(level, EntityTypes.CREEPER);
        hit(level, maid, victim, 3.25f, 2.5f, false, 5.75f);
        System.out.println("TLM_METRIC gohei maid 1/3/8/32 shots original 7.5/8.5/8.5/10 magic=0 fixed=3.25+2.5");
    }

    private static void testShots(ServerLevel level, ServerPlayer shooter) {
        ServerConfig.GOHEI_COST.set(0.0);
        ServerConfig.GOHEI_SPREAD.set(0.0);
        for (int damage : new int[]{0, 4, 6}) {
            ServerConfig.GOHEI_DAMAGE.set(damage == 6 ? 6.0 : 0.0);
            ServerConfig.GOHEI_MAGIC_DAMAGE.set(damage == 4 ? 4.0 : 0.0);
            var victim = target(level, EntityTypes.CREEPER);
            check(level.addFreshEntity(victim), "target");
            shooter.setItemInHand(InteractionHand.MAIN_HAND, InitItems.HAKUREI_GOHEI.getDefaultInstance());
            for (int i = 0; i < 20; i++) shooter.getCooldowns().tick();
            check(shooter.getMainHandItem().use(level, shooter, InteractionHand.MAIN_HAND).consumesAction(), "shot");
            var bullets = level.getEntitiesOfClass(EntityDanmaku.class, RANGE);
            check(bullets.size() == 1, "bullet count");
            var b = bullets.getFirst();
            ServerConfig.GOHEI_MAGIC_DAMAGE.set(100.0);
            for (int i = 0; i < 8 && !b.isRemoved(); i++) b.tick();
            check(b.isRemoved(), "miss");
            near(20 - damage, victim.getHealth(), "mid-flight setting change");
            if (damage == 0) check(victim.invulnerableTime == 0 && victim.getLastDamageSource() == null, "zero damage hit");
            victim.discard();
        }
        System.out.println("TLM_METRIC gohei actual hits 0/4/6, no phantom damage, shot snapshot");
    }
}
