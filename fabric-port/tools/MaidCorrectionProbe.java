package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.CorrectionCone;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskIdle;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Real attack task, projectiles and tick loop. Only the test commands move a target or override a launch axis. */
public final class MaidCorrectionProbe extends MaidVolleyProbe {
    private static final double EPS = 1.0e-5;
    private static final List<String> VIEWS = List.of("plain", "bare", "other", "visual", "swapped");
    private int viewId;
    private EntityDanmaku active;
    private double originalSpeed;
    private int beforeChunks;
    private boolean stepped;

    @Override
    public void onInitializeServer() {
        super.onInitializeServer();
        CommandRegistrationCallback.EVENT.register((dispatcher, build, selection) -> {
            for (var mode : List.of("control", "control_end", "cone", "filters", "moving", "result", "limit", "budget", "disable", "straight",
                    "switch", "stopped", "protected", "safe", "regular", "guided", "miss", "guided_miss", "load_result",
                    "plain", "bare", "other", "visual", "swapped", "release")) {
                dispatcher.register(Commands.literal("tlm_guide_" + mode).requires(ctx -> ctx.getEntity() == null)
                        .executes(ctx -> {
                            try {
                                ServerLevel level = ctx.getSource().getLevel();
                                command(level, mode);
                                System.out.println("TLM_PROBE ready " + mode);
                                return 1;
                            } catch (RuntimeException | AssertionError error) {
                                error.printStackTrace();
                                System.out.println("TLM_PROBE FAIL " + mode + " " + error);
                                return 0;
                            }
                        }));
            }
        });
        ServerTickEvents.START_LEVEL_TICK.register(this::begin);
        ServerTickEvents.END_LEVEL_TICK.register(this::end);
    }

    private void weapon(int rank, boolean sanae) {
        equip(sanae);
        if (rank > 0) {
            var enchantment = EnchantmentKeys.getEnchantmentHolder(maid.level().registryAccess(), EnchantmentKeys.TRAJECTORY_CORRECTION);
            maid.getMainHandItem().enchant(enchantment, rank);
        }
    }

