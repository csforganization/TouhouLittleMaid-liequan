package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.admin.AdminSettings;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Exercise the actual admin save and server config listener without launching many clients. */
public final class PowerRosterProbe implements DedicatedServerModInitializer {
    private static final int SIZE = 256;
    private static final List<ServerPlayer> ROSTER = new ArrayList<>(SIZE);
    private static final PowerAttachment[] LAST = new PowerAttachment[SIZE];
    private static final float[] BALANCES = {0, 2, 2.5f, 3, 5, 7.75f, 0.01f, 1.125f};
    private static final ServerMetrics REDUCTION = new ServerMetrics();
    private static boolean measuring;
    private static int scans;
    private static int stage;

    public static List<ServerPlayer> players(List<ServerPlayer> actual) {
        if (ROSTER.isEmpty()) return actual;
        check(actual.isEmpty(), "unexpected connected player");
        scans++;
        check(!measuring, "recursive scan");
        measuring = true;
        REDUCTION.start();
        return ROSTER;
    }

    public static void finishScan() {
        if (measuring) {
            REDUCTION.finish("power_reduction_" + scans, 1);
            measuring = false;
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void prepare(ServerLevel level) {
        check(ROSTER.isEmpty() && level.getServer().getPlayerList().getPlayers().isEmpty(), "requires a new private server");
        check(ServerConfig.playerPowerLimit() == 5 && ServerConfig.CHEF_HAT_LIMIT.get() == 3, "wrong defaults");
        for (int index = 0; index < SIZE; index++) {
            ServerPlayer player = FakePlayer.get(level, new GameProfile(new UUID(176, index + 1), "CapUser" + index));
            int group = index % BALANCES.length;
            if (group == 5) PowerAttachment.setMaximum(player, 8);
            if (group == 7) PowerAttachment.setMaximum(player, 1.25f);
            LAST[index] = new PowerAttachment(BALANCES[group]);
            ((AttachmentTarget) player).setAttached(PowerAttachment.TYPE, LAST[index]);
            ROSTER.add(player);
        }
    }

    private static void save(String key, double from, double to) throws ReflectiveOperationException {
        var method = AdminSettings.class.getDeclaredMethod("save", Map.class, Map.class);
        method.setAccessible(true);
        check((boolean) method.invoke(null, Map.of(key, from), Map.of(key, to)), "save " + key);
    }

    private static void verify(float limit, int expectedScans, int expectedWrites) {
        check(!measuring && scans == expectedScans, "limit listener roster lookups " + scans + " expected " + expectedScans);
        check(ServerConfig.playerPowerLimit() == limit && ROSTER.size() == SIZE, "limits or players");
        int writes = 0;
        for (int index = 0; index < SIZE; index++) {
            var player = ROSTER.get(index);
            int group = index % BALANCES.length;
            float cap = group == 5 ? 8 : group == 7 ? 1.25f : limit;
            var after = ((AttachmentTarget) player).getAttached(PowerAttachment.TYPE);
            check(PowerAttachment.maximum(player) == cap && after != null, "cap or missing attachment " + index);
            float expected = group == 5 || group == 7 ? BALANCES[group] :
                    Math.min(BALANCES[group], stage >= 4 ? 0.01f : stage >= 1 ? 2.5f : 5f);
            check(after.get() == expected, "balance " + index + " = " + after.get());
            if (after != LAST[index]) writes++;
            LAST[index] = after;
        }
        check(writes == expectedWrites, "unexpected replacements " + writes);
        System.out.println("TLM_METRIC roster stage=" + stage + " cap=" + limit + " scans=" + scans + " replacements=" + writes);
    }

    private static void execute(ServerLevel level, int step) throws ReflectiveOperationException {
        check(level.getServer().isSameThread() && stage == step, "unexpected stage " + step);
        switch (stage) {
            case 0 -> prepare(level);
            case 1 -> save("power_limit", 5, 2.5);
            case 2 -> save("hats", 3, 4);
            case 3 -> save("power_limit", 2.5, 8);
            case 4 -> save("power_limit", 8, 0.01);
            case 5 -> save("power_limit", 0.01, 5);
            case 6 -> save("hats", 4, 3);
            case 7 -> {}
            default -> throw new AssertionError("stage");
        }
        int lookups = stage >= 4 ? 2 : stage >= 1 ? 1 : 0;
        int changes = stage == 1 ? 64 : stage == 4 ? 128 : 0;
        float cap = switch (stage) {
            case 1, 2 -> 2.5f;
            case 3 -> 8;
            case 4 -> 0.01f;
            default -> 5;
        };
        verify(cap, lookups, changes);
        if (stage == 7) ROSTER.clear();
        stage++;
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (int index = 0; index <= 7; ++index) {
                int step = index;
                dispatcher.register(Commands.literal("tlm_roster_" + index).requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        execute(ctx.getSource().getLevel(), step);
                        System.out.println("TLM_PROBE PASS power roster " + step);
                        return 1;
                    } catch (Throwable failure) {
                        failure.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + failure);
                        return 0;
                    }
                }));
            }
        });
    }
}
