package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.WorkHandPackage;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.AABB;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The timed mode uses no mixins. The separate count mode also verifies hand messages and previews. */
public final class KitchenAudienceProbe implements DedicatedServerModInitializer {
    private static final FakePlayer[] PLAYERS = new FakePlayer[3];
    private static final int[] SENT = new int[PLAYERS.length];
    private static final int[] EQUIPMENT = new int[PLAYERS.length], PAYLOAD = new int[PLAYERS.length];
    private static final Set<Integer> EQUIPPED = new HashSet<>();
    private static boolean reference;
    private static final Set<Integer> COOKS = new HashSet<>();
    private static final Map<String, Integer> ITEMS = new HashMap<>();
    private static int bytes, previews, unexpected;
    private int ticks, tracked, visible;
    private boolean near, active;

    @Override
    public void onInitializeServer() {
        // FakePlayer requests two chunks. Keep corner stations inside its horizontal 32-block radius.
        MaidJobsLoadProbe.compactKitchen = true;
        var jobs = new MaidJobsLoadProbe();
        jobs.onInitializeServer();
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            dispatcher.register(Commands.literal("tlm_audience_reference").requires(s -> s.getEntity() == null)
                    .executes(ctx -> {
                        reference = true;
                        System.out.println("TLM_PROBE prior overlay controls");
                        return 1;
                    }));
            dispatcher.register(Commands.literal("tlm_audience_fixed").requires(s -> s.getEntity() == null)
                    .executes(ctx -> {
                        jobs.fixedOrders();
                        return 1;
                    }));
            for (var step : new String[]{"near", "far", "ready", "check", "timed"}) {
                dispatcher.register(Commands.literal("tlm_audience_" + step).requires(s -> s.getEntity() == null)
                        .executes(ctx -> {
                            if (step.equals("check") || step.equals("timed")) verify(step.equals("timed"));
                            else if (step.equals("ready")) sendChunks(ctx.getSource().getLevel());
                            else setup(ctx.getSource().getLevel(), step.equals("near"));
                            return 1;
                        }));
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!active || ++ticks != 1200) return;
            var kitchen = new AABB(0, 79, 0, 64, 83, 64);
            for (var maid : server.overworld().getEntitiesOfClass(EntityMaid.class, kitchen)) {
                var followers = PlayerLookup.tracking(maid);
                if (followers.containsAll(List.of(PLAYERS))) tracked++;
                for (var player : followers) {
                    if (player.distanceToSqr(maid) <= 48 * 48) {
                        visible++;
                        break;
                    }
                }
            }
            System.out.println("TLM_PROBE audience tracking=" + tracked + " visible=" + visible);
        });
    }

    private void setup(ServerLevel level, boolean close) {
        near = close;
        for (int i = 0; i < PLAYERS.length; i++) {
            boolean spawn = PLAYERS[i] == null;
            if (spawn) PLAYERS[i] = FakePlayer.get(level, new GameProfile(new UUID(176L, i + 1), "Watching" + i));
            var player = PLAYERS[i];
            player.setNoGravity(true);
            // Identical horizontal tracking, different 3D distance. No additional horizontal area is needed.
            player.snapTo(30.5 + i, near && i < 2 ? 80 : 145, 31.5, 0, 0);
            if (spawn) level.addNewPlayer(player);
            SENT[i] = EQUIPMENT[i] = PAYLOAD[i] = 0;
        }
        EQUIPPED.clear();
        COOKS.clear();
        ITEMS.clear();
        active = true;
        tracked = visible = ticks = previews = bytes = unexpected = 0;
        System.out.println("TLM_PROBE audience ready near=" + near);
    }

    // FakePlayer has no real client to acknowledge batches. Send the already-ready kitchen
    // chunks before spawning any workers. Actual entity tracking stays under the server's control.
    private void sendChunks(ServerLevel level) {
        var chunks = level.getChunkSource().chunkMap;
        boolean ok = true;
        for (var player : PLAYERS) {
            if (!player.getChunkTrackingView().contains(1, 1)) {
                player.setChunkTrackingView(ChunkTrackingView.of(player.chunkPosition(), 3));
            }
            var sender = player.connection.chunkSender;
            int n = 0;
            for (int batch = 0; batch <= 12; batch++) {
                n = 0;
                for (int x = 0; x < 4; x++) {
                    for (int z = 0; z < 4; z++) {
                        if (chunks.isChunkTracked(player, x, z)) n++;
                    }
                }
                if (n == 16 || batch == 12) break;
                sender.sendNextChunks(player);
                sender.onChunkBatchReceivedByClient(32);
            }
            System.out.println("TLM_METRIC audience chunks=" + n + " y=" + player.getY()
                    + " view=" + player.requestedViewDistance() + " horizontal=" + player.chunkPosition());
            ok &= n == 16;
        }
        System.out.println("TLM_PROBE audience chunks " + (ok ? "PASS" : "FAIL"));
    }

    public static void preview() {
        previews++;
    }

    /** Count main-hand broadcast calls and serialized data only in the separate untimed test.
     * This excludes tracker startup, packet IDs, compression, TCP framing and other equipment-only updates.
     */
    public static void equipment(EntityMaid maid, ClientboundSetEquipmentPacket packet) {
        if (PLAYERS[0] == null || packet.getSlots().stream().noneMatch(p -> p.getFirst() == EquipmentSlot.MAINHAND)) return;
        var followers = PlayerLookup.tracking(maid);
        if (followers.isEmpty()) return;
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(128), maid.registryAccess());
        try {
            ClientboundSetEquipmentPacket.STREAM_CODEC.encode(buf, packet);
            EQUIPPED.add(maid.getId());
            for (int i = 0; i < PLAYERS.length; i++) {
                if (followers.contains(PLAYERS[i])) {
                    EQUIPMENT[i]++;
                    PAYLOAD[i] += buf.readableBytes();
                }
            }
        } finally {
            buf.release();
        }
    }

    public static void sent(ServerPlayer player, WorkHandPackage packet) {
        int i = 0;
        while (i < PLAYERS.length && PLAYERS[i] != player) i++;
        if (i == PLAYERS.length || !(player.level().getEntity(packet.maidId()) instanceof EntityMaid maid)
                || player.distanceToSqr(maid) > 48 * 48 || !PlayerLookup.tracking(maid).contains(player)) {
            unexpected++;
            return;
        }
        SENT[i]++;
        if (i == 0) {
            COOKS.add(packet.maidId());
            ITEMS.merge(BuiltInRegistries.ITEM.getKey(packet.item()).getPath(), 1, Integer::sum);
            bytes += VarInt.getByteSize(packet.maidId()) + VarInt.getByteSize(BuiltInRegistries.ITEM.getId(packet.item()));
        }
    }

    private void verify(boolean timed) {
        active = false;
        boolean ok = tracked == 16 && visible == (near ? 16 : 0) && unexpected == 0 && SENT[2] == 0 && SENT[0] == SENT[1];
        if (timed) {
            ok &= previews == 0 && SENT[0] == 0 && COOKS.isEmpty();
            System.out.println("TLM_METRIC observers near=" + near + " tracked=" + tracked + " visible=" + visible);
            System.out.println("TLM_PROBE audience " + (ok ? "PASS" : "FAIL"));
            return;
        }
        // Cooking hands are real server equipment even without an observer. No second transient overlay is sent.
        if (reference) {
            ok &= near ? SENT[0] > 0 && bytes > 0 && !COOKS.isEmpty() : SENT[0] == 0;
        } else {
            ok &= previews > 0 && bytes == 0 && COOKS.isEmpty() && ITEMS.isEmpty() && SENT[0] == 0;
            ok &= EQUIPPED.size() == 16 && EQUIPMENT[0] > 0 && PAYLOAD[0] > 0;
        }
        System.out.println("TLM_METRIC equipment near=" + near + " chefs=" + EQUIPPED.size()
                + " broadcasts=" + Arrays.toString(EQUIPMENT) + " bytes=" + Arrays.toString(PAYLOAD));
        System.out.println("TLM_METRIC audience near=" + near + " tracked=" + tracked + " visible=" + visible
                + " previews=" + previews + " sent=" + Arrays.toString(SENT) + " unexpected=" + unexpected
                + " chefs=" + COOKS.size() + " fieldsPerViewer=" + bytes + " items=" + ITEMS);
        System.out.println("TLM_PROBE audience " + (ok ? "PASS" : "FAIL"));
    }
}
