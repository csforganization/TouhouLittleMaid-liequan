package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskDanmakuAttack;
import com.github.tartaricacid.touhoulittlemaid.init.InitAttribute;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** Compiles unchanged against the old mod and Liequan. Each run has one shooter and no baubles. */
public class MaidVolleyProbe implements DedicatedServerModInitializer {
    final Set<EntityDanmaku> bullets = new HashSet<>();
    final List<LivingEntity> mobs = new ArrayList<>();
    protected final TreeMap<Integer, Integer> salvos = new TreeMap<>();
    EntityMaid maid;
    private FakePlayer owner;
    protected int time, peak, launched, round;

    @Override
    public void onInitializeServer() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (maid != null && entity instanceof EntityDanmaku shot && shot.getOwner() == maid) {
                bullets.add(shot);
                launched++;
                salvos.merge(time, 1, Integer::sum);
                peak = Math.max(peak, bullets.size());
            }
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            if (entity instanceof EntityDanmaku shot) bullets.remove(shot);
        });
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (maid != null && maid.level() == level) time++;
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String mode : List.of("matrix", "one", "two", "six", "quick", "report")) {
                dispatcher.register(Commands.literal("tlm_volley_" + mode).requires(s -> s.getEntity() == null)
                        .executes(ctx -> {
                            ServerLevel level = ctx.getSource().getLevel();
                            try {
                                if (mode.equals("report")) {
                                    System.out.println("TLM_METRIC volley shots=" + salvos + " livePeak=" + peak);
                                    System.out.println("TLM_PROBE report wear=" + maid.getMainHandItem().getDamageValue()
                                            + " entries=" + salvos.size() + " peak=" + peak + " total=" + launched
                                            + " ticks=" + time + " active=" + maid.isAlive());
                                    clear();
                                } else {
                                    start(level);
                                    if (mode.equals("matrix")) {
                                        matrix(level);
                                        clear();
                                    } else {
                                        int size = mode.equals("six") ? 6 : mode.equals("two") ? 2 : 1;
                                        if (mode.equals("quick")) enchant(level, true);
                                        for (int i = 0; i < size; i++) enemy(level, 12, i - size / 2, false);
                                    }
                                    System.out.println("TLM_PROBE ready " + mode);
                                }
                                return 1;
                            } catch (RuntimeException | AssertionError failure) {
                                failure.printStackTrace();
                                System.out.println("TLM_PROBE FAIL " + mode + " " + failure);
                                return 0;
                            }
                        }));
            }
        });
    }

    void start(ServerLevel level) {
        check(maid == null, "unexpected previous shooter");
        round++;
        owner = FakePlayer.get(level, new GameProfile(new UUID(0, 312901 + round), "Volley" + round));
        owner.snapTo(4.5, 80, 16.5, -90, 0);
        level.addNewPlayer(owner);
        maid = new EntityMaid(level);
        maid.snapTo(8.5, 80, 16.5, -90, 0);
        maid.setTame(true, false);
        maid.setOwner(owner);
        maid.setSchedule(MaidSchedule.ALL);
        maid.setHomeModeEnable(true);
        maid.getSchedulePos().setWorkPos(maid.blockPosition());
        maid.getSchedulePos().setConfigured(true);
        maid.setHomeTo(maid.blockPosition(), 16);
        maid.setPickup(false);
        equip(false);
        maid.setTask(new TaskDanmakuAttack());
        maid.refreshBrain(level);
        maid.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        check(level.addFreshEntity(maid), "spawn");
        maid.getRandom().setSeed(312901);
        check(maid.getTask() instanceof TaskDanmakuAttack, "task");
        check(maid.getAttributeValue(InitAttribute.MAID_SHOOT_COOLDOWN) == 2, "cooldown");
    }

    void equip(boolean sanae) {
        var weapon = (sanae ? InitItems.SANAE_GOHEI : InitItems.HAKUREI_GOHEI).getDefaultInstance();
        check(!weapon.isEnchanted(), "enchanted out of box");
        maid.setItemSlot(EquipmentSlot.MAINHAND, weapon);
    }

    void enchant(ServerLevel level, boolean quick) {
        var key = quick ? Enchantments.QUICK_CHARGE : Enchantments.MULTISHOT;
        maid.getMainHandItem().enchant(EnchantmentKeys.getEnchantmentHolder(level.registryAccess(), key), 1);
    }

    void enemy(ServerLevel level, double dx, double dz, boolean other) {
        var mob = (other ? EntityTypes.SPIDER : EntityTypes.CREEPER).create(level, EntitySpawnReason.COMMAND);
        mob.setNoAi(true);
        mob.setPersistenceRequired();
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(512);
        mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        mob.setHealth(512);
        mob.snapTo(8.5 + dx, 80, 16.5 + dz, 90, 0);
        check(level.addFreshEntity(mob), "target");
        mobs.add(mob);
    }

    private void matrix(ServerLevel level) {
        maid.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(5);
        for (int i = 0; i < 9; i++) enemy(level, 12, i, false);
        for (boolean sanae : List.of(false, true)) {
            for (boolean multi : List.of(false, true)) {
                for (int n : new int[]{1, 2, 5, 6, 9}) {
                    equip(sanae);
                    if (multi) enchant(level, false);
                    fire(mobs.subList(0, n), n == 1 ? (multi ? 3 : 1) : n <= 5 ? 8 : 32);
                }
            }
        }
        equip(false);
        LivingEntity first = mobs.getFirst();
        enemy(level, 9, -2, true);
        fire(List.of(first, mobs.getLast()), 1);
        enemy(level, 9, -4, false);
        mobs.getLast().setCustomName(Component.literal("MaidNoAttack_ignored"));
        fire(List.of(first, mobs.getLast()), 1);
        enemy(level, 68, -1, false);
        fire(List.of(first, mobs.getLast()), 1);
        enemy(level, 48, -1, false);
        fire(List.of(first, mobs.getLast()), 8);
        enemy(level, 0, -10, false);
        var wall = new BlockPos(8, 81, 11);
        level.setBlock(wall, Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(wall.below(), Blocks.STONE.defaultBlockState(), 2);
        maid.getSensing().tick();
        fire(List.of(first, mobs.getLast()), 1);
        level.setBlock(wall, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(wall.below(), Blocks.AIR.defaultBlockState(), 2);
        maid.getSensing().tick();
        fire(List.of(first, mobs.getLast()), 8);
        System.out.println("TLM_METRIC volley both gohei, targets=1/2/5/6/9 plain=1/8/8/32/32 multi=3/8/8/32/32"
                + " base=5 power=1 damage=10/11/12.5 mixed=1 protected=1 far68=1 far48=8 blocked=1 cleared=8");
    }

    private void fire(List<LivingEntity> visible, int expected) {
        maid.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.copyOf(visible));
        int wear = maid.getMainHandItem().getDamageValue();
        maid.performRangedAttack(visible.getFirst(), 1);
        check(bullets.size() == expected, "targets=" + visible.size() + " expected=" + expected
                + " bullets=" + bullets.size() + " target=" + visible.getLast().position());
        check(maid.getMainHandItem().getDamageValue() == wear + 1, "wear");
        float damage = expected == 1 ? 10 : expected == 32 ? 12.5f : 11;
        for (var shot : bullets) check(Math.abs(shot.getDamage() - damage) < 0.001, "damage " + shot.getDamage());
        resetShots();
    }

    void resetShots() {
        List.copyOf(bullets).forEach(Entity::discard);
        bullets.clear();
        salvos.clear();
        time = peak = launched = 0;
    }

    void clear() {
        resetShots();
        ((ServerLevel) maid.level()).removePlayerImmediately(owner, Entity.RemovalReason.DISCARDED);
        owner = null;
        maid.discard();
        maid = null;
        mobs.forEach(Entity::discard);
        mobs.clear();
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
