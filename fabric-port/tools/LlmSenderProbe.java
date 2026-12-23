package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ToolRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.AutoGenSettingCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatSerializable;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.site.AvailableSites;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAIClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAISite;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.data.ChatTokensAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.WaitingChatBubbleData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Test-only site. Only the endpoint cases use HTTP, bound to the test loopback server. */
public final class LlmSenderProbe extends LLMOpenAIClient implements DedicatedServerModInitializer {
    public interface LocalWiki {}
    private static CompletableFuture<String> page;
    private EntityMaid maid;
    private ServerPlayer sender;
    private String test;
    private LLMCallback pending;
    private LLMCallback prior;
    private int requests;
    private int orderTarget;
    private WaitingChatBubbleData replacement;

    public LlmSenderProbe() {
        super(null, null);
    }

    public static CompletableFuture<String> lookup(String query) {
        if (!query.equals("stone") || page != null) throw new AssertionError(query);
        System.out.println("TLM_LLM wiki local " + query);
        page = new CompletableFuture<>();
        return page;
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_llm").requires(src -> src.getEntity() == null)
                        .then(Commands.literal("start").then(Commands.argument("test", StringArgumentType.word())
                                .executes(ctx -> start(ctx.getSource().getLevel(), StringArgumentType.getString(ctx, "test")))))
                        .then(Commands.literal("release").then(Commands.argument("kind", StringArgumentType.word())
                                .executes(ctx -> release(ctx.getSource().getLevel(), StringArgumentType.getString(ctx, "kind")))))
                        .then(Commands.literal("check").executes(ctx -> check(ctx.getSource().getLevel())))));
    }

    private int start(ServerLevel level, String name) {
        if (maid == null) {
            for (var entity : level.getAllEntities()) {
                if (entity instanceof EntityMaid found && found.isNoAi()) maid = found;
            }
            var fixture = new LLMOpenAISite("fixture", IdentifierUtil.modLoc("fixture"), "http://127.0.0.1/",
                    true, "", Map.of(), List.of(new LLMOpenAISite.ModelEntry("fixture"))) {
                @Override
                public LLMClient client() {
                    return LlmSenderProbe.this;
                }
            };
            AvailableSites.LLM_SITES.put(fixture.id(), fixture);
        }
        test = name;
        prior = name.equals("summary_next") ? pending : null;
        pending = null;
        replacement = null;
        requests = 0;
        var players = level.getServer().getPlayerList();
        var owner = players.getPlayerByName("TlmTest");
        var guest = players.getPlayerByName("TlmGuest");
        sender = switch (name) {
            case "offline", "returned", "fresh", "summary_next" -> guest;
            default -> owner;
        };
        // Small, non-default limit for the quota matrix. Restore the disposable server's default afterwards.
        int limit = name.contains("quota") ? 9 : Integer.MAX_VALUE;
        if (AIConfig.MAX_TOKENS_PER_PLAYER.get() != limit) AIConfig.MAX_TOKENS_PER_PLAYER.set(limit);
        int initial = switch (name) {
            case "equal" -> Integer.MAX_VALUE - 3;
            case "over" -> Integer.MAX_VALUE - 2;
            case "capped" -> Integer.MAX_VALUE;
            default -> 0;
        };
        ((AttachmentTarget) owner).setAttached(InitDataAttachment.CHAT_TOKENS, new ChatTokensAttachment(initial));
        ((AttachmentTarget) guest).setAttached(InitDataAttachment.CHAT_TOKENS, new ChatTokensAttachment(0));
        maid.setOwner(sender);
        maid.setInSittingPose(false);
        var bubbles = maid.getChatBubbleManager();
        bubbles.getChatBubbleDataCollection().chatBubbles().clear();
        bubbles.forceUpdateChatBubble();
        var manager = maid.getAiChatManager();
        manager.clearAllChatMemory();
        manager.customSetting = "fixture";
        manager.llmSite = "fixture";
        manager.ttsSite = name.startsWith("voice") ? "system" : MaidAIChatSerializable.NO_TTS_SITE;
        if (name.startsWith("summary")) {
            for (int i = 0; i < 36; i++) manager.addUserHistory("history-" + i);
            manager.setLastChatTokenUsage(1000000);
        }
        System.out.println("TLM_LLM start " + test + " maid=" + maid.getId() + " sender=" + sender.getId());
        if (name.startsWith("setting")) chat(new AutoGenSettingCallback(manager, List.of()));
        return 1;
    }

    @Override
    public void chat(LLMCallback callback) {
        if (pending != null || !callback.isOnServerThread() || callback.getMaid() != maid) {
            throw new AssertionError("Unexpected request: " + test);
        }
        if (test.startsWith("endpoint_") || test.startsWith("setting_endpoint_")) {
            int port = Integer.parseInt(test.substring(test.lastIndexOf('_') + 1));
            String base = "127.0.0.1:" + port + "/v1";
            boolean badUrl = test.contains("_bad_") && requests == 0;
            String url = badUrl ? base + " invalid_url_marker" : base;
            Map<String, String> headers = test.startsWith("endpoint_header_")
                    ? Map.of("X-Fixture", "bad\nprivate_header_marker") : Map.of();
            var local = new LLMOpenAISite("fixture", IdentifierUtil.modLoc("fixture"), url, true,
                    "isolated-fixture", headers, List.of(new LLMOpenAISite.ModelEntry("fixture")));
            System.out.println("TLM_LLM sent " + test + " " + ++requests + " " + callback.getClass().getSimpleName());
            local.client().chat(callback);
            return;
        }
        pending = callback;
        if (test.startsWith("equip_") && requests == 1) {
            var response = callback.getMessages().getLast();
            if (!"equip".equals(response.toolCallId())) throw new AssertionError("Wrong equipment callback");
            System.out.println("TLM_LLM equipment " + test + " " + response.message());
        }
        if (test.startsWith("order_") && requests == 1) {
            var response = callback.getMessages().getLast();
            if (!"order".equals(response.toolCallId())) throw new AssertionError("Wrong targeting callback");
            System.out.println("TLM_LLM order " + test + " " + response.message());
        }
        if (test.contains("quota")) {
            System.out.println("TLM_LLM dispatch " + test + " used=" + tokens(sender) + " limit=" + AIConfig.MAX_TOKENS_PER_PLAYER.get());
        }
        System.out.println("TLM_LLM sent " + test + " " + ++requests + " " + callback.getClass().getSimpleName());
    }

    private static Object tool(String id, String name, String args) {
        return Map.of("id", id, "type", "function", "function", Map.of("name", name, "arguments", args));
    }

    @SuppressWarnings("unchecked")
    private void respond(LLMCallback callback, String kind) {
        var sit = tool("sit", "switch_sit", "{\"sit\":true}");
        var skill = tool("skill", "use_skill", "{\"name\":\"fixture\"}");
        var wiki = tool("wiki", "query_minecraft_wiki", "{\"query\":\"stone\"}");
        Object message = switch (kind) {
            case "order" -> Map.of("tool_calls", List.of(tool("order", "switch_work_task", GSON.toJson(Map.of(
                    "task_id", "touhou_little_maid:" + (test.equals("order_guest") ? "feed_animal" : "attack"),
                    "entity_id", orderTarget)))));
            case "equip" -> Map.of("tool_calls", List.of(tool("equip", "switch_work_task",
                    "{\"task_id\":\"touhou_little_maid:fishing\"}")));
            case "sit" -> Map.of("tool_calls", List.of(sit));
            case "skill" -> Map.of("tool_calls", List.of(skill, sit));
            case "wiki" -> Map.of("tool_calls", List.of(wiki, sit));
            case "voice" -> Map.of("content", "llm_reply_" + test + "---spoken_" + test);
            default -> Map.of("content", "llm_reply_" + test);
        };
        String body = switch (kind) {
            case "empty_body" -> "";
            case "json_null" -> "null";
            case "no_choices" -> "{\"usage\":{\"total_tokens\":3}}";
            case "null_first" -> """
                    {"usage":{"total_tokens":3},"choices":[null,{"message":{"content":"llm_reply_unexpected"}}]}
                    """;
            default -> GSON.toJson(Map.of("usage", Map.of("total_tokens", 3), "choices", List.of(Map.of("message", message))));
        };
        var response = (HttpResponse<String>) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpResponse.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "statusCode" -> 200;
                    case "body" -> body;
                    case "toString" -> "local completion";
                    default -> throw new AssertionError(method);
                });
        handle(callback, response, kind.equals("error") ? new IOException("llm_error_" + test) : null, null);
    }

    private int release(ServerLevel level, String kind) {
        var server = level.getServer();
        var guest = server.getPlayerList().getPlayerByName("TlmGuest");
        if (kind.equals("wiki") && !(ToolRegister.getTool("query_minecraft_wiki") instanceof LocalWiki)) {
            throw new AssertionError("No local Wiki substitute; refusing network access");
        }
        var callback = kind.equals("prior") ? prior : pending;
        if (kind.equals("prior")) prior = null;
        else pending = null;
        if (kind.equals("page") ? page == null || callback != null : callback == null) throw new AssertionError("Missing request");
        if (test.equals("before")) maid.setOwner(guest);
        if (kind.equals("order")) {
            orderTarget = switch (test) {
                case "order_owner" -> sender.getId();
                case "order_guest" -> guest.getId();
                case "order_swap", "order_cow" -> level.getEntity(new java.util.UUID(0, 9450)).getId();
                default -> throw new AssertionError(test);
            };
        }
        // The worker only enqueues. The server command changes ownership before draining its queue.
        var worker = new FutureTask<Void>(() -> {
            if (server.isSameThread()) throw new AssertionError("Expected worker thread");
            if (kind.equals("page")) {
                if (!page.complete("synthetic page")) throw new AssertionError("Wiki result already delivered");
                page = null;
            } else {
                respond(callback, kind);
            }
            server.execute(() -> System.out.println("TLM_LLM fence " + test + " " + kind));
            return null;
        });
        Thread.startVirtualThread(worker);
        try {
            worker.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("Completion did not enqueue", e);
        }
        if (test.equals("replaced")) {
            replacement = WaitingChatBubbleData.create(Component.literal("new request"), IdentifierUtil.modLoc("fixture"));
            maid.getChatBubbleManager().getChatBubbleDataCollection().put(callback.getWaitingChatBubbleId(), replacement);
        }
        boolean swap = switch (test) {
            case "skill_swap", "wiki_child_swap" -> kind.equals("child");
            case "wiki_swap" -> kind.equals("page");
            default -> test.endsWith("_swap") || test.equals("replaced");
        };
        if (swap) maid.setOwner(guest);
        if (test.equals("removed")) maid.discard();
        long key = callback == null ? -1 : callback.getWaitingChatBubbleId();
        System.out.println("TLM_LLM queued " + test + " " + kind + " key=" + key);
        return 1;
    }

    private static int tokens(ServerPlayer player) {
        if (player == null) return -1;
        return ((AttachmentTarget) player).getAttachedOrCreate(InitDataAttachment.CHAT_TOKENS).get();
    }

    private int check(ServerLevel level) {
        var manager = maid.getAiChatManager();
        var current = maid.getOwner();
        var players = level.getServer().getPlayerList();
        var bubbles = maid.getChatBubbleManager().getChatBubbleDataCollection().chatBubbles().values();
        if (test.startsWith("order_")) {
            var lock = maid.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
            var hurt = maid.getLastHurtByMob();
            int expected = test.equals("order_cow") ? orderTarget : -1;
            if ((lock == null ? -1 : lock.getId()) != expected || (hurt == null ? -1 : hurt.getId()) != expected) {
                throw new AssertionError("Unexpected combat memory " + test);
            }
            System.out.println("TLM_LLM memory " + test + " subject=" + orderTarget + " lock=" + expected);
        }
        System.out.println("TLM_LLM result " + test + " sender=" + sender.getId() + " owner=" + (current == null ? -1 : current.getId())
                + " uuid=" + (current != null && current.getUUID().equals(sender.getUUID())) + " alive=" + maid.isAlive()
                + " tokens=" + tokens(players.getPlayerByName("TlmTest")) + ":" + tokens(players.getPlayerByName("TlmGuest"))
                + " last=" + manager.getLastChatTokenUsage() + " history=" + manager.getHistory().size()
                + " requests=" + requests + " sitting=" + maid.isMaidInSittingPose() + " summary=" + manager.hasCompressedSummary()
                + " running=" + manager.historySummaryRunning + " setting=" + manager.customSetting.startsWith("llm_reply_")
                + " bubbles=" + bubbles.size() + " waiting=" + bubbles.stream().filter(WaitingChatBubbleData.class::isInstance).count()
                + " replacement=" + (replacement != null && bubbles.stream().anyMatch(x -> x == replacement)));
        return 1;
    }
}