    private void prepare(ServerLevel level) {
        start(level);
        maid.setNoAi(true);
        MaidGoheiConfig.GROUP_FIRE.set(false);
        MaidGoheiConfig.INACCURACY.set(0d);
        enemy(level, 10, 0, false);
        maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.copyOf(mobs));
    }

    private EntityDanmaku fire(int rank, boolean sanae) {
        weapon(rank, sanae);
        return fireEquipped(rank);
    }

    private EntityDanmaku fireEquipped(int rank) {
        check(bullets.isEmpty(), "uncleared bullets");
        maid.performRangedAttack(mobs.getFirst(), 1);
        check(bullets.size() == 1 && maid.getMainHandItem().getDamageValue() == 1, "one bullet and one wear");
        var shot = bullets.iterator().next();
        boolean enabled = MaidGoheiConfig.TRAJECTORY_CORRECTION.get()
                && Math.toRadians(rank * MaidGoheiConfig.CORRECTION_DEGREES.get()) > 1.0e-5
                && Math.toRadians(MaidGoheiConfig.TURN_LIMIT.get()) > 1.0e-5;
        var expected = CorrectionCone.of(enabled ? rank : 0);
        check(shot.correctionCone() == expected, "marker " + shot.correctionCone() + " expected " + expected);
        return shot;
    }

    private static void place(LivingEntity target, Vec3 center) {
        target.setPos(center.x, center.y - target.getBbHeight() * .5, center.z);
    }

    private static Vec3 axis(double degrees) {
        double angle = Math.toRadians(degrees);
        return new Vec3(Math.cos(angle), 0, Math.sin(angle));
    }

    private static double degrees(Vec3 v) {
        return Math.toDegrees(Math.atan2(v.z, v.x));
    }

    private static void near(double actual, double expected, String description) {
        check(Math.abs(actual - expected) < EPS, description + " " + actual + " expected " + expected);
    }

    private static final Vec3 ORIGIN = new Vec3(8.5, 85.5, 16.5);

    private void testPoint(int rank, boolean sanae, double distance, double angle, double turn) {
        weapon(rank, sanae);
        testEquipped(rank, distance, angle, turn);
    }

    private void testEquipped(int rank, double distance, double angle, double turn) {
        var shot = fireEquipped(rank);
        place(mobs.getFirst(), ORIGIN.add(axis(angle).scale(distance)));
        shot.setPos(ORIGIN);
        shot.setDeltaMovement(.6, 0, 0);
        shot.needsSync = false;
        shot.tick();
        String which = "rank=" + rank + " distance=" + distance + " angle=" + angle;
        check(!shot.isRemoved(), "removed " + which);
        near(degrees(shot.getDeltaMovement()), turn, which);
        near(shot.getDeltaMovement().length(), .6 * .99f, "drag " + which);
        check(shot.needsSync == (turn != 0), "unneeded velocity sync " + which);
        resetShots();
    }

    private void cone(ServerLevel level) {
        check(!MaidGoheiConfig.TRAJECTORY_CORRECTION.get(), "default on");
        prepare(level);
        int chunks = level.getChunkSource().getLoadedChunksCount();
        for (boolean sanae : List.of(false, true)) testPoint(4, sanae, 10, 5, 0);
        MaidGoheiConfig.TRAJECTORY_CORRECTION.set(true);
        ServerConfig.GOHEI_ENABLED.set(false);
        ServerConfig.GOHEI_ATTACK_HOSTILE.set(false);
        ServerConfig.GOHEI_CORRECTION.set(0d);
        ServerConfig.GOHEI_TURN_LIMIT.set(0d);
        for (boolean sanae : List.of(false, true)) {
            testPoint(0, sanae, 10, 5, 0);
            for (int rank = 1; rank <= 4; rank++) {
                int radius = 4 + 2 * rank;
                int edge = 4 + 4 * rank;
                testPoint(rank, sanae, radius - .0001, edge - .001, rank * .625);
                testPoint(rank, sanae, radius - .0001, -edge + .001, -rank * .625);
                testPoint(rank, sanae, radius + .0001, 5, 0);
                testPoint(rank, sanae, radius - .0001, edge + .001, 0);
                testPoint(rank, sanae, radius - .0001, 0, 0);
                testPoint(rank, sanae, radius - .0001, 178, 0);
                testPoint(rank, sanae, radius - .0001, .3, .3);
            }
        }
        equipment(level);
        customAngles();
        check(level.getChunkSource().getLoadedChunksCount() == chunks, "cone loaded a chunk");
        clear();
        System.out.println("TLM_METRIC cone both=hakurei+sanae default=off plain=straight I-IV=60 checks"
                + " drag=vanilla player_enabled=false player_turn=0 chunks=unchanged");
    }

    private void equipment(ServerLevel level) {
        var identity = maid.getUUID();
        var correction = EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), EnchantmentKeys.TRAJECTORY_CORRECTION);
        var book = Items.ENCHANTED_BOOK.getDefaultInstance();
        book.enchant(correction, 4);
        check(book.get(DataComponents.STORED_ENCHANTMENTS).getLevel(correction) == 4, "missing book enchantment");
        for (boolean sanae : List.of(false, true)) {
            weapon(4, !sanae);
            maid.setItemSlot(EquipmentSlot.OFFHAND, maid.getMainHandItem().copy());
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, maid.getMainHandItem().copy());
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, book.copy());
            testPoint(0, sanae, 5, 7, 0);
            weapon(0, sanae);
            enchant(level, true);
            testEquipped(0, 5, 7, 0);
            weapon(0, sanae);
            maid.getMainHandItem().set(DataComponents.STORED_ENCHANTMENTS, book.get(DataComponents.STORED_ENCHANTMENTS));
            testEquipped(0, 5, 7, 0);
            testPoint(1, sanae, 5, 7, .625);
            testPoint(4, sanae, 5, 7, 2.5);
            testPoint(0, sanae, 5, 7, 0);
            // Replacing the main hand must neither cancel a shot already launched nor enchant the next one.
            var old = fire(4, sanae);
            old.setPos(ORIGIN);
            old.setDeltaMovement(.6, 0, 0);
            weapon(0, sanae);
            maid.performRangedAttack(mobs.getFirst(), 1);
            check(bullets.size() == 2, "expected simultaneous shots");
            var next = bullets.stream().filter(it -> it != old).findFirst().orElseThrow();
            next.setPos(ORIGIN);
            next.setDeltaMovement(.6, 0, 0);
            place(mobs.getFirst(), ORIGIN.add(axis(7).scale(5)));
            old.tick();
            next.tick();
            near(degrees(old.getDeltaMovement()), 2.5, "previous shot lost its enchantment");
            near(degrees(next.getDeltaMovement()), 0, "new shot inherited a previous enchantment");
            check(old.correctionCone() == CorrectionCone.IV && next.correctionCone() == CorrectionCone.OFF, "shared markers");
            check(maid.getOffhandItem().getDamageValue() == 0 && identity.equals(maid.getUUID()), "wrong hand or maid");
            resetShots();
            maid.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, ItemStack.EMPTY);
            ItemsUtil.setStackInSlot(maid.getMaidInv(), 1, ItemStack.EMPTY);
        }
        System.out.println("TLM_METRIC equipment same_maid=true both_gohei=true op=true offhand=IV backpack=IV+book"
                + " bare=0 quick_only=0 stored_only=0 I=.625 IV=2.5 swapped=0 simultaneous=2.5/0 PASS");
    }

    private void customAngles() {
        for (boolean sanae : List.of(false, true)) {
            MaidGoheiConfig.CORRECTION_DEGREES.set(0d);
            MaidGoheiConfig.TURN_LIMIT.set(180d);
            testPoint(4, sanae, 9, 9, 0);
            // Very small nonzero values must agree with the preview and avoid decorative guidance markers.
            MaidGoheiConfig.CORRECTION_DEGREES.set(.0002);
            testPoint(1, sanae, 5, 7, 0);
            testPoint(4, sanae, 5, 7, .0008);
            MaidGoheiConfig.TURN_LIMIT.set(.0001);
            testPoint(4, sanae, 5, 7, 0);
            MaidGoheiConfig.TURN_LIMIT.set(180d);
            MaidGoheiConfig.CORRECTION_DEGREES.set(15d);
            near(CorrectionCone.firstTurnDegrees(1, 15, 180), 8, "I preview");
            near(CorrectionCone.firstTurnDegrees(4, 15, 180), 20, "IV preview");
            testPoint(4, sanae, 9, 18, 18);
            MaidGoheiConfig.TURN_LIMIT.set(0d);
            testPoint(4, sanae, 9, 9, 0);
            MaidGoheiConfig.CORRECTION_DEGREES.set(.375);
            MaidGoheiConfig.TURN_LIMIT.set(2.25);
            for (int rank = 1; rank <= 4; rank++) testPoint(rank, sanae, 5, 7, .375 * rank);
            var shot = fire(4, sanae);
            shot.setPos(ORIGIN);
            shot.setDeltaMovement(.6, 0, 0);
            // Positive config edits apply on the next volley. Reverse turns consume the same absolute budget.
            MaidGoheiConfig.CORRECTION_DEGREES.set(1.75);
            MaidGoheiConfig.TURN_LIMIT.set(8.25);
            for (int step = 0; step < 4; step++) {
                place(mobs.getFirst(), shot.position().add(axis(step == 0 ? 10 : -10).scale(8)));
                shot.tick();
                near(degrees(shot.getDeltaMovement()), step == 0 ? 1.5 : .75, "snapshot and partial turn");
                check(shot.correctionCone() == (step == 0 ? CorrectionCone.IV : CorrectionCone.OFF), "budget marker");
            }
            resetShots();
            testPoint(4, sanae, 9, 12, 7);
            MaidGoheiConfig.TURN_LIMIT.set(.875);
            testPoint(4, sanae, 9, -12, -.875);
        }
        MaidGoheiConfig.CORRECTION_DEGREES.set(.625);
        MaidGoheiConfig.TURN_LIMIT.set(30d);
        System.out.println("TLM_METRIC tuning both=hakurei+sanae rate=0/.0002/.375/1.75/15 limit=0/.0001/.875/2.25/8.25/180"
                + " I-IV reverse=true partial=true next-volley=true player_turn=0 PASS");
    }

    private void filters(ServerLevel level) {
        prepare(level);
        MaidGoheiConfig.TRAJECTORY_CORRECTION.set(true);
        var target = mobs.getFirst();
        testPoint(4, false, 9, 4, 2.5);
        target.setInvisible(true);
        testPoint(4, false, 9, 4, 0);
        target.setInvisible(false);
        target.setInvulnerable(true);
        testPoint(4, false, 9, 4, 0);
        target.setInvulnerable(false);
        target.setCustomName(Component.literal("MaidNoAttackProtected"));
        testPoint(4, false, 9, 4, 0);
        target.setCustomName(null);
        var ignored = MaidConfig.MAID_ATTACK_IGNORE.get();
        MaidConfig.MAID_ATTACK_IGNORE.set(List.of("minecraft:creeper"));
        testPoint(4, false, 9, 4, 0);
        MaidConfig.MAID_ATTACK_IGNORE.set(ignored);
        var ranged = MaidConfig.MAID_RANGED_ATTACK_IGNORE.get();
        MaidConfig.MAID_RANGED_ATTACK_IGNORE.set(List.of("minecraft:creeper"));
        testPoint(4, false, 9, 4, 0);
        MaidConfig.MAID_RANGED_ATTACK_IGNORE.set(ranged);
        var board = level.getScoreboard();
        var team = board.addPlayerTeam("tlm_guide");
        board.addPlayerToTeam(maid.getOwner().getScoreboardName(), team);
        board.addPlayerToTeam(maid.getScoreboardName(), team);
        board.addPlayerToTeam(target.getScoreboardName(), team);
        check(maid.isAlliedTo(target) || target.isAlliedTo(maid), "test alliance");
        testPoint(4, false, 9, 4, 0);
        board.removePlayerTeam(team);
        MaidGoheiConfig.RANGE.set(8);
        testPoint(4, false, 9, 4, 0);
        MaidGoheiConfig.RANGE.set(0);
        maid.getBrain().eraseMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES);
        testPoint(4, false, 9, 4, 2.5);
        var wall = new BlockPos(12, 85, 16);
        level.setBlock(wall, Blocks.STONE.defaultBlockState(), 2);
        testPoint(4, false, 9, 4, 0);
        enemy(level, 9, -2, true);
        var alt = mobs.getLast();
        place(alt, ORIGIN.add(axis(-15).scale(9)));
        maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(alt, target));
        testPoint(4, false, 9, 4, -2.5);
        level.setBlock(wall, Blocks.AIR.defaultBlockState(), 2);
        testPoint(4, false, 9, 4, 2.5);
        target.setCustomName(Component.literal("MaidNoAttack"));
        testPoint(4, false, 9, 4, -2.5);
        var owner = maid.getOwner();
        place(owner, ORIGIN.add(axis(1).scale(9)));
        maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(owner, target));
        testPoint(4, false, 9, 4, 0);
        target.setCustomName(null);
        var dead = fire(4, false);
        dead.setPos(ORIGIN);
        dead.setDeltaMovement(.6, 0, 0);
        target.discard();
        dead.tick();
        near(degrees(dead.getDeltaMovement()), 0, "discarded target");
        clear();
        System.out.println("TLM_METRIC filters invisible invulnerable named ignored ranged-ignore allied distance wall"
                + " fallback re-open player dead primary-without-memory PASS");
    }

    private void shared(ServerLevel level) {
        prepare(level);
        for (int i = 1; i < 64; i++) enemy(level, 10 + i % 4, 1 + i / 4, false);
        var memory = new java.util.AbstractList<LivingEntity>() {
            int reads;
            public int size() { return mobs.size(); }
            public LivingEntity get(int index) { reads++; return mobs.get(index); }
        };
        maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, memory);
        var target = mobs.getFirst();
        place(target, ORIGIN.add(axis(6).scale(9)));
        var wall = new BlockPos(12, 85, 16);
        level.setBlock(wall, Blocks.STONE.defaultBlockState(), 2);
        MaidGoheiConfig.BULLETS.set(32);
        for (int setting = 0; setting < 5; setting++) {
            memory.reads = 0;
            MaidGoheiConfig.CORRECTION_DEGREES.set(setting == 3 ? 0d : .625);
            MaidGoheiConfig.TURN_LIMIT.set(setting == 4 ? 0d : 30d);
            MaidGoheiConfig.TRAJECTORY_CORRECTION.set(setting != 0);
            weapon(setting == 1 ? 0 : 4, false);
            maid.performRangedAttack(target, 1);
            check(bullets.size() == 32, "missing shared volley");
            int i = 0;
            for (var shot : List.copyOf(bullets)) {
                check(shot.correctionCone() == (setting == 2 ? CorrectionCone.IV : CorrectionCone.OFF), "32-shot marker");
                boolean blocked = (i++ % 2 == 0);
                shot.setPos(ORIGIN.add(0, 0, blocked ? 0 : 2));
                shot.setDeltaMovement(.6, 0, 0);
                shot.tick();
                near(degrees(shot.getDeltaMovement()), !blocked && setting == 2 ? -2.5 : 0, "per-projectile wall");
            }
            check(memory.reads == (setting == 2 ? 16 : 0), "reads for 32 projectiles " + memory.reads);
            resetShots();
        }
        level.setBlock(wall, Blocks.AIR.defaultBlockState(), 2);
        MaidGoheiConfig.BULLETS.set(1);
        MaidGoheiConfig.TURN_LIMIT.set(30d);
        System.out.println("TLM_METRIC 32 projectiles memory reads disabled=0 unenchanted=0 zeroRate=0 zeroLimit=0 guided=16 individual cover PASS");
        clear();
    }

    private int samples;
    private double turn;
    private String action;

    private void command(ServerLevel level, String mode) {
        switch (mode) {
            case "control" -> {
                prepare(level);
                beforeChunks = level.getChunkSource().getLoadedChunksCount();
            }
            case "control_end" -> {
                System.out.println("TLM_METRIC no-fire before=" + beforeChunks + " after="
                        + level.getChunkSource().getLoadedChunksCount());
                clear();
            }
            case "cone" -> cone(level);
            case "filters" -> {
                filters(level);
                shared(level);
            }
            case "moving", "limit", "disable", "switch", "protected", "plain", "bare", "other", "visual", "swapped" -> {
                if (!VIEWS.contains(mode) || mode.equals("plain")) {
                    prepare(level);
                    viewId = maid.getId();
                } else {
                    check(maid != null && maid.getId() == viewId, "changed maid in F3 sequence");
                }
                MaidGoheiConfig.TRAJECTORY_CORRECTION.set(!mode.equals("plain"));
                beforeChunks = level.getChunkSource().getLoadedChunksCount();
                if (VIEWS.contains(mode)) {
                    maid.setNoGravity(true);
                    maid.snapTo(8.5, 86.6 - maid.getEyeHeight(), 2.5, 0, 0);
                    var target = mobs.getFirst();
                    target.setPos(8.5, maid.getY() + .3f / target.getBbHeight(), 13.5);
                    target.setNoGravity(true);
                }
                if (mode.equals("other")) {
                    weapon(0, true);
                    enchant(level, true);
                    active = fireEquipped(0);
                } else {
                    active = fire(mode.equals("bare") || mode.equals("swapped") ? 0 : 4, true);
                }
                if (mode.equals("protected")) active.setImpedingLevel(2);
                action = mode;
                stepped = false;
                samples = 0;
                turn = 0;
                originalSpeed = active.getDeltaMovement().length();
                if (VIEWS.contains(mode)) {
                    place(mobs.getFirst(), new Vec3(8.5, 84.5, 13.5));
                } else if (!mode.equals("moving")) {
                    active.setPos(ORIGIN);
                    active.setDeltaMovement(originalSpeed, 0, 0);
                    mobs.getFirst().setNoGravity(true);
                }
            }
            case "safe" -> {
                var protectedTarget = mobs.getFirst();
                check(active.isRemoved() && bullets.isEmpty() && active.tickCount > 12 && active.tickCount <= 20, "no collision");
                check(protectedTarget.getHealth() == 512 && !protectedTarget.hasEffect(net.minecraft.world.effect.MobEffects.SLOWNESS),
                        "protected target was hurt");
                System.out.println("TLM_METRIC midflight protection after full turn hit=" + active.tickCount + " hp=512 slow=false");
                release(level);
            }
            case "result" -> {
                check(active.isRemoved() && bullets.isEmpty(), "expected real impact");
                var target = mobs.getFirst();
                check(target.getHealth() < 512 && target.getHealth() > 490, "miss " + target.getHealth());
                check(turn > 2 && active.tickCount <= 24, "straight or late impact");
                near(512 - target.getHealth(), active.getTotalDamage(), "damage changed");
                System.out.println("TLM_METRIC moving hit=" + active.tickCount + " maxYaw=" + turn
                        + " damage=" + active.getTotalDamage() + " speed=" + originalSpeed);
                release(level);
            }
            case "budget" -> {
                check(active.correctionCone() == CorrectionCone.OFF && samples >= 14, "budget not exhausted");
                near(degrees(active.getDeltaMovement()), 30, "total angle");
                System.out.println("TLM_METRIC budget total=30 perTick=2.5 stopped=true ticks=" + samples);
                release(level);
            }
            case "straight", "stopped" -> {
                check(active.correctionCone() == CorrectionCone.OFF && samples >= 5, "correction not stopped");
                near(degrees(active.getDeltaMovement()), 5, "late disable " + action);
                System.out.println("TLM_METRIC stopped by=" + action + " after=2 angle=5 ticks=" + samples);
                release(level);
            }
            case "regular", "guided", "miss", "guided_miss" -> load(level, mode.startsWith("guided"), mode.endsWith("miss"));
            case "load_result" -> report(level);
            case "release" -> {
                // The F3 client teleports between views and adds its own chunk tickets.
                // Fabric level callbacks keep running during tick freeze. The shot itself advances only on step.
                check(VIEWS.contains(action) && active.tickCount == 9 && !active.isRemoved(),
                        "incomplete F3 view " + action + " shot=" + active.tickCount + " callbacks=" + samples);
                double vertical = Math.abs(active.getDeltaMovement().y);
                check(action.equals("visual") ? vertical > .08 : vertical < EPS, "wrong F3 flight " + action + " y=" + vertical);
                System.out.println("TLM_METRIC F3 maid=" + viewId + " case=" + action
                        + " marker=" + active.correctionCone() + " verticalSpeed=" + vertical);
                active = null;
                if (action.equals("swapped")) clear();
                else resetShots();
                action = null;
            }
        }
    }

    private void release(ServerLevel level) {
        active = null;
        action = null;
        clear();
        int after = level.getChunkSource().getLoadedChunksCount();
        check(after == beforeChunks, "chunks changed " + beforeChunks + " -> " + after);
    }

    private void begin(ServerLevel level) {
        if (maid == null || maid.level() != level) return;
        if (loading) {
            loadStart(level);
            return;
        }
        if (active == null || active.isRemoved()) return;
        stepped = true;
        if (action.equals("moving")) {
            var target = mobs.getFirst();
            target.setPos(18.5, 80, 16.5 + Math.min(1.8, (samples + 1) * .14));
        } else if (!VIEWS.contains(action)) {
            if (samples == 2) {
                if (action.equals("disable")) MaidGoheiConfig.TRAJECTORY_CORRECTION.set(false);
                if (action.equals("switch")) maid.setTask(new TaskIdle());
            }
            if (action.equals("protected") && samples >= 12) {
                check(active.correctionCone() == CorrectionCone.OFF, "still steering");
                if (samples == 12) {
                    var target = mobs.getFirst();
                    target.setCustomName(Component.literal("MaidNoAttackAfterTurn"));
                    place(target, active.position().add(axis(30).scale(2)));
                }
            } else {
                place(mobs.getFirst(), active.position().add(axis(degrees(active.getDeltaMovement()) + 11).scale(8)));
            }
        }
    }

    private void end(ServerLevel level) {
        if (maid == null || maid.level() != level) return;
        if (loading) {
            loadEnd();
            return;
        }
        if (active == null || active.isRemoved() || !stepped) return;
        stepped = false;
        samples++;
        if (VIEWS.contains(action)) return;
        double yaw = degrees(active.getDeltaMovement());
        near(active.getDeltaMovement().length(), originalSpeed * Math.pow(.99f, samples), "speed changed");
        if (action.equals("moving")) {
            turn = Math.max(turn, yaw);
        } else {
            int count = action.equals("limit") || action.equals("protected") ? 12 : 2;
            near(yaw, Math.min(count, samples) * 2.5, "turn " + action + " at " + samples);
        }
    }

    private static final int WARM = 220, SAMPLES = 880, DRAIN = 220;
    private final long[] elapsed = new long[SAMPLES];
    private final ServerMetrics metrics = new ServerMetrics();
    private boolean loading, guided, miss;
    private int seen;
    private long started;

    private void load(ServerLevel level, boolean guided, boolean miss) {
        start(level);
        maid.setNoAi(true);
        weapon(4, false);
        MaidGoheiConfig.GROUP_FIRE.set(true);
        MaidGoheiConfig.TRAJECTORY_CORRECTION.set(guided);
        MaidGoheiConfig.INACCURACY.set(0d);
        for (var i = 0; i < 96; i++) {
            enemy(level, 10 + 1.5 * (i / 12), (i % 12 - 5) * 1.45, false);
        }
        maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.copyOf(mobs));
        beforeChunks = level.getChunkSource().getLoadedChunksCount();
        this.guided = guided;
        this.miss = miss;
        loading = true;
        started = samples = seen = 0;
    }

    private void loadStart(ServerLevel level) {
        if (samples == WARM) metrics.start();
        started = System.nanoTime();
        if (samples >= WARM + SAMPLES || samples % 22 != 0) return;
        for (var mob : mobs) {
            if (mob.getHealth() < mob.getMaxHealth()) seen++;
            mob.setHealth(mob.getMaxHealth());
        }
        var prev = launched;
        maid.performRangedAttack(mobs.get(5), 1);
        check(launched == prev + 32, "missing fan");
        for (var shot : bullets) {
            if (shot.tickCount != 0) continue;
            check(shot.correctionCone() == (guided ? CorrectionCone.IV : CorrectionCone.OFF), "fan marker");
            if (miss) shot.setPos(shot.getX(), 106.5, shot.getZ());
        }
    }

    private void loadEnd() {
        if (started == 0) return;
        if (samples >= WARM && samples < WARM + SAMPLES) elapsed[samples - WARM] = System.nanoTime() - started;
        if (++samples == WARM + SAMPLES) metrics.finish("maid-" + (miss ? "miss-" : "") + (guided ? "IV" : "plain"), SAMPLES);
        if (samples == WARM + SAMPLES + DRAIN) loading = false;
    }

    private void report(ServerLevel level) {
        check(!loading && samples == WARM + SAMPLES + DRAIN, "incomplete load window");
        check(launched == 1600 && bullets.isEmpty() && (miss ? seen == 0 : seen > 0), "spawn=" + launched + " remaining=" + bullets.size());
        check(maid.getMainHandItem().getDamageValue() == 50, "durability");
        Arrays.sort(elapsed);
        if (miss) check(peak == 320, "expected ten overlapping volleys " + peak);
        System.out.printf(Locale.ROOT, "TLM_METRIC guided=%s miss=%s mobs=96 rounds=50 spawned=%d remaining=%d peak=%d"
                        + " damaged=%d p50=%.4fms p95=%.4fms p99=%.4fms chunkDelta=%d%n",
                guided, miss, launched, bullets.size(), peak, seen, elapsed[SAMPLES / 2] / 1e6,
                elapsed[95 * SAMPLES / 100] / 1e6, elapsed[99 * SAMPLES / 100] / 1e6,
                level.getChunkSource().getLoadedChunksCount() - beforeChunks);
        release(level);
    }
}
