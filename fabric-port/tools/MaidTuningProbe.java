package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.admin.AdminSettings;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.CorrectionCone;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskDanmakuAttack;
import com.github.tartaricacid.touhoulittlemaid.init.InitDamage;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.enchantment.Enchantments;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static java.util.Map.entry;

/** The real maid attack task runs against real projectile entities in a dedicated test server. */
public final class MaidTuningProbe extends MaidVolleyProbe {
    private static final Map<String, Double> VALUES = Map.ofEntries(
            entry("maid_group_fire", 1d), entry("maid_correction", 1d), entry("maid_correction_rate", .375),
            entry("maid_turn_limit", 12.75), entry("maid_bullets", 2d), entry("maid_small_at", 3d),
            entry("maid_small_bullets", 5d), entry("maid_large_at", 6d), entry("maid_large_bullets", 3d),
            entry("maid_interval", 29d), entry("maid_range", 20d), entry("maid_lifetime", 44d),
            entry("maid_damage", 4.75), entry("maid_magic_damage", 1.5), entry("maid_speed", 1.25),
            entry("maid_single_angle", 30d), entry("maid_small_angle", 48d), entry("maid_large_angle", 95d),
            entry("maid_inaccuracy", 0d), entry("maid_multishot", 3d), entry("maid_multishot_damage", .5),
            entry("maid_quick_charge", 2.25), entry("maid_speedy", .25), entry("maid_impeding_base", 30d),
            entry("maid_impeding_ticks", 7d), entry("maid_impeding_level", 1d), entry("maid_enders_ender", 1d));

    private final ScannedAttack task = new ScannedAttack();
    private EntityDanmaku lifeOne, lifeFive, impact;
    private LivingEntity victim;
    private int slowTicks, slowLevel, gap, expectedRounds, expectedShots;
    private String profile;
    private double fractionalGap;

    private static final class ScannedAttack extends TaskDanmakuAttack {
        int checks;

        @Override
        public boolean canSee(EntityMaid maid, LivingEntity target) {
            checks++;
            return super.canSee(maid, target);
        }
    }

