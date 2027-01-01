package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.mojang.authlib.GameProfile;
import io.github.hiroaaaa.ballsports.compat.maid.MaidBallSportsTask;
import io.github.hiroaaaa.ballsports.core.registry.ModBlocks;
import io.github.hiroaaaa.ballsports.xiangqi.world.XiangqiTableBlockEntity;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Real sports table and reward bridge. Check red's first move and a second move inside the cooldown. */
public final class SportsChessProbe implements DedicatedServerModInitializer {
    private static final BlockPos TABLE = new BlockPos(8, 80, 8);
    private final List<Integer> drops = new ArrayList<>();
    private XiangqiTableBlockEntity table;
    private EntityMaid red;
    private ServerPlayer owner;
    private int ticks;
    private boolean finished;
    private Throwable failure;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_sports_chess").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        if (red == null) setup(ctx.getSource().getLevel());
                        else if (failure != null) throw failure;
                        else check(finished, "unfinished game after " + ticks + " ticks");
                        System.out.println("TLM_PROBE PASS sports chess " + (finished ? "moves" : "seated"));
                    } catch (Throwable problem) {
                        problem.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + problem);
                    }
                    return 1;
                })));
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (red != null && !finished && entity instanceof EntityPowerPoint point) drops.add(point.getValue());
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (red == null || finished || failure != null) return;
            try {
                tick(server.overworld());
            } catch (Throwable problem) {
                failure = problem;
            }
        });
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private void setup(ServerLevel level) {
        ServerConfig.ACTIVITY_POWER_CHANCE.set(100);
        ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
        owner = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "ChessOwner"));
        owner.snapTo(6.5, 80, 8.5, 0, 0);
        check(level.setBlockAndUpdate(TABLE, ModBlocks.XIANGQI_TABLE.defaultBlockState()), "place board");
        table = (XiangqiTableBlockEntity) level.getBlockEntity(TABLE);
        red = new EntityMaid(level);
        red.snapTo(8.5, 80, 8.5, 0, 0);
        red.tame(owner);
        red.setSchedule(MaidSchedule.ALL);
        red.setTask(TaskManager.findTask(MaidBallSportsTask.UID).orElseThrow());
        red.setNoAi(true);
        red.setPickup(false);
        red.setFavorability(0);
        check(level.addFreshEntity(red), "add red");
        check(table.bindMaid(0, red.getUUID(), "Red", owner.getUUID()) && red.isPassenger(), "seat red");
        rewards(0);
    }

    private void rewards(int expected) {
        check(red.getFavorability() == expected && drops.size() == expected && drops.stream().allMatch(p -> p >= 4 && p <= 6),
                "tick=" + ticks + " expected=" + expected + " favor=" + red.getFavorability() + " drops=" + drops);
    }

    private void tick(ServerLevel level) throws ReflectiveOperationException {
        ticks++;
        if (ticks <= 25) {
            rewards(0);
            if (ticks == 25) {
                start();
                var clock = table.getClass().getDeclaredField("turnDeadlineTick");
                clock.setAccessible(true);
                clock.setLong(table, level.getGameTime() + 1);
            }
        } else if (ticks == 26) {
            check(!table.playing() && table.board().endReason().name().equals("TIMEOUT")
                    && table.board().getPlyCount() == 0, "timeout without a move");
            rewards(0);
            System.out.println("TLM_SPORTS xiangqi seated, idle and timeout: 0 favor, 0 drops");
            start();
        } else {
            int plies = table.board().getPlyCount();
            check(ticks - 26 < 1200, "second move not covered by default cooldown");
            rewards(plies == 0 ? 0 : 1);
            if (plies >= 4) {
                finished = true;
                System.out.println("TLM_SPORTS xiangqi plies=" + plies + " ticks=" + ticks
                        + " favor=" + red.getFavorability() + " drops=" + drops);
            }
        }
    }

    private void start() throws ReflectiveOperationException {
        var start = table.getClass().getDeclaredMethod("tryStartMatch", ServerPlayer.class);
        start.setAccessible(true);
        start.invoke(table, owner);
        check(table.playing() && table.isMaidSeat(table.board().turn().id), "red starts");
        rewards(0);
    }
}
