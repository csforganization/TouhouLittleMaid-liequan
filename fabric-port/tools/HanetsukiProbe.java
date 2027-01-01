package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig.Match;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskBoardGames;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskIdle;
import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.newyearsdelight.hanetsuki.HaneEntity;
import com.newyearsdelight.item.HagoitaItem;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;

public final class HanetsukiProbe implements DedicatedServerModInitializer {
    private static final AABB COURT = new AABB(-6, 72, -6, 22, 92, 22);
    private EntityMaid east, west, loser;
    private int serves, hits, saved, previous;
    private int rallyReturns, previousRally;
    private long westReady, eastReady;
    private int westRewards, eastRewards;
    private String fault;
    private static final int SLOPE_TRIALS = 32;
    private boolean slopes;
    private final ArrayDeque<String> trace = new ArrayDeque<>();
    private FakePlayer owner, guest;
    private ItemEntity distraction;
    private boolean received;
    private double drift;

    @Override
    public void onInitializeServer() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var level = server.overworld();
            if (east == null || east.level() != level || fault != null) return;
            try {
                if (fairTick >= 0) {
                    fairMatch(level);
                } else if (terrain >= 0) {
                    playTerrain(level);
                } else if (trial >= 0) {
                    exercise(level);
                } else if (owner == null) {
                    track(level);
                } else if (!received) {
                    drift = Math.max(drift, east.distanceToSqr(11.5, 80, 8.5));
                    received = level.getEntitiesOfClass(HaneEntity.class, COURT).stream()
                            .anyMatch(b -> b.rally() > 0 && east.getUUID().equals(b.lastHitter()));
                }
            } catch (Throwable error) {
                error.printStackTrace();
                fault = error.toString();
            }
        });
        for (String step : List.of("start", "speed", "slopes", "enable", "check", "serve", "receive", "resume", "courts", "terrain", "fair")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_hane_" + step).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            if ("slopes".equals(step) || "speed".equals(step)) {
                                slopes = "slopes".equals(step);
                                owner = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "HaneOwner"));
                                level.addNewPlayer(owner);
                                east = player(level, 24);
                                if (slopes) terrain = 0;
                                else fairTick = 0;
                            } else if ("start".equals(step)) {
                                check(ServerConfig.HANETSUKI_FAIR.get(), "fair must be on by default");
                                ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
                                ServerConfig.ACTIVITY_POWER_CHANCE.set(0);
                                Match.HANETSUKI_MAID.enabled.set(false);
                                west = player(level, 4);
                                east = player(level, 11);
                                west.setTame(true, false);
                                east.setTame(true, false);
                                ItemsUtil.setStackInSlot(west.getMaidInv(), 0, item("hane"));
                            } else if ("enable".equals(step)) {
                                check(serves == 0 && count(west) == 1, "disabled");
                                check(west.getFavorability() == 0 && east.getFavorability() == 0, "reward before serve");
                                check(HanetsukiGame.playing(east) && HanetsukiGame.playing(west), "task");
                                Match.HANETSUKI_MAID.enabled.set(true);
                            } else if ("check".equals(step)) {
                                int xp = east.getExperience() + west.getExperience();
                                System.out.println("HANE stats " + serves + "/" + hits + "/" + saved + " XP " + xp
                                        + " positions " + west.position() + " " + east.position());
                                check(serves >= 2 && hits >= 3 && saved > 0 && xp > 0 && xp <= serves, "rallies");
                                System.out.println("HANE rewards serves=" + serves + " returns=" + rallyReturns
                                        + " favor=" + west.getFavorability() + "+" + east.getFavorability());
                                check(west.getFavorability() > 0 && east.getFavorability() > 0, "missing play reward");
                                east.discard();
                                west.discard();
                                level.getEntitiesOfClass(HaneEntity.class, COURT).forEach(HaneEntity::discard);
                                level.getEntitiesOfClass(ItemEntity.class, COURT).forEach(ItemEntity::discard);
                                owner = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "HaneOwner"));
                                owner.snapTo(4.5, 80, 8.5, -90, 0);
                                owner.setItemInHand(InteractionHand.MAIN_HAND, item("hagoita"));
                                level.addNewPlayer(owner);
                                guest = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "HaneGuest"));
                                guest.snapTo(6.5, 80, 1.5, 0, 0);
                                level.addNewPlayer(guest);
                                east = player(level, 11);
                                east.setTame(true, false);
                                east.setOwner(owner);
                                east.getSchedulePos().changeHomeMode(east, false);
                                east.setPickup(true);
                                distraction = new ItemEntity(level, 11.5, 80, 3.5, new ItemStack(Items.DIAMOND));
                                check(level.addFreshEntity(distraction), "drop");
                            } else if ("serve".equals(step)) {
                                check(maidStable(), "walked away before serve " + drift);
                                owner.setYRot(-90);
                                owner.setXRot(0);
                                HaneEntity.serve(level, owner);
                            } else if ("receive".equals(step)) {
                                System.out.println("HANE follow return=" + received + " displacement²=" + drift);
                                check(received && maidStable(), "failed return or chased other items");
                                owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                                distraction.discard();
                            } else if ("resume".equals(step)) {
                                check(east.distanceToSqr(owner) < 16, "follow not restored " + east.position());
                                trial = 0;
                            } else if ("courts".equals(step)) {
                                check(fault == null, fault);
                                check(trial == COURTS.size() && failures == 0, "court trials " + trial + " failures " + failures);
                                terrain = 0;
                            } else if ("terrain".equals(step)) {
                                check(fault == null, fault);
                                check(terrain == (slopes ? SLOPE_TRIALS : GROUNDS.size()) && failures == 0,
                                        "terrain trials " + terrain + " failures " + failures);
                                fairTick = 0;
                            } else {
                                check(fault == null && fairTick >= 260, "fair run incomplete " + fault);
                            }
                            check(fault == null, fault);
                            System.out.println("TLM_PROBE PASS hanetsuki " + step);
                        } catch (Throwable error) {
                            error.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + error);
                        }
                        return 1;
                    })));
        }
    }

    private enum Court { BACKPEDAL, WIDE, BOUNDARY, REMOTE, SHORT, RECOVERY, CHANGE_HAND, DEPART, SCREEN, MID_FLIGHT, RALLY, STOW, BLOCKED, EXIT, REPLAY }
    private static final List<Court> COURTS = List.of(Court.values());
    private static final AABB ARENA = new AABB(-16, 72, -16, 48, 95, 32);
    private int trial = -1, elapsed, failures;
    private Vec3 previousPosition;
    private double maxStep, maxZ;
    private BlockPos home;
    private boolean returned, recovered, stayed;
    private HaneEntity serve;
    private int returns, shots;
    private boolean awaitingRejoin;
    private static final BlockPos SCREEN = new BlockPos(20, 81, 8);

    // Only the owner and the ball are scripted. The maid must reach each shot with her own movement.
    private void exercise(ServerLevel level) {
        if (trial == COURTS.size()) return;
        Court test = COURTS.get(trial);
        int finish = switch (test) {
            case RALLY -> 800;
            case REPLAY -> 210;
            default -> 145;
        };
        if (elapsed == 0) {
            east.discard();
            level.getEntitiesOfClass(HaneEntity.class, ARENA).forEach(HaneEntity::discard);
            level.getEntitiesOfClass(ItemEntity.class, ARENA).forEach(ItemEntity::discard);
            owner.snapTo(test == Court.WIDE ? 8.5 : 17.5, 80, 8.5, -90, 0);
            owner.setItemInHand(InteractionHand.MAIN_HAND, item("hagoita"));
            east = player(level, 24);
            east.setTame(true, false);
            east.setOwner(owner);
            east.setPickup(false);
            home = switch (test) {
                case REMOTE, RECOVERY, SCREEN, RALLY, STOW, BLOCKED, EXIT, REPLAY -> new BlockPos(4, 80, 8);
                case BOUNDARY -> new BlockPos(24, 80, -3);
                default -> null;
            };
            if (home == null) {
                east.getSchedulePos().changeHomeMode(east, false);
            } else {
                east.getSchedulePos().setWorkPos(home);
                east.getSchedulePos().setConfigured(true);
                east.getSchedulePos().restrictTo(east);
            }
            previousPosition = east.position();
            maxStep = maxZ = 0;
            returned = recovered = false;
            stayed = true;
            serve = null;
            returns = shots = 0;
            awaitingRejoin = false;
        } else if (elapsed <= finish) {
            maxStep = Math.max(maxStep, east.position().distanceTo(previousPosition));
            maxZ = Math.max(maxZ, east.getZ() - 8.5);
            previousPosition = east.position();
            // Block the eye line for ten ticks, including a scheduled return-home check.
            if (test == Court.SCREEN || test == Court.MID_FLIGHT) {
                int blockAt = test == Court.SCREEN ? 36 : 83;
                if (elapsed == blockAt) level.setBlockAndUpdate(SCREEN, Blocks.STONE.defaultBlockState());
                if (elapsed == blockAt + 10) level.setBlockAndUpdate(SCREEN, Blocks.AIR.defaultBlockState());
            }
            if (elapsed == 80) {
                stayed = east.distanceToSqr(owner) > 16 && east.distanceToSqr(owner) < 100;
                owner.setYRot(switch (test) {
                    case BOUNDARY, REMOTE -> -55;
                    case SHORT -> -125;
                    default -> -90;
                });
                owner.setXRot(0);
                serve = HaneEntity.serve(level, owner);
                if (test == Court.RECOVERY || test == Court.REPLAY) {
                    // A low ball lands before a legal strike. Only the losing maid can pick it up.
                    serve.snapTo(28.5, 80.12, 8.5, 0, 0);
                    serve.setDeltaMovement(0, -0.3, 0);
                }
                if (test == Court.CHANGE_HAND) owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
            if (test == Court.REPLAY && elapsed == 84) {
                owner.setYRot(-115);
                serve = HaneEntity.serve(level, owner);
            }
            if (test == Court.BACKPEDAL && elapsed > 80 && elapsed <= 100) {
                owner.snapTo(17.5 - 0.45 * (elapsed - 80), 80, 8.5, -90, 0);
            }
            if (serve != null && east.getUUID().equals(serve.lastHitter()) && serve.rally() > 0) returned = true;
            if ((test == Court.RECOVERY || test == Court.REPLAY) && count(east) == 1) recovered = true;
            if (home != null) check(east.hasHome() && home.equals(east.getHomePosition())
                    && home.equals(east.getSchedulePos().getWorkPos()), "changed Home during play");
            if (test == Court.RALLY && serve != null && serve.isAlive()) rally();
            if (elapsed == finish) {
                if (test == Court.DEPART) owner.snapTo(-9.5, 80, 8.5, -90, 0);
                if (test == Court.BLOCKED) level.setBlockAndUpdate(SCREEN, Blocks.STONE.defaultBlockState());
                else if (test == Court.EXIT) owner.snapTo(-9.5, 80, 8.5, -90, 0);
                else if (test == Court.STOW) east.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                else owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
        } else if (elapsed == finish + 135) {
            if (test == Court.BLOCKED) level.setBlockAndUpdate(SCREEN, Blocks.AIR.defaultBlockState());
            boolean restored = !east.getGameManager().isOnCourt() && (home == null
                    ? east.distanceToSqr(owner) < 36 : east.hasHome() && east.isWithinHome() && home.equals(east.getHomePosition()));
            boolean ok = stayed && maxStep < 1.5 && restored && (test == Court.RECOVERY ? recovered : returned)
                    && (test != Court.BOUNDARY || maxZ > 1.5)
                    && (test != Court.RALLY || returns >= 10) && (test != Court.REPLAY || recovered);
            System.out.println("HANE " + test + " " + (ok ? "PASS" : "FAIL") + " stayed=" + stayed
                    + " maxStep=" + maxStep + " maxZ=" + maxZ + " returned=" + returned + " recovered=" + recovered
                    + " restored=" + restored + " returns=" + returns + " swings=" + shots + " end=" + east.position());
            if (!ok) failures++;
            if (test == Court.EXIT || test == Court.BLOCKED) {
                // In both cases the player kept the racket equipped when originally leaving.
                awaitingRejoin = true;
                if (test == Court.EXIT) owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            } else {
                advanceTrial();
                return;
            }
        } else if (awaitingRejoin && elapsed == finish + 140) {
            owner.snapTo(east.getX() - 7, east.getY(), east.getZ(), -90, 0);
            if (test == Court.EXIT) owner.setItemInHand(InteractionHand.MAIN_HAND, item("hagoita"));
            else serve = HaneEntity.serve(level, owner);
        } else if (awaitingRejoin && elapsed == finish + 178) {
            boolean resumed = east.getGameManager().isOnCourt() && (test == Court.EXIT
                    || east.getUUID().equals(serve.lastHitter()) && serve.rally() > 0);
            System.out.println("HANE rejoin " + test + " " + resumed);
            if (!resumed) failures++;
            advanceTrial();
            return;
        }
        elapsed++;
    }

    private enum Ground {
        DOWN_ONE, DOWN_THREE, UP_TWO, GLASS, SLAB, LOWER_DROP, HIGHER_DROP, SWAP_DROP,
        OWNER_TOSS, LOOSE, NO_STEAL, REPEAT, HIGH_OWNER, LOW_OWNER, SLOPE_RALLY,
        EDGE, BLOCKED_BALL, FULL_BAG, OTHER_THROWER, MERGE
    }

    private static final List<Ground> GROUNDS = List.of(Ground.values());
    private int terrain = -1;
    private boolean served, wet;
    private ItemEntity loose;

    private void playTerrain(ServerLevel level) {
        if (terrain == (slopes ? SLOPE_TRIALS : GROUNDS.size())) return;
        Ground test = slopes ? Ground.SLOPE_RALLY : GROUNDS.get(terrain);
        if (elapsed == 0) {
            east.discard();
            level.getEntitiesOfClass(HaneEntity.class, ARENA).forEach(HaneEntity::discard);
            level.getEntitiesOfClass(ItemEntity.class, ARENA).forEach(ItemEntity::discard);
            // The side court starts one block to the maid's right. Full blocks form walkable stairs.
            int difference = switch (test) {
                case HIGH_OWNER -> 3;
                case LOW_OWNER -> -3;
                case SLOPE_RALLY -> 1;
                default -> 0;
            };
            for (int z = 3; z <= 19; z++) {
                int height = z <= 8 ? 0 : switch (test) {
                    case DOWN_ONE -> -1;
                    case DOWN_THREE, LOWER_DROP, OWNER_TOSS, SWAP_DROP, REPEAT -> -Math.min(z - 8, 3);
                    case HIGHER_DROP, UP_TWO -> Math.min(z - 8, 2);
                    default -> 0;
                };
                for (int x = 15; x <= 33; x++) {
                    int rise = Math.clamp(21 - x, 0, Math.abs(difference)) * Integer.signum(difference);
                    for (int y = 76; y <= 83; y++) {
                        var block = y >= 80 + height + rise ? Blocks.AIR : Blocks.STONE;
                        if (z > 8 && y == 79 && test == Ground.GLASS) block = Blocks.GLASS;
                        if (z > 8 && y == 79 && test == Ground.SLAB) block = Blocks.STONE_SLAB;
                        if (test == Ground.EDGE && x == 24 && z == 13 && y == 79) block = Blocks.WATER;
                        if (test == Ground.BLOCKED_BALL && Math.abs(x - 24) <= 1 && Math.abs(z - 11) <= 1
                                && (x != 24 || z != 11 || y >= 82)) block = Blocks.GLASS;
                        level.setBlock(new BlockPos(x, y, z), block.defaultBlockState(), 2);
                    }
                }
            }
            owner.snapTo(17.5, 80 + difference, 8.5, difference == 0 ? -55 : -90, 0);
            owner.setItemInHand(InteractionHand.MAIN_HAND, item("hagoita"));
            east = player(level, 24);
            east.setTame(true, false);
            east.setOwner(owner);
            east.setPickup(false);
            home = new BlockPos(4, 80, 8);
            east.getSchedulePos().setWorkPos(home);
            east.getSchedulePos().setConfigured(true);
            east.getSchedulePos().restrictTo(east);
            previousPosition = east.position();
            maxStep = maxZ = 0;
            trace.clear();
            if (slopes) east.getRandom().setSeed(terrain * 13579L + 22);
            served = returned = recovered = wet = false;
            returns = shots = 0;
            serve = null;
            loose = null;
        } else {
            wet |= east.isInWater();
            if (elapsed == 40) {
                switch (test) {
                    case LOWER_DROP, HIGHER_DROP, SWAP_DROP -> {
                        serve = HaneEntity.serve(level, owner);
                        serve.snapTo(24.5, test == Ground.HIGHER_DROP ? 82.12 : 77.12, 13.5, 0, 0);
                        serve.setDeltaMovement(0, -0.3, 0);
                        if (test == Ground.SWAP_DROP) owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    }
                    case OWNER_TOSS, LOOSE, EDGE, OTHER_THROWER, FULL_BAG -> {
                        if (test == Ground.FULL_BAG) {
                            var bag = east.getAvailableInv(false);
                            for (int i = 0; i < bag.size(); i++) {
                                if (bag.getAmountAsInt(i) == 0) ItemsUtil.setStackInSlot(bag, i, new ItemStack(Items.STONE, 64));
                            }
                        }
                        loose = new ItemEntity(level, 24.5, test == Ground.OWNER_TOSS ? 77.2 : 80.2, 13.5,
                                item("hane"), 0, 0, 0);
                        loose.setDefaultPickUpDelay();
                        if (test == Ground.OWNER_TOSS) loose.setThrower(owner);
                        if (test == Ground.OTHER_THROWER) {
                            distraction = new ItemEntity(level, 23.5, 80, 12.5, new ItemStack(Items.DIAMOND));
                            check(level.addFreshEntity(distraction), "distraction");
                            loose.setThrower(guest);
                        }
                        check(level.addFreshEntity(loose), "loose ball");
                    }
                    case BLOCKED_BALL -> {
                        loose = new ItemEntity(level, 24.5, 80.2, 11.5, item("hane"), 0, 0, 0);
                        check(level.addFreshEntity(loose), "blocked ball");
                        var spare = new ItemEntity(level, 24.5, 80.2, 3.5, item("hane"), 0, 0, 0);
                        check(level.addFreshEntity(spare), "spare ball");
                    }
                    case NO_STEAL, MERGE -> ItemsUtil.setStackInSlot(east.getMaidInv(), 0, item("hane"));
                    default -> serve = HaneEntity.serve(level, owner);
                }
            }
            if (test == Ground.REPEAT && (elapsed == 110 || elapsed == 180)) {
                owner.setYRot(elapsed == 110 ? -90 : -55);
                serve = HaneEntity.serve(level, owner);
                returned = false;
            }
            if (test == Ground.MERGE && elapsed == 100) {
                var reserved = level.getEntitiesOfClass(ItemEntity.class, ARENA, d -> HanetsukiGame.reservedForOther(d, east));
                check(reserved.size() == 1, "expected reserved player ball");
                var first = reserved.getFirst();
                loose = new ItemEntity(level, first.getX(), first.getY(), first.getZ(), item("hane"), 0, 0, 0);
                loose.setThrower(guest);
                check(level.addFreshEntity(loose), "neighboring ball");
            }
            if (test == Ground.FULL_BAG && elapsed == 75) {
                check(loose.isAlive() && count(east) == 0, "picked up with a full bag");
                owner.setYRot(-90);
                serve = HaneEntity.serve(level, owner);
            }
            if (test == Ground.SLOPE_RALLY && serve != null && serve.isAlive()) {
                rally();
                if (trace.size() == 16) trace.removeFirst();
                trace.addLast("HANE trace " + terrain + " t=" + elapsed + " hit=" + serve.rally()
                        + " from=" + (east.getUUID().equals(serve.lastHitter()) ? "maid" : "owner")
                        + " maid=" + east.position() + " ball=" + serve.position() + " vel=" + serve.getDeltaMovement()
                        + " visible=" + east.hasLineOfSight(serve));
            } else if (test != Ground.SLOPE_RALLY && !returned && serve != null && east.getUUID().equals(serve.lastHitter()) && serve.rally() > 0) {
                returned = true;
                returns++;
            }
            if (count(east) == 1 && test != Ground.NO_STEAL) recovered = true;
            if (!served) served = level.getEntitiesOfClass(HaneEntity.class, ARENA).stream()
                    .anyMatch(b -> b.rally() == 0 && east.getUUID().equals(b.lastHitter()));
            // Holding the racket is no longer expected after a switched-hand recovery and a return Home.
            if (test != Ground.SWAP_DROP || !recovered) maxStep = Math.max(maxStep, east.position().distanceTo(previousPosition));
            maxZ = Math.max(maxZ, east.getZ() - 8.5);
            previousPosition = east.position();
            if (elapsed == (test == Ground.SLOPE_RALLY ? 720 : test == Ground.REPEAT ? 240 : 155)) {
                var drops = level.getEntitiesOfClass(ItemEntity.class, ARENA, d -> HanetsukiGame.isHane(d.getItem()));
                boolean ok = switch (test) {
                    case LOWER_DROP, HIGHER_DROP, OWNER_TOSS, LOOSE, EDGE -> recovered && served && !wet;
                    case BLOCKED_BALL -> recovered && served && loose.isAlive();
                    case FULL_BAG -> loose.isAlive() && returned && !recovered && maxZ < 1;
                    case OTHER_THROWER -> loose.isAlive() && distraction.isAlive() && !recovered && maxZ < 1;
                    case SLOPE_RALLY -> returns >= 8;
                    case MERGE -> served && drops.size() == 2 && drops.stream().allMatch(d -> d.getItem().getCount() == 1)
                            && drops.stream().filter(d -> HanetsukiGame.reservedForOther(d, east)).count() == 1;
                    case SWAP_DROP -> recovered && east.isWithinHome() && !east.getGameManager().isOnCourt();
                    case NO_STEAL -> served && count(east) == 0 && drops.size() == 1
                            && HanetsukiGame.reservedForOther(drops.getFirst(), east);
                    case REPEAT -> returns == 3;
                    default -> returned;
                };
                ok &= home.equals(east.getHomePosition()) && maxStep < 1.5;
                System.out.println("HANE terrain " + test + " " + (ok ? "PASS" : "FAIL") + " returned=" + returns
                        + " pickup=" + recovered + " served=" + served + " step=" + maxStep + " lateral=" + maxZ
                        + " end=" + east.position() + " drops=" + drops.stream().map(ItemEntity::position).toList());
                if (!ok) {
                    failures++;
                    trace.forEach(System.out::println);
                }
                terrain++;
                elapsed = 0;
                return;
            }
        }
        elapsed++;
    }

    private int fairTick = -1;
    private boolean soloChecked;
    private static final double SPRINT = 0.2806167401;

    private void fairMatch(ServerLevel level) {
        int n = fairTick++;
        if (n == 0) {
            east.discard();
            level.getEntitiesOfClass(HaneEntity.class, ARENA).forEach(HaneEntity::discard);
            level.getEntitiesOfClass(ItemEntity.class, ARENA).forEach(ItemEntity::discard);
            owner.snapTo(17.5, 80, 8.5, -90, 0);
            owner.setItemInHand(InteractionHand.MAIN_HAND, item("hagoita"));
            east = player(level, 24);
            east.setTame(true, false);
            east.setOwner(owner);
            east.setPickup(false);
            east.getSchedulePos().changeHomeMode(east, false);
            east.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.65);
            maxStep = 0;
            recovered = served = false;
        } else if (n == 40) {
            check(HanetsukiGame.onCourt(east), "no real match");
            check(ServerConfig.HANETSUKI_FAIR.get(), "fair default changed");
            tryMotion(new Vec3(0.48, 0, 0), SPRINT);
            tryMotion(new Vec3(0.09, 0, 0.12), 0.15);
            tryMotion(new Vec3(0.36, 0.36, -0.48), SPRINT);
            tryMotion(new Vec3(-0.7, -0.16, 0), SPRINT);
            ServerConfig.HANETSUKI_FAIR.set(false);
            tryMotion(new Vec3(0.6, 0, 0), 0.6);
            ServerConfig.HANETSUKI_FAIR.set(true);
            tryMotion(new Vec3(0, 0, 0.5), SPRINT);
            // A real loose ball on the court triggers the maid's own navigation and serve.
            loose = new ItemEntity(level, 24.5, 80.1, 14.5, item("hane"), 0, 0, 0);
            check(level.addFreshEntity(loose), "fair ball");
            previousPosition = east.position();
        } else if (n > 40 && n <= 110) {
            var delta = east.position().subtract(previousPosition);
            previousPosition = east.position();
            maxStep = Math.max(maxStep, delta.horizontalDistance());
            if (count(east) > 0) recovered = true;
            served |= level.getEntitiesOfClass(HaneEntity.class, ARENA).stream().anyMatch(b -> east.getUUID().equals(b.lastHitter()));
            if (n == 110) {
                check(maxStep <= SPRINT + 1e-7 && maxStep > 0.27, "AI cap " + maxStep);
                check(recovered && served, "fair recovery or serve");
                check(east.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue() == 0.65, "changed attribute");
                east.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                tryMotion(new Vec3(-0.6, 0, 0), 0.6);
                owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
        } else if (n == 130) {
            check(!east.getGameManager().isOnCourt(), "did not leave");
            tryMotion(new Vec3(-0.6, 0, 0), 0.6);
            System.out.println("TLM_PROBE fair default=on cap=" + maxStep + " blocksPerSecond=" + maxStep * 20
                    + " slow/diagonal/Y/toggle/leave/attribute/pickup/serve OK");
            east.discard();
            level.getEntitiesOfClass(HaneEntity.class, ARENA).forEach(HaneEntity::discard);
            level.getEntitiesOfClass(ItemEntity.class, ARENA).forEach(ItemEntity::discard);
            owner.snapTo(20.5, 80, 8.5, -90, 0);
            east = player(level, 24);
            east.setTame(true, false);
            east.setOwner(owner);
            east.setPickup(false);
            east.getSchedulePos().changeHomeMode(east, false);
        } else if (n == 160) {
            check(HanetsukiGame.ready(east) && !HanetsukiGame.onCourt(east), "waiting alone");
            tryMotion(new Vec3(0.6, 0, 0), 0.6);
            east.snapTo(24.5, 80, 8.5, 0, 0);
            loose = new ItemEntity(level, 24.5, 80.1, 14.5, item("hane"), 0, 0, 0);
            loose.setThrower(owner);
            check(level.addFreshEntity(loose), "owner toss");
            maxStep = 0;
            previousPosition = east.position();
        } else if (n > 160 && n < 220) {
            if (HanetsukiGame.onCourt(east) && loose.isAlive()) {
                maxStep = Math.max(maxStep, east.position().subtract(previousPosition).horizontalDistance());
                if (!soloChecked) {
                    tryMotion(new Vec3(0, 0, -0.6), 0.6);
                    soloChecked = true;
                }
            }
            previousPosition = east.position();
        } else if (n == 220) {
            check(soloChecked && maxStep > SPRINT && maxStep < 1 && !loose.isAlive() && count(east) == 1,
                    "solo pickup incorrectly capped or interrupted: " + maxStep);
            System.out.println("TLM_PROBE solo pickup peak=" + maxStep + " owner empty hand, no cap");
            ItemsUtil.setStackInSlot(east.getMaidInv(), 0, ItemStack.EMPTY);
            owner.setItemInHand(InteractionHand.MAIN_HAND, item("hagoita"));
            east.snapTo(27.5, 80, 8.5, 0, 0);
        } else if (n == 260) {
            check(HanetsukiGame.onCourt(east), "not playing after solo pickup");
            tryMotion(new Vec3(0.6, 0, 0), SPRINT);
            east.setTask(new TaskIdle());
            check(!HanetsukiGame.onCourt(east), "still playing after changing task");
            tryMotion(new Vec3(0.6, 0, 0), 0.6);
            east.setTask(new TaskBoardGames());
            tryMotion(new Vec3(0.6, 0, 0), 0.6);
            System.out.println("TLM_PROBE fair racket removal and task change release speed immediately");
        }
    }

    private void tryMotion(Vec3 motion, double expected) {
        Vec3 base = east.position();
        east.snapTo(24.5, 81, 8.5, 0, 0);
        var start = east.position();
        east.setDeltaMovement(motion);
        east.handleRelativeFrictionAndCalculateMovement(Vec3.ZERO, 0.6f);
        var delta = east.position().subtract(start);
        check(Math.abs(delta.horizontalDistance() - expected) < 1e-7 && Math.abs(delta.y - motion.y) < 1e-7
                && Math.abs(motion.x * delta.z - motion.z * delta.x) < 1e-7
                && motion.x * delta.x + motion.z * delta.z > 0, "wrong court velocity " + delta + " for " + motion);
        east.snapTo(base.x, base.y, base.z, 0, 0);
        east.setDeltaMovement(Vec3.ZERO);
    }

    private void advanceTrial() {
        trial++;
        elapsed = 0;
    }

    private void rally() {
        if (!east.getUUID().equals(serve.lastHitter())) return;
        returns = shots + 1;
        var relative = serve.position().subtract(owner.getEyePosition());
        if (serve.getDeltaMovement().y > 0 || relative.y > 1.15 || relative.length() > 3.75) return;
        var aim = east.position().subtract(owner.position());
        owner.setYRot((float) Math.toDegrees(Math.atan2(-aim.x, aim.z)) + (shots % 2 == 0 ? 8 : -8));
        owner.setXRot((float) -Math.toDegrees(Math.atan2(relative.y, relative.horizontalDistance())));
        HagoitaItem.swing(owner);
        if (owner.getUUID().equals(serve.lastHitter())) shots++;
    }

    private boolean maidStable() {
        return drift < 0.25 && distraction.isAlive();
    }

    private static ItemStack item(String name) {
        return BuiltInRegistries.ITEM.getValue(Identifier.parse("newyearsdelight:" + name)).getDefaultInstance();
    }

    private static EntityMaid player(ServerLevel level, int x) {
        var maid = new EntityMaid(level);
        maid.snapTo(x + 0.5, 80, 8.5, 0, 0);
        maid.setInvulnerable(true);
        maid.setOwnerReference(EntityReference.of(new UUID(0, 1042)));
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setHomeTo(maid.blockPosition(), 10);
        maid.setTask(new TaskBoardGames());
        maid.setItemInHand(InteractionHand.MAIN_HAND, item("hagoita"));
        check(level.addFreshEntity(maid), "spawn");
        maid.getRandom().setSeed(220 + x);
        return maid;
    }

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }

    private static int count(EntityMaid maid) {
        return ItemsUtil.getStack(maid.getAvailableInv(false), HanetsukiGame::isHane).getCount();
    }

    private void track(ServerLevel level) {
        var balls = level.getEntitiesOfClass(HaneEntity.class, COURT);
        var drops = level.getEntitiesOfClass(ItemEntity.class, COURT, item -> HanetsukiGame.isHane(item.getItem()));
        int total = count(west) + count(east) + balls.size() + drops.stream().mapToInt(i -> i.getItem().getCount()).sum();
        check(total == 1, "ball count " + total + " at " + level.getGameTime());
        if (!balls.isEmpty()) {
            var ball = balls.getFirst();
            boolean serve = previous != ball.getId();
            if (serve) {
                previous = ball.getId();
                previousRally = 0;
                serves++;
                System.out.println("HANE serve " + serves + " " + ball.getDeltaMovement());
            }
            if (serve || ball.rally() > previousRally) {
                long now = level.getGameTime();
                if (west.getUUID().equals(ball.lastHitter()) && now >= westReady) {
                    westRewards++;
                    westReady = now + 1200;
                } else if (east.getUUID().equals(ball.lastHitter()) && now >= eastReady) {
                    eastRewards++;
                    eastReady = now + 1200;
                }
            }
            rallyReturns += ball.rally() - previousRally;
            previousRally = ball.rally();
            hits = Math.max(hits, ball.rally());
        } else if (!drops.isEmpty()) {
            var drop = drops.getFirst();
            if (loser == null) {
                boolean eastBlocked = HanetsukiGame.reservedForOther(drop, east);
                boolean westBlocked = HanetsukiGame.reservedForOther(drop, west);
                check(eastBlocked != westBlocked, "missing exclusive pickup");
                loser = eastBlocked ? west : east;
                System.out.println("HANE pickup " + loser.position() + " -> " + drop.position());
            }
        } else if (loser != null) {
            check(count(loser) == 1, "wrong player picked up");
            saved++;
            loser = null;
        }
        check(west.getFavorability() == westRewards && east.getFavorability() == eastRewards,
                "play cooldown mismatch at " + level.getGameTime() + " expected " + westRewards + "+" + eastRewards
                        + " observed " + west.getFavorability() + "+" + east.getFavorability());
    }
}