    @Override
    public void onInitializeServer() {
        super.onInitializeServer();
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (maid == null || maid.level() != level) return;
            if (expectedRounds > 0 && salvos.size() >= expectedRounds && !maid.isNoAi()) maid.setNoAi(true);
            if (impact == null || victim == null || slowTicks != 0) return;
            var effect = victim.getEffect(MobEffects.SLOWNESS);
            if (effect != null) {
                slowTicks = effect.getDuration();
                slowLevel = effect.getAmplifier() + 1;
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, build, selection) -> {
            for (String mode : List.of("tune", "reload", "flight", "landed", "fast", "no_group", "short_range", "quiet",
                    "cadence", "quick_cadence", "cadence_report", "min_gap", "max_gap",
                    "fraction_bare", "fraction_one", "fraction_two", "fraction_three", "fraction_reset", "fraction_report",
                    "stock", "eight", "short_life", "off", "profile_report")) {
                dispatcher.register(Commands.literal("tlm_volley_" + mode).requires(source -> source.getEntity() == null)
                        .executes(context -> {
                            try {
                                ServerLevel level = context.getSource().getLevel();
                                switch (mode) {
                                    case "tune" -> tune();
                                    case "reload" -> verify(level);
                                    case "flight" -> flight(level);
                                    case "landed" -> landed();
                                    case "fast" -> {
                                        applyValues();
                                        MaidGoheiConfig.INTERVAL.set(3);
                                        MaidGoheiConfig.QUICK_CHARGE.set(400d);
                                        check(MaidGoheiConfig.interval(3, 400, 3).intValueExact() == 3, "minimum interval");
                                        applyValues();
                                    }
                                    case "no_group" -> noGroup(level);
                                    case "short_range" -> shortRange(level);
                                    case "quiet" -> quiet();
                                    case "cadence", "quick_cadence" -> cadence(level, mode.equals("quick_cadence"));
                                    case "cadence_report" -> cadenceReport();
                                    case "fraction_bare", "fraction_one", "fraction_two", "fraction_three", "fraction_reset" ->
                                            fractional(level, mode);
                                    case "fraction_report" -> fractionalReport();
                                    case "stock", "eight", "short_life", "off", "min_gap", "max_gap" -> profile(level, mode);
                                    case "profile_report" -> profileReport();
                                }
                                System.out.println("TLM_PROBE ready " + mode);
                                return 1;
                            } catch (ReflectiveOperationException | RuntimeException | AssertionError error) {
                                error.printStackTrace();
                                System.out.println("TLM_PROBE FAIL " + mode + " " + error);
                                return 0;
                            }
                        }));
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Double> snapshot() throws ReflectiveOperationException {
        Method method = AdminSettings.class.getDeclaredMethod("snapshot");
        method.setAccessible(true);
        return (Map<String, Double>) method.invoke(null);
    }

    private static boolean save(Map<String, Double> original, Map<String, Double> changes) throws ReflectiveOperationException {
        Method method = AdminSettings.class.getDeclaredMethod("save", Map.class, Map.class);
        method.setAccessible(true);
        return (boolean) method.invoke(null, original, changes);
    }

    private static void applyValues() throws ReflectiveOperationException {
        check(save(snapshot(), VALUES), "OP batch rejected");
        check(snapshot().entrySet().containsAll(VALUES.entrySet()), "saved values differ");
    }

    private static void tune() throws ReflectiveOperationException {
        var initial = snapshot();
        check(VALUES.size() == 27 && initial.size() <= 512 && initial.keySet().containsAll(VALUES.keySet()), "OP field whitelist");
        var enchants = List.of("maid_quick_charge", "maid_multishot", "maid_multishot_damage", "maid_speedy",
                "maid_impeding_base", "maid_impeding_ticks", "maid_impeding_level", "maid_enders_ender",
                "maid_correction", "maid_correction_rate", "maid_turn_limit");
        var fields = AdminSettings.fields();
        check(fields.stream().map(AdminSettings.Field::key).distinct().count() == fields.size(), "duplicate key");
        check(fields.stream().filter(f -> f.group().equals("maid_enchants")).map(AdminSettings.Field::key).toList()
                .equals(enchants), "wrong enchantments or order");
        check(fields.stream().filter(f -> f.group().equals("maid_gohei")).count() == 16, "base tab");
        for (var field : fields) {
            if (VALUES.containsKey(field.key())) {
                check(field.group().equals(enchants.contains(field.key()) ? "maid_enchants" : "maid_gohei"),
                        "wrong group for " + field.key());
            }
        }
        check(initial.get("maid_quick_charge") == 7d, "lost legacy integer quick charge");
        check(initial.get("maid_correction") == 0d, "trajectory correction must default to off");
        check(initial.get("maid_correction_rate") == .625 && initial.get("maid_turn_limit") == 30d, "old config defaults");
        check(initial.get("maid_damage") == 4.75 && initial.get("maid_magic_damage") == 1.5, "old maid damage values");
        check(initial.get("damage") == 8.75 && initial.get("magic_damage") == 4d && initial.get("quick_charge") == .5,
                "player settings changed");
        check(initial.get("maid_bullets") == 1 && initial.get("maid_large_bullets") == 32, "vanilla pattern defaults");
        check(ServerConfig.maidGoheiRange() == 36, "common range fallback");
        for (var bad : List.of(Map.of("maid_small_at", 6d), Map.of("maid_small_at", 8d, "maid_large_at", 7d),
                Map.of("maid_large_bullets", 33d), Map.of("maid_group_fire", 2d), Map.of("maid_speedy", Double.NaN),
                Map.of("maid_speed", Double.POSITIVE_INFINITY), Map.of("maid_bullets", 2.5),
                Map.of("maid_correction_rate", 15.001), Map.of("maid_correction_rate", -.001),
                Map.of("maid_turn_limit", 180.001), Map.of("maid_turn_limit", -.001),
                Map.of("maid_turn_limit", Double.NaN), Map.of("maid_correction_rate", Double.POSITIVE_INFINITY),
                Map.of("maid_quick_charge", -.01), Map.of("maid_quick_charge", 400.01), Map.of("maid_quick_charge", Double.NaN),
                Map.of("maid_unknown", 1d), Map.of("maid_correction", .5), Map.of("maid_lifetime", 0d), Map.of("maid_range", 193d))) {
            var invalid = new java.util.HashMap<String, Double>(bad);
            invalid.put("maid_damage", 2d);
            check(!save(initial, invalid) && snapshot().equals(initial), "partial invalid edit " + invalid);
        }
        applyValues();
        check(!save(initial, Map.of("maid_bullets", 7d, "maid_large_at", 14d)), "stale session accepted");
        check(snapshot().entrySet().containsAll(VALUES.entrySet()), "stale session changed config");
        check(!save(initial, Map.of("maid_correction_rate", 0d, "maid_turn_limit", 0d)), "stale correction accepted");
        check(snapshot().get("correction") == .625 && snapshot().get("turn_limit") == 30d, "player correction changed");
        System.out.println("TLM_METRIC admin maid_fields=27 base=16 enchants=11 old_quick=7 atomic_invalid=20 stale_session=rejected player=unchanged");
    }

    private void verify(ServerLevel level) throws ReflectiveOperationException {
        var current = snapshot();
        check(current.entrySet().containsAll(VALUES.entrySet()), "settings lost after restart");
        check(current.get("damage") == 8.75 && current.get("magic_damage") == 4d && current.get("quick_charge") == .5,
                "player settings did not persist");
        check(current.get("correction") == .625 && current.get("turn_limit") == 30d, "player settings after restart");
        check(ServerConfig.maidGoheiRange() == 20, "maid-specific range");
        start(level);
        maid.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(5);
        for (int i = 0; i < 10; i++) enemy(level, 12, 0, false);
        enemy(level, 27, 0, false);
        check(task.canSee(maid, mobs.getFirst()) && !task.canSee(maid, mobs.getLast()), "range filter");
        check(task.searchRadius(maid) == 20, "search dimension radius");

        shoot(1, 2, 30, 4.75, 1.5, .75, false, 1);
        ServerConfig.MAID_GOHEI_DAMAGE.set(-1d);
        ServerConfig.MAID_GOHEI_MAGIC_DAMAGE.set(0d);
        for (boolean sanae : List.of(false, true)) {
            equip(sanae);
            shoot(1, 2, 30, 10, 0, .75, false, 1);
            shoot(2, 2, 30, 10, 0, .75, false, 2);
            shoot(3, 5, 48, 11, 0, .75, false, 3);
            shoot(5, 5, 48, 11, 0, .75, false, 5);
            shoot(6, 3, 95, 12.5, 0, .75, false, 6);
            shoot(10, 3, 95, 12.5, 0, .75, false, 6);
            enchant(level, false);
            maid.getMainHandItem().enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), EnchantmentKeys.SPEEDY), 2);
            maid.getMainHandItem().enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), EnchantmentKeys.ENDERS_ENDER), 1);
            shoot(1, 5, 30, 5.5, 0, 1.125, false, 1);
            shoot(3, 5, 48, 11, 0, 1.125, false, 3);
            shoot(10, 3, 95, 12.5, 0, 1.125, false, 6);
        }

        MaidGoheiConfig.LARGE_BULLETS.set(1);
        shoot(10, 1, 0, 12.5, 0, 1.125, true, 6);
        ServerConfig.MAID_GOHEI_DAMAGE.set(8d);
        ServerConfig.MAID_GOHEI_MAGIC_DAMAGE.set(4d);
        shoot(1, 5, 30, 4, 2, 1.125, true, 1);
        shoot(10, 1, 0, 8, 4, 1.125, true, 6);
        MaidGoheiConfig.GROUP_FIRE.set(false);
        shoot(10, 5, 30, 4, 2, 1.125, true, 0);
        MaidGoheiConfig.BULLETS.set(31);
        shoot(10, 32, 30, 4, 2, 1.125, true, 0);
        MaidGoheiConfig.MULTISHOT.set(0);
        MaidGoheiConfig.SINGLE_ANGLE.set(0d);
        shoot(10, 31, 0, 8, 4, 1.125, true, 0);
        clear();
        applyValues();
        checkCombinedEffects(level);
        System.out.println("TLM_METRIC tiers hakurei+sanae=2/5/3 max=32 damage=10/11/12.5 groupskip=0");
    }

    /** Keep an enchanted gohei in the off hand throughout. Measure the other hand on the same shooter. */
    private void checkCombinedEffects(ServerLevel level) throws ReflectiveOperationException {
        start(level);
        maid.setNoAi(true);
        enemy(level, 8, 0, false);
        var mob = mobs.getFirst();
        check(save(snapshot(), Map.of("maid_group_fire", 0d, "maid_bullets", 1d, "maid_single_angle", 0d,
                "maid_impeding_base", 400d, "maid_impeding_ticks", 200d, "maid_impeding_level", 5d)), "combined config");
        for (boolean sanae : List.of(false, true)) {
            equip(!sanae);
            addEffects(level, 4);
            maid.setItemSlot(EquipmentSlot.OFFHAND, maid.getMainHandItem().copy());
            for (int rank : new int[]{0, 1, 4, 0}) {
                equip(sanae);
                if (rank > 0) addEffects(level, rank);
                mob.invulnerableTime = 0;
                mob.removeEffect(MobEffects.SLOWNESS);
                float before = mob.getHealth();
                maid.performRangedAttack(mob, 1);
                check(bullets.size() == (rank == 0 ? 1 : 4), "multishot from wrong hand");
                for (var bullet : bullets) {
                    double factor = rank == 0 ? 1 : .5;
                    check(bullet.getDamage() == 4.75 * factor && bullet.getMagicDamage() == 1.5 * factor, "shot scale");
                    double expected = .75 * (1 + .25 * Math.min(rank, 2));
                    check(Math.abs(bullet.getDeltaMovement().length() - expected) < .0001, "speedy " + rank);
                    check(bullet.correctionCone() == CorrectionCone.of(rank), "wrong guidance");
                    var source = InitDamage.danmakuDamage(maid, bullet);
                    check(source.is(DamageTypeTags.IS_PROJECTILE) == (rank == 0)
                            && source.is(DamageTypeTags.ALWAYS_HURTS_ENDER_DRAGONS) == (rank > 0), "ender tags");
                }
                var first = bullets.iterator().next();
                for (int i = 0; i < 25 && !first.isRemoved(); i++) first.tick();
                check(first.isRemoved() && mob.getHealth() < before, "no real hit " + rank);
                var effect = mob.getEffect(MobEffects.SLOWNESS);
                check(rank == 0 ? effect == null : effect != null && effect.getAmplifier() == rank
                        && effect.getDuration() == 400 + rank * 200, "impeding " + rank + " " + effect);
                check(maid.getMainHandItem().getDamageValue() == 1 && maid.getOffhandItem().getDamageValue() == 0, "wrong wear");
                resetShots();
            }
        }
        clear();
        applyValues();
        System.out.println("TLM_METRIC combined both=hakurei+sanae offhand=IV main=0/I/IV/0 slow=none/II600/V1200/none"
                + " multi=1/4/4/1 tags=projectile/ender/ender/projectile speed=.75/.9375/1.125/.75 PASS");
    }

    private void addEffects(ServerLevel level, int rank) {
        var item = maid.getMainHandItem();
        var access = level.registryAccess();
        item.enchant(EnchantmentKeys.getEnchantmentHolder(access, Enchantments.MULTISHOT), 1);
        item.enchant(EnchantmentKeys.getEnchantmentHolder(access, EnchantmentKeys.ENDERS_ENDER), 1);
        item.enchant(EnchantmentKeys.getEnchantmentHolder(access, EnchantmentKeys.SPEEDY), Math.min(2, rank));
        item.enchant(EnchantmentKeys.getEnchantmentHolder(access, EnchantmentKeys.IMPEDING), rank);
        item.enchant(EnchantmentKeys.getEnchantmentHolder(access, EnchantmentKeys.TRAJECTORY_CORRECTION), rank);
    }

    private void shoot(int visible, int expected, double degrees, double normal, double magic, double speed, boolean ender, int scans) {
        MaidGoheiConfig.ENDERS_ENDER.set(ender);
        task.checks = 0;
        maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.copyOf(mobs.subList(0, visible)));
        var weapon = maid.getMainHandItem();
        int durability = weapon.getDamageValue();
        check(bullets.isEmpty(), "uncollected volley");
        // Count canSee calls on the instrumented task. Flight and cadence use the regular registry path.
        task.performRangedAttack(maid, mobs.getFirst(), 1);
        check(bullets.size() == expected, "expected " + expected + " shots, got " + bullets.size());
        check(task.checks == scans, "group checks " + task.checks + " expected " + scans);
        check(weapon.getDamageValue() == durability + 1, "expected one durability point per volley");
        var angles = bullets.stream().mapToDouble(shot -> {
            check(shot.correctionCone() == CorrectionCone.OFF,
                    "an unenchanted gohei gained correction");
            var v = shot.getDeltaMovement();
            check(Math.abs(v.length() - speed) < .0001, "wrong speed " + v.length());
            check(Math.abs(shot.getDamage() - normal) < .0001, "normal damage " + shot.getDamage());
            check(Math.abs(shot.getMagicDamage() - magic) < .0001, "magic damage " + shot.getMagicDamage());
            check(shot.isHurtEnderman() == ender, "ender setting");
            return Math.toDegrees(Math.atan2(v.z, v.x));
        }).sorted().toArray();
        for (int i = 0; i < angles.length; i++) {
            double yaw = expected == 1 ? 0 : degrees * (i / (expected - 1d) - .5);
            // Vec3.yRot uses Minecraft's 65,536-entry sine table, rounded toward zero.
            check(Math.abs(angles[i] - yaw) <= 360d / 65536 + .00001, "yaw " + angles[i] + " expected " + yaw);
        }
        resetShots();
    }

    private void flight(ServerLevel level) throws ReflectiveOperationException {
        start(level);
        maid.setNoAi(true);
        enemy(level, 12, 0, false);
        victim = mobs.getFirst();
        maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.copyOf(mobs));
        equip(false);
        var weapon = maid.getMainHandItem();
        weapon.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), EnchantmentKeys.IMPEDING), 2);
        weapon.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), EnchantmentKeys.ENDERS_ENDER), 1);
        MaidGoheiConfig.BULLETS.set(1);
        MaidGoheiConfig.ENDERS_ENDER.set(true);
        MaidGoheiConfig.INACCURACY.set(0d);
        ServerConfig.MAID_GOHEI_DAMAGE.set(3d);
        ServerConfig.MAID_GOHEI_MAGIC_DAMAGE.set(1d);
        lifeOne = launch(1);
        lifeFive = launch(5);
        impact = launch(44);
        check(save(snapshot(), Map.of("maid_lifetime", 1d, "maid_impeding_base", 0d, "maid_impeding_ticks", 0d,
                "maid_damage", 1d, "maid_magic_damage", 0d, "maid_speed", .1, "maid_enders_ender", 0d)), "live update");
        check(impact.getTotalDamage() == 4 && impact.isHurtEnderman(), "active shot altered by config edit");
        var next = launch(1);
        check(next.getTotalDamage() == 1 && !next.isHurtEnderman(), "next shot did not use config");
    }

    private EntityDanmaku launch(int lifetime) {
        MaidGoheiConfig.LIFETIME.set(lifetime);
        var before = List.copyOf(bullets);
        maid.performRangedAttack(victim, 1);
        check(bullets.size() == before.size() + 1, "projectile spawn");
        return bullets.stream().filter(bullet -> !before.contains(bullet)).findFirst().orElseThrow();
    }

    private void landed() throws ReflectiveOperationException {
        check(lifeOne.isRemoved() && lifeOne.tickCount == 1, "1 tick expiry");
        check(lifeFive.isRemoved() && lifeFive.tickCount == 5, "5 tick expiry");
        check(impact.isRemoved() && impact.tickCount > 5 && impact.tickCount < 44, "projectile impact");
        check(bullets.isEmpty(), "danmaku leaked");
        check(slowLevel == 1 && slowTicks >= 43 && slowTicks <= 44, "slowness " + slowLevel + "/" + slowTicks);
        check(victim.getHealth() == 508, "target damage " + victim.getHealth());
        System.out.println("TLM_METRIC flight lifetime=1,5 impact=" + impact.tickCount + " slowness=1/" + slowTicks
                + " damage=3+1 snapshot=true");
        lifeOne = lifeFive = impact = null;
        victim = null;
        clear();
        applyValues();
    }

    private void noGroup(ServerLevel level) throws ReflectiveOperationException {
        applyValues();
        start(level);
        MaidGoheiConfig.GROUP_FIRE.set(false);
        for (int i = 0; i < 10; i++) enemy(level, 12, 0, false);
        task.checks = 0;
        maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.copyOf(mobs));
        task.performRangedAttack(maid, mobs.getFirst(), 1);
        check(bullets.size() == 2 && task.checks == 0, "disabled grouping scanned nearby entities");
        check(bullets.iterator().next().getDamage() == 4.75, "base attack damage when group fire disabled");
        resetShots();
        maid.getBrain().eraseMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES);
        task.performRangedAttack(maid, mobs.getFirst(), 1);
        check(bullets.size() == 2 && task.checks == 0, "group disabled required a sensor result");
        clear();
        applyValues();
        System.out.println("TLM_METRIC no_group=scan-free two-shots");
    }

    private void shortRange(ServerLevel level) throws ReflectiveOperationException {
        check(save(snapshot(), Map.of("maid_range", 8d)), "save short range");
        start(level);
        enemy(level, 12, 0, false);
        check(!task.canSee(maid, mobs.getFirst()) && task.searchRadius(maid) == 8, "maid-specific range not used");
    }

    private void quiet() throws ReflectiveOperationException {
        var target = mobs.getFirst();
        check(ServerConfig.maidGoheiRange() == 8 && maid.distanceTo(target) == 12, "lost range or target moved "
                + ServerConfig.maidGoheiRange() + "/" + maid.distanceTo(target));
        check(time >= 100 && maid.getMainHandItem().getDamageValue() == 0 && launched == 0,
                "out-of-range AI fired " + salvos + " in " + time + " ticks");
        System.out.println("TLM_METRIC range common=36 personal=8 rejected=12 ticks=" + time);
        clear();
        applyValues();
    }

    private void profile(ServerLevel level, String mode) throws ReflectiveOperationException {
        var defaults = new java.util.HashMap<String, Double>();
        for (var field : AdminSettings.fields()) {
            if (field.group().equals("maid_gohei") || field.group().equals("maid_enchants")) {
                defaults.put(field.key(), field.defaultValue());
            }
        }
        check(defaults.keySet().equals(VALUES.keySet()), "unexpected settings in maid tab");
        boolean limit = mode.endsWith("_gap");
        switch (mode) {
            case "max_gap" -> defaults.put("maid_interval", 400d);
            case "min_gap" -> defaults.put("maid_interval", 3d);
            case "off" -> defaults.put("maid_group_fire", 0d);
            case "eight", "short_life" -> {
                defaults.put("maid_large_bullets", 8d);
                if (mode.equals("short_life")) defaults.put("maid_lifetime", 20d);
            }
        }
        check(save(snapshot(), defaults), "profile " + mode);
        profile = mode;
        gap = defaults.get("maid_interval").intValue();
        expectedShots = limit || mode.equals("off") ? 1 : mode.equals("stock") ? 32 : 8;
        expectedRounds = mode.equals("max_gap") ? 2 : 10;
        start(level);
        for (int i = 0; i < (limit ? 1 : 6); i++) enemy(level, 12, i - (limit ? 0 : 3), false);
    }

    private void profileReport() throws ReflectiveOperationException {
        check(salvos.size() == expectedRounds && launched == expectedRounds * expectedShots, profile + " " + salvos);
        check(maid.getMainHandItem().getDamageValue() == expectedRounds, "profile wear");
        verifyGaps(expectedShots);
        if (profile.equals("short_life")) check(peak == 8, "overlapping short-lived shots " + peak);
        if (profile.equals("stock")) check(peak > 32, "missing overlapping shots " + peak);
        System.out.println("TLM_METRIC profile=" + profile + " gap=" + gap + " rounds=" + expectedRounds + " each="
                + expectedShots + " total=" + launched + " peak=" + peak);
        expectedRounds = 0;
        clear();
        applyValues();
    }

    private void fractional(ServerLevel level, String mode) throws ReflectiveOperationException {
        int rank = switch (mode) {
            case "fraction_one" -> 1;
            case "fraction_two" -> 2;
            case "fraction_three", "fraction_reset" -> 3;
            default -> 0;
        };
        double reduction = mode.equals("fraction_reset") ? 5 : .625;
        check(save(snapshot(), Map.of("maid_quick_charge", reduction, "maid_interval", 22d)), "fraction edit");
        check(snapshot().get("quick_charge") == .5 && snapshot().get("maid_quick_charge") == reduction, "charge leaked");
        fractionalGap = 22 - rank * reduction;
        check(MaidGoheiConfig.interval(22, reduction, rank).doubleValue() == fractionalGap, "preview");
        start(level);
        equip(rank % 2 == 0);
        maid.getMainHandItem().enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.QUICK_CHARGE), 3);
        maid.setItemSlot(EquipmentSlot.OFFHAND, maid.getMainHandItem().copy());
        equip(rank % 2 != 0);
        if (rank > 0) {
            var key = EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.QUICK_CHARGE);
            maid.getMainHandItem().enchant(key, rank);
        }
        expectedRounds = 17;
        enemy(level, 12, 0, false);
    }

    private void fractionalReport() throws ReflectiveOperationException {
        var ticks = List.copyOf(salvos.keySet());
        check(ticks.size() == expectedRounds && launched == 2 * expectedRounds, "fractional shot count " + salvos);
        check(maid.getMainHandItem().getDamageValue() == expectedRounds && maid.getOffhandItem().getDamageValue() == 0,
                "fractional wear");
        for (int i = 1; i < ticks.size(); i++) {
            int measured = ticks.get(i) - ticks.get(i - 1);
            check(measured == Math.floor(fractionalGap) || measured == Math.ceil(fractionalGap), "gap outlier " + salvos);
            check(Math.abs(ticks.get(i) - ticks.getFirst() - fractionalGap * i) < 1, "accumulated drift " + salvos);
        }
        check(ticks.getLast() - ticks.getFirst() == fractionalGap * 16, "wrong 16 intervals");
        System.out.println("TLM_METRIC fractional average=" + fractionalGap + " ticks=" + ticks);
        expectedRounds = 0;
        clear();
        applyValues();
    }

    private void cadence(ServerLevel level, boolean quick) {
        start(level);
        if (quick) {
            MaidGoheiConfig.QUICK_CHARGE.set(2d);
            enchant(level, true);
        }
        gap = quick ? 27 : 29;
        enemy(level, 12, 0, false);
    }

    private void cadenceReport() {
        check(maid != null && time >= 180 && salvos.size() >= 4, "cadence rounds " + salvos);
        verifyGaps(2);
        check(maid.getMainHandItem().getDamageValue() == salvos.size(), "cadence durability");
        System.out.println("TLM_METRIC cadence interval=" + gap + " shots=" + salvos);
        clear();
    }

    private void verifyGaps(int shots) {
        var ticks = List.copyOf(salvos.keySet());
        for (int i = 1; i < ticks.size(); i++) {
            check(ticks.get(i) - ticks.get(i - 1) == gap, "interval " + salvos);
        }
        check(salvos.values().stream().allMatch(n -> n == shots), "volley size " + salvos);
    }
}
