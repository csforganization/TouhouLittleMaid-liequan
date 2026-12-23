package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.TTSCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.minimax.TTSMiniMaxClient;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.TextChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.WaitingChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Console-only substitute for the completion of an HTTP request. Does not send packets itself. */
public final class TtsSenderProbe implements DedicatedServerModInitializer {
    private record Pending(TTSCallback callback, ServerPlayer player, long waiting) {}
    private Pending offline, returning;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            var command = Commands.literal("tlm_test_tts").requires(src -> src.getEntity() == null);
            for (String clip : new String[]{"mono", "stereo", "opus", "vorbis"}) {
                command.then(Commands.literal(clip).executes(ctx -> play(ctx.getSource().getLevel(), clip)));
            }
            for (String test : new String[]{"before", "queued", "replaced", "failed", "current", "arm_offline", "arm_return",
                    "offline", "returned", "removed"}) {
                command.then(Commands.literal(test).executes(ctx -> transition(ctx.getSource().getLevel(), test)));
            }
            dispatcher.register(command);
        });
    }

    private static Pending start(ServerLevel level, String name, String reply) {
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof EntityMaid maid) || !maid.isNoAi() || !maid.isAlive()
                    || !(maid.getOwner() instanceof ServerPlayer player) || !player.getScoreboardName().equals(name)) continue;
            long waiting = maid.getChatBubbleManager().addThinkingText("tlm_test_waiting");
            if (waiting < 0) throw new AssertionError("No waiting bubble");
            return new Pending(new TTSCallback(maid, reply, waiting), player, waiting);
        }
        throw new IllegalStateException("No test maid owned by " + name);
    }

    private static byte[] sample(String clip) {
        try {
            return Files.readAllBytes(Path.of("voice-" + clip));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // Only emulate the HTTP result. Run the packaged binary and MiniMax decoders and callbacks.
    @SuppressWarnings("unchecked")
    private static void respond(Pending pending, byte[] audio, boolean miniMax, Throwable failure) {
        TTSClient client = miniMax ? new TTSMiniMaxClient(null, null) : (text, config, callback) -> {
            throw new AssertionError("No network");
        };
        var response = (HttpResponse<byte[]>) Proxy.newProxyInstance(TtsSenderProbe.class.getClassLoader(),
                new Class<?>[]{HttpResponse.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "statusCode" -> 200;
                    case "body" -> miniMax ? ("{\"base_resp\":{\"status_code\":0},\"data\":{\"audio\":\""
                            + HexFormat.of().formatHex(audio) + "\"}}").getBytes(StandardCharsets.UTF_8) : audio;
                    default -> throw new AssertionError(method);
                });
        client.handleResponse(pending.callback(), failure == null ? response : null, failure, null);
    }

    private static int play(ServerLevel level, String clip) {
        boolean miniMax = clip.equals("vorbis");
        String name = miniMax ? "TlmGuest" : "TlmTest";
        Pending pending = start(level, name, "tlm_test_reply_" + clip);
        byte[] audio = sample(clip);
        System.out.println("TLM_TTS dispatch " + clip + " owner=" + name + " maid=" + pending.callback().getMaid().getId()
                + " bytes=" + audio.length);
        Thread.startVirtualThread(() -> respond(pending, audio, miniMax, null));
        return 1;
    }

    private int transition(ServerLevel level, String test) {
        if (test.startsWith("arm_")) {
            Pending held = start(level, "TlmGuest", "tlm_case_" + test);
            if (test.equals("arm_offline")) offline = held;
            else returning = held;
            System.out.println("TLM_CASE armed " + test + " guest=" + held.player().getId() + " key=" + held.waiting());
            return 1;
        }
        Pending pending = switch (test) {
            case "offline" -> offline;
            case "returned" -> returning;
            default -> start(level, "TlmTest", "tlm_case_" + test);
        };
        EntityMaid maid = pending.callback().getMaid();
        var server = level.getServer();
        var guest = server.getPlayerList().getPlayerByName("TlmGuest");
        var bubbles = maid.getChatBubbleManager();
        if (bubbles.getChatBubble(pending.waiting()) == null) throw new AssertionError("Waiting lost");
        var prior = List.copyOf(bubbles.getChatBubbleDataCollection().chatBubbles().values());
        if (test.equals("before")) maid.setOwner(guest);
        var replacement = test.equals("replaced") ? WaitingChatBubbleData.create(Component.literal("still waiting"),
                IdentifierUtil.modLoc("textures/entity/chat_bubble/yinyang_orb.png")) : null;
        Throwable failure = test.equals("failed") || test.equals("current") ? new IOException("tlm_http_" + test) : null;
        byte[] bytes = sample("opus");
        // Block only the fixture command, never a server task needed by this worker. The second
        // queued action observes the callback after the command has changed the authoritative state.
        var worker = new FutureTask<Void>(() -> {
            if (server.isSameThread()) throw new AssertionError("Expected asynchronous completion");
            respond(pending, bytes, test.equals("before") || test.equals("failed"), failure);
            server.execute(() -> {
                var player = maid.getOwner();
                if (replacement != null && bubbles.getChatBubble(pending.waiting()) != replacement) {
                    throw new AssertionError("Deleted another request's waiting bubble");
                }
                boolean reply = bubbles.getChatBubbleDataCollection().chatBubbles().values().stream()
                        .anyMatch(x -> x instanceof TextChatBubbleData && !prior.contains(x));
                System.out.println("TLM_CASE result " + test + " original=" + pending.player().getId()
                        + " owner=" + (player == null ? "none" : player.getId()) + " sameUuid="
                        + (player != null && player.getUUID().equals(pending.player().getUUID()))
                        + " alive=" + maid.isAlive() + " waiting=" + (bubbles.getChatBubble(pending.waiting()) != null)
                        + " reply=" + reply + " main=" + server.isSameThread());
                if (maid.isAlive() && pending.player().getScoreboardName().equals("TlmTest")) maid.setOwner(pending.player());
            });
            return null;
        });
        Thread.startVirtualThread(worker);
        try {
            worker.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("Completion did not enqueue", e);
        }
        if (replacement != null) {
            bubbles.getChatBubbleDataCollection().put(pending.waiting(), replacement);
            bubbles.forceUpdateChatBubble();
        }
        if (test.equals("queued") || test.equals("failed") || replacement != null) maid.setOwner(guest);
        if (test.equals("removed")) maid.discard();
        System.out.println("TLM_CASE submitted " + test + " maid=" + maid.getId() + " key=" + pending.waiting());
        return 1;
    }
}
