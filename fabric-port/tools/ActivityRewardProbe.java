package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.block.BlockJoy;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidExtinguishingTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFarmMoveTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidFarmPlantTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidLiquidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityExtinguishingAgent;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.PickType;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitBrains;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Disposable dedicated server. Do not save the forced odds to disk. */
public final class ActivityRewardProbe implements DedicatedServerModInitializer {
    private static final AABB AREA = new AABB(0, 75, 0, 16, 89, 16);
    private static final int DEFAULT_TICKS = 60 * 20;
    private static final UUID OWNER = new UUID(1, 902);

    @Override
    public void onInitializeServer() {
        for (String action : List.of("start", "restart")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                    Commands.literal("tlm_activity_" + action).requires(s -> s.getEntity() == null).executes(ctx -> {
                        try {
                            var level = ctx.getSource().getLevel();
                            check(ServerConfig.ACTIVITY_POWER_CHANCE.get() == 10 && ServerConfig.ACTIVITY_FAVOR_CHANCE.get() == 10
                                    && ServerConfig.ACTIVITY_INTERVAL.get() * 20 == DEFAULT_TICKS
                                    && ServerConfig.ACTIVITY_POWER_MIN.get() == 0.04 && ServerConfig.ACTIVITY_POWER_MAX.get() == 0.06
                                    && ServerConfig.ACTIVITY_FAVOR_MIN.get() == 1 && ServerConfig.ACTIVITY_FAVOR_MAX.get() == 1,
                                    "defaults");
                            if (action.equals("start")) {
                                defaultOdds(level);
                                activityRates(level);
                            }
                            ServerConfig.ACTIVITY_POWER_CHANCE.set(100);
                            ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
                            ServerConfig.ACTIVITY_POWER_MAX.set(0.08);
                            ServerConfig.ACTIVITY_POWER_MIN.set(0.08);
                            ServerConfig.ACTIVITY_FAVOR_MIN.set(2);
                            ServerConfig.ACTIVITY_FAVOR_MAX.set(2);
                            if (action.equals("start")) start(level);
                            else restart(level);
                            System.out.println("TLM_PROBE PASS activity " + action);
                        } catch (Throwable problem) {
                            problem.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + problem);
                        }
                        return 1;
                    })));
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }

    private static EntityMaid maid(ServerLevel level, int x) {
        var maid = new EntityMaid(level);
        maid.setNoAi(true);
        maid.snapTo(x + 0.5, 80, 8.5, 0, 0);
        maid.setTame(true, false);
        maid.setOwnerReference(EntityReference.of(OWNER));
        maid.setPickup(false);
        maid.setExperience(0);
        maid.setFavorability(0);
        return maid;
    }

    private static List<EntityPowerPoint> drops(ServerLevel level) {
        return level.getEntitiesOfClass(EntityPowerPoint.class, AREA, EntityPowerPoint::isAlive);
    }

    private static EntityPowerPoint drop(ServerLevel level, EntityMaid maid) {
        var drops = drops(level);
        check(drops.size() == 1, "expected one P, got " + drops.size());
        var p = drops.getFirst();
        check(p.getValue() == 8 && p.getX() == maid.getX() && p.getZ() == maid.getZ()
                && p.getY() == maid.getY(0.5), "P amount or position");
        return p;
    }

    private static void ticks(ServerLevel level, EntityMaid maid, int ticks) {
        for (int i = 0; i < ticks; i++) level.tickNonPassenger(maid);
    }

    private static void defaultOdds(ServerLevel level) {
        var maid = maid(level, 7);
        check(level.addFreshEntity(maid), "spawn for default odds");
        int power = 0, favor = 0, both = 0, total = 0, misses = 0;
        int[] amounts = new int[3];
        for (int i = 0; i < 4800; ++i) {
            maid.setFavorability(0);
            if ((i & 1) == 0) MaidActivityRewards.onWork(maid);
            else MaidActivityRewards.onPlay(maid);
            var points = drops(level);
            check(points.size() <= 1 && maid.getFavorability() >= 0 && maid.getFavorability() <= 1, "extra reward");
            favor += maid.getFavorability();
            if (!points.isEmpty()) {
                power++;
                both += maid.getFavorability();
                var point = points.getFirst();
                check(point.getValue() >= 4 && point.getValue() <= 6, "default P range");
                amounts[point.getValue() - 4]++;
                total += point.getValue();
                maid.pickupPowerPoint(point);
                check(!point.isAlive() && maid.getExperience() == power, "default drop did not yield 1 XP");
            } else if (maid.getFavorability() == 0) misses++;
            check(!maid.getFavorabilityManager().canAdd("ActivityReward"), "miss did not start cooldown");
            // Fast-forward only the cooldown for this statistical sample. Real actions below use entity ticks.
            for (int tick = 0; tick < DEFAULT_TICKS; tick++) maid.getFavorabilityManager().tick();
            check(maid.getFavorabilityManager().canAdd("ActivityReward"), "default cooldown longer than 1200 ticks");
        }
        System.out.println("TLM_ACTIVITY default trials=4800 drops=" + power + " favor=" + favor + " both=" + both
                + " misses with cooldown=" + misses + " counts4to6=" + Arrays.toString(amounts)
                + " totalP=" + total / 100.0 + " pickedUpXP=" + maid.getExperience());
        // Broad tolerances distinguish a disabled, unconditional or coupled draw without depending on one seed.
        check(power > 340 && power < 630 && favor > 340 && favor < 630 && both > 5 && both < 110
                && misses == 4800 - power - favor + both && Arrays.stream(amounts).allMatch(n -> n > 70 && n < 260),
                "default activity draws");
        maid.discard();
    }

    private static void activityRates(ServerLevel level) {
        // Count eligible actions without random variation. Only the two probabilities are overridden here.
        ServerConfig.ACTIVITY_POWER_CHANCE.set(0);
        ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
        var team = new EntityMaid[10];
        for (int i = 0; i < team.length; i++) {
            team[i] = maid(level, i + 2);
            check(level.addFreshEntity(team[i]), "spawn for one-hour test");
        }
        for (int second = 0; second < 3600; second++) {
            for (int i = 0; i < team.length; i++) {
                var member = team[i];
                if (i < 8) {
                    MaidActivityRewards.onWork(member);
                    MaidActivityRewards.onPlay(member);
                } else if (i == 8 && second % 300 == 0) {
                    MaidActivityRewards.onPlay(member);
                }
                for (int tick = 0; tick < 20; tick++) member.getFavorabilityManager().tick();
            }
        }
        for (int i = 0; i < team.length; i++) {
            check(team[i].getFavorability() == (i < 8 ? 60 : i == 8 ? 12 : 0), "one-hour count for maid " + i);
            team[i].discard();
        }
        check(drops(level).isEmpty(), "P disabled");
        System.out.println("TLM_ACTIVITY one hour: work + play every second 8 x 60 rolls, play every 5 min 12, idle 0");
    }

    private static int remaining(ServerLevel level, EntityMaid maid) {
        var saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        maid.getFavorabilityManager().save(saved);
        return saved.buildResult().getCompoundOrEmpty("FavorabilityManagerCounter").getIntOr("ActivityReward", 0);
    }

    private static void start(ServerLevel level) {
        var a = maid(level, 4);
        MaidActivityRewards.onWork(a);
        a.setTame(false, false);
        check(level.addFreshEntity(a), "spawn");
        MaidActivityRewards.onPlay(a);
        a.setTame(true, false);
        a.setOwnerReference(null);
        MaidActivityRewards.onWork(a);
        a.setOwnerReference(EntityReference.of(OWNER));
        ServerConfig.ACTIVITY_WORK_ENABLED.set(false);
        MaidActivityRewards.onWork(a);
        ServerConfig.ACTIVITY_PLAY_ENABLED.set(false);
        MaidActivityRewards.onPlay(a);
        check(a.getFavorability() == 0 && drops(level).isEmpty(), "invalid actions");
        ServerConfig.ACTIVITY_WORK_ENABLED.set(true);
        ServerConfig.ACTIVITY_FAVOR_CHANCE.set(0);
        ServerConfig.ACTIVITY_POWER_CHANCE.set(0);
        MaidActivityRewards.onWork(a);
        check(remaining(level, a) == 0, "invalid or disabled actions consumed a roll");
        ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
        ServerConfig.ACTIVITY_POWER_CHANCE.set(100);
        a.setFavorability(63);
        MaidActivityRewards.onWork(a);
        check(a.getFavorability() == 65 && a.getMaxHealth() == 30 && a.getExperience() == 0, "level and XP");
        var p = drop(level, a);
        ServerConfig.ACTIVITY_PLAY_ENABLED.set(true);
        MaidActivityRewards.onWork(a);
        MaidActivityRewards.onPlay(a);
        check(a.getFavorability() == 65 && drop(level, a) == p && remaining(level, a) == DEFAULT_TICKS, "same-tick work and play");
        var b = maid(level, 11);
        check(level.addFreshEntity(b), "second maid");
        ServerConfig.ACTIVITY_POWER_CHANCE.set(0);
        MaidActivityRewards.onPlay(b);
        check(b.getFavorability() == 2 && drops(level).size() == 1, "independent maids or chance");
        b.discard();
        ServerConfig.ACTIVITY_POWER_CHANCE.set(100);
        MaidActivityRewards.onWork(b);
        check(drops(level).size() == 1, "discarded maid");
        var sword = new ItemStack(Items.IRON_SWORD);
        sword.enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), Enchantments.MENDING), 1);
        sword.setDamageValue(6);
        a.setItemSlot(EquipmentSlot.MAINHAND, sword);
        ticks(level, a, 5);
        check(p.isAlive() && !a.canPickup(p), "pickup disabled");
        a.setPickup(true);
        a.setPickupType(PickType.ONLY_ITEM);
        ticks(level, a, 5);
        check(p.isAlive() && !a.canPickup(p), "item-only pickup");
        a.setPickupType(PickType.ONLY_XP);
        ticks(level, a, 9);
        check(!p.isAlive() && sword.getDamageValue() == 2 && a.getExperience() == 0, "P pickup and mending");
        check(drops(level).isEmpty() && a.getFavorability() == 65, "pickup triggered reward");
        a.setPickup(false);
        a.setTask(new TaskAttack());
        ticks(level, a, DEFAULT_TICKS - 20);
        MaidActivityRewards.onPlay(a);
        check(a.getFavorability() == 65 && drops(level).isEmpty() && remaining(level, a) == 1, "early roll or extended cooldown");
        ticks(level, a, 1);
        check(a.getFavorability() == 65 && drops(level).isEmpty() && remaining(level, a) == 0, "automatic reward at expiry");
        ServerConfig.ACTIVITY_INTERVAL.set(1);
        MaidActivityRewards.onPlay(a);
        check(a.getFavorability() == 67 && remaining(level, a) == 20, "first action at expiry");
        drop(level, a).discard();
        ticks(level, a, 20);
        ServerConfig.ACTIVITY_FAVOR_CHANCE.set(0);
        MaidActivityRewards.onPlay(a);
        check(a.getFavorability() == 67, "zero favor chance");
        drop(level, a).discard();
        ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
        ticks(level, a, 20);
        a.setFavorability(383);
        MaidActivityRewards.onWork(a);
        drop(level, a).discard();
        ticks(level, a, 20);
        MaidActivityRewards.onPlay(a);
        check(a.getFavorability() == 384, "favor cap");
        drop(level, a).discard();
        a.discard();
        System.out.println("TLM_ACTIVITY shared cooldown, two maids, task switch, blocked at 1199, no timer grant at 1200,"
                + " next action accepted, custom 20 ticks, pickup and mending passed");
        playerPickup(level);
        farm(level);
        collectWater(level);
        combat(level);
        extinguish(level);
        play(level, (BlockJoy) InitBlocks.KEYBOARD, 3);
        play(level, (BlockJoy) InitBlocks.BOOKSHELF, 6);
        play(level, (BlockJoy) InitBlocks.COMPUTER, 10);
        var saved = maid(level, 12);
        saved.setTask(new TaskNormalFarm());
        check(level.addFreshEntity(saved), "spawn persistent maid");
        ServerConfig.ACTIVITY_INTERVAL.set(3600);
        MaidActivityRewards.onWork(saved);
        drop(level, saved).discard();
        check(remaining(level, saved) == 72000, "max interval not saved");
    }

    private static void playerPickup(ServerLevel level) {
        var maid = maid(level, 5);
        check(level.addFreshEntity(maid), "spawn for player pickup");
        var player = FakePlayer.get(level, new GameProfile(OWNER, "PowerCollector"));
        player.snapTo(maid.position(), 0, 0);
        var target = (AttachmentTarget) player;
        target.setAttached(PowerAttachment.TYPE, new PowerAttachment(0));
        int xp = player.totalExperience;
        MaidActivityRewards.onWork(maid);
        var p = drop(level, maid);
        check(target.getAttachedOrCreate(PowerAttachment.TYPE).get() == 0, "direct credit before pickup");
        player.takeXpDelay = 1;
        p.playerTouch(player);
        check(p.isAlive() && target.getAttachedOrCreate(PowerAttachment.TYPE).get() == 0, "ignored pickup delay");
        player.takeXpDelay = 0;
        p.playerTouch(player);
        check(!p.isAlive() && target.getAttachedOrCreate(PowerAttachment.TYPE).get() == 0.08f
                && player.totalExperience == xp, "player P pickup");
        float limit = PowerAttachment.maximum(player);
        target.setAttached(PowerAttachment.TYPE, new PowerAttachment(limit));
        ticks(level, maid, 20);
        MaidActivityRewards.onPlay(maid);
        p = drop(level, maid);
        check(player.totalExperience == xp, "direct overflow credit before pickup");
        player.takeXpDelay = 0;
        p.playerTouch(player);
        check(!p.isAlive() && target.getAttachedOrCreate(PowerAttachment.TYPE).get() == limit
                && player.totalExperience - xp == 2 && maid.getExperience() == 0, "player overflow");
        maid.discard();
        System.out.println("TLM_ACTIVITY player pickup delay, +0.08 P, full P -> +2 XP passed");
    }

    private static void farm(ServerLevel level) {
        var maid = maid(level, 7);
        var farm = new TaskNormalFarm();
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(farm);
        check(level.addFreshEntity(maid), "spawn farmer");
        var pos = maid.blockPosition().east();
        level.setBlockAndUpdate(pos.below(), Blocks.FARMLAND.defaultBlockState());
        var wheat = ((CropBlock) Blocks.WHEAT).getStateForAge(7);
        level.setBlockAndUpdate(pos, wheat);
        class Select extends MaidFarmMoveTask {
            Select() { super(farm, 0.6f); }
            void select() { start(level, maid, level.getGameTime()); }
        }
        new Select().select();
        check(maid.getBrain().getMemory(InitBrains.TARGET_POS).isPresent(), "no crop selected");
        check(maid.getFavorability() == 0 && drops(level).isEmpty(), "reward while choosing task");
        check(new MaidFarmPlantTask(farm).tryStart(level, maid, level.getGameTime()), "harvest start");
        check(level.getBlockState(pos) != wheat && maid.getFavorability() == 2, "harvest");
        drop(level, maid).discard();
        maid.discard();
        System.out.println("TLM_ACTIVITY harvest passed");
    }

    private static void collectWater(ServerLevel level) {
        var maid = maid(level, 2);
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(new TaskCollectLiquid());
        check(level.addFreshEntity(maid), "spawn collector");
        var pos = maid.blockPosition().east();
        level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState());
        check(!MaidLiquidTask.collect(level, maid, pos) && level.getFluidState(pos).isSource(), "missing bucket");
        maid.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BUCKET));
        level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 3));
        check(!MaidLiquidTask.collect(level, maid, pos) && maid.getMainHandItem().is(Items.BUCKET), "flowing water");
        check(maid.getFavorability() == 0 && drops(level).isEmpty(), "reward on failed draw");
        for (int n = 1; n <= 4; n++) {
            maid.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BUCKET));
            level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState());
            if (n > 1) {
                check(!MaidLiquidTask.collect(level, maid, pos) && level.getFluidState(pos).isSource()
                        && drops(level).isEmpty() && maid.getFavorability() == 2, "busy hand rewarded");
                ticks(level, maid, n == 4 ? 10 : 5); // Successful draws at t=0, 5, 10 and 20.
            }
            check(MaidLiquidTask.collect(level, maid, pos) && level.getFluidState(pos).isEmpty(), "draw from source " + n);
            int expected = n == 4 ? 4 : 2;
            check(maid.getFavorability() == expected, "bucket reward " + n);
            if (n == 1 || n == 4) drop(level, maid).discard();
            check(!MaidLiquidTask.collect(level, maid, pos) && drops(level).isEmpty()
                    && maid.getFavorability() == expected, "empty source rewarded");
        }
        maid.discard();
        System.out.println("TLM_ACTIVITY water at ticks 0/5/10/20: favor 2/2/2/4, P drops 1/0/0/1, failed draws ignored");
    }

    private static void combat(ServerLevel level) {
        var maid = maid(level, 6);
        check(level.addFreshEntity(maid), "spawn fighter");
        for (int i = 0; i < 2; i++) {
            if (i == 1) maid.setTask(new TaskAttack());
            var enemy = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
            enemy.setPos(maid.getX() + 1, maid.getY(), maid.getZ());
            check(level.addFreshEntity(enemy), "spawn enemy");
            var hit = level.damageSources().mobAttack(maid);
            check(enemy.hurtServer(level, hit, 1) && enemy.isAlive(), "non-fatal attack");
            check(maid.getFavorability() == 0 && drops(level).isEmpty(), "reward before kill");
            check(enemy.hurtServer(level, hit, 100) && !enemy.isAlive(), "fatal attack");
            if (i == 0) check(maid.getFavorability() == 0 && drops(level).isEmpty(), "non-combat task kill rewarded");
            enemy.discard();
        }
        check(maid.getFavorability() == 2, "combat task kill");
        drop(level, maid).discard();
        maid.discard();
        System.out.println("TLM_ACTIVITY combat kill, non-fatal hit and idle task passed");
    }

    private static void extinguish(ServerLevel level) {
        var maid = maid(level, 11);
        maid.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(InitItems.EXTINGUISHER));
        check(level.addFreshEntity(maid), "spawn extinguisher");
        // A spray from a bauble cannot count as work, even when it removes a fire.
        maid.setRemainingFireTicks(1200);
        var passive = new EntityExtinguishingAgent(level, maid.position());
        check(level.addFreshEntity(passive), "passive spray");
        for (int tick = 0; tick < 5; tick++) level.tickNonPassenger(passive);
        passive.discard();
        check(!maid.isOnFire() && maid.getFavorability() == 0 && drops(level).isEmpty(), "passive spray rewarded");
        class Spray extends MaidExtinguishingTask {
            Spray() { super(.6f); }
            void spray() { start(level, maid, level.getGameTime()); }
        }
        for (int lane = 0; lane < 3; lane++) {
            maid.setRemainingFireTicks(1200);
            new Spray().spray();
            var agents = level.getEntitiesOfClass(EntityExtinguishingAgent.class, AREA, EntityExtinguishingAgent::isAlive);
            check(agents.size() == 1, "work spray " + lane + " count " + agents.size());
            var agent = agents.getFirst();
            if (lane != 1) maid.clearFire();
            var fire = maid.blockPosition().east();
            if (lane == 2) {
                level.setBlockAndUpdate(fire.below(), Blocks.NETHERRACK.defaultBlockState());
                level.setBlockAndUpdate(fire, Blocks.FIRE.defaultBlockState());
                check(level.getBlockState(fire).is(Blocks.FIRE), "fire placement");
            }
            for (int tick = 0; tick < 4; tick++) level.tickNonPassenger(agent);
            check(maid.getFavorability() == 0 && drops(level).isEmpty(), "early spray reward");
            level.tickNonPassenger(agent);
            agent.discard();
            if (lane == 0) {
                check(maid.getFavorability() == 0 && drops(level).isEmpty(), "empty spray rewarded");
                ticks(level, maid, 5);
            } else {
                check(!maid.isOnFire() && !level.getBlockState(fire).is(Blocks.FIRE)
                        && maid.getFavorability() == 2, "extinguish " + lane);
                drop(level, maid).discard();
                ticks(level, maid, 20);
                maid.setFavorability(0);
            }
        }
        maid.discard();
        System.out.println("TLM_ACTIVITY extinguishing work, missed and passive spray passed");
    }

    private static void play(ServerLevel level, BlockJoy block, int x) {
        var maid = maid(level, x);
        check(level.addFreshEntity(maid), "spawn player at " + block);
        var pos = maid.blockPosition().east();
        var state = block.defaultBlockState();
        level.setBlockAndUpdate(pos, state);
        block.startMaidSit(maid, state, level, pos);
        check(maid.isPassenger() && maid.getFavorability() == 2, "first player at " + block);
        drop(level, maid).discard();
        var waiting = maid(level, x + 2);
        check(level.addFreshEntity(waiting), "spawn waiting player");
        block.startMaidSit(waiting, state, level, pos);
        check(!waiting.isPassenger() && waiting.getFavorability() == 0 && drops(level).isEmpty(), "occupied " + block);
        waiting.discard();
        maid.discard();
        System.out.println("TLM_ACTIVITY free and occupied " + block + " passed");
    }

    private static void restart(ServerLevel level) {
        var list = level.getEntitiesOfClass(EntityMaid.class, AREA);
        check(list.size() == 1, "lost maid");
        var maid = list.getFirst();
        check(maid.isTame() && maid.getFavorability() == 2 && drops(level).isEmpty(), "reward while idle or on restart");
        int pending = remaining(level, maid);
        check(pending > 68000 && pending <= 70800, "cooldown not retained across restart: " + pending);
        check(!maid.getFavorabilityManager().canAdd("WorkMeal"), "unrelated cooldown lost");
        MaidActivityRewards.onPlay(maid);
        check(maid.getFavorability() == 2 && drops(level).isEmpty() && remaining(level, maid) == pending,
                "restart bypassed or prolonged cooldown");
        for (int i = 0; i < pending; i++) maid.getFavorabilityManager().tick();
        ticks(level, maid, 1200);
        check(maid.getFavorability() == 2 && drops(level).isEmpty(), "idle reward after expiry");
        MaidActivityRewards.onPlay(maid);
        MaidActivityRewards.onWork(maid);
        check(maid.getFavorability() == 4 && remaining(level, maid) == DEFAULT_TICKS, "no single roll after waiting");
        drop(level, maid).discard();
        System.out.println("TLM_ACTIVITY restart cooldown=" + pending + ", WorkMeal retained, 1200 idle ticks after expiry,"
                + " one roll for play + work, no catch-up");
    }
}
