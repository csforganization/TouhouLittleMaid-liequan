package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;


import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ToolRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.response.ResponseChat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ErrorCode;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ResponseCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.FunctionTool;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.DefaultLLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.Role;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.ChatCompletion;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.ResponseFormat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ChatCompletionResponse;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Message;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Usage;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.data.ChatTokensAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.google.common.net.HttpHeaders;
import com.google.common.net.MediaType;
import net.minecraft.server.level.ServerPlayer;
import org.apache.commons.lang3.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public class LLMOpenAIClient implements LLMClient {
    protected static final Duration MAX_TIMEOUT = Duration.ofSeconds(60);

    protected final HttpClient httpClient;
    protected final LLMOpenAISite site;

    public LLMOpenAIClient(HttpClient httpClient, LLMOpenAISite site) {
        this.httpClient = httpClient;
        this.site = site;
    }

    @Override
    public void chat(LLMCallback callback) {
        URI url;
        try {
            url = ChatEndpoint.parse(site.url());
        } catch (IllegalArgumentException e) {
            // URI 异常可能包含完整地址及查询参数，不转发原文。
            callback.onFailure(null, new IllegalArgumentException("Invalid LLM endpoint"), ErrorCode.INVALID_LLM_ENDPOINT);
            return;
        }

        try {
            HttpRequest request = buildRequest(callback, url);
            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .whenComplete((response, throwable) -> handle(callback, response, throwable, request));
        } catch (RuntimeException e) {
            // 请求头和 sendAsync 也可能在返回 future 前失败。沿用回调清理等待气泡和子请求。
            callback.onFailure(null, new IllegalStateException("Cannot start LLM request (" + e.getClass().getSimpleName() + ")"),
                    ErrorCode.REQUEST_SENDING_ERROR);
        }
    }

    private HttpRequest buildRequest(LLMCallback callback, URI url) {
        EntityMaid maid = callback.getMaid();
        String apiKey = this.site.secretKey();
        String model = maid.getAiChatManager().getLLMModel();
        boolean isReasoningModel = this.site.isReasoningModel(model);

        // 构建对话
        ChatCompletion chatCompletion = ChatCompletion.create().model(model)
                .setResponseFormat(ResponseFormat.text());

        // 添加额外参数
        chatCompletion = this.extraArgs(chatCompletion);

        // 添加消息
        for (LLMMessage message : callback.getMessages()) {
            if (message.role() == Role.USER) {
                chatCompletion.userChat(message.message());
            } else if (message.role() == Role.ASSISTANT) {
                if (message.toolCalls() == null || message.toolCalls().isEmpty()) {
                    chatCompletion.assistantChat(message.message());
                } else {
                    chatCompletion.assistantChat(message.message(), message.toolCalls());
                }
            } else if (message.role() == Role.SYSTEM) {
                // 如果是新版 open ai reasoning 使用 developer 模式
                // 系统消息需要特殊处理
                if (isReasoningModel) {
                    chatCompletion.developerChat(message.message());
                } else {
                    chatCompletion.systemChat(message.message());
                }
            } else if (message.role() == Role.TOOL) {
                chatCompletion.toolChat(message.message(), message.toolCallId());
            }
        }

        // 添加所有 tools
        if (callback.needAddTools) {
            for (var entry : ToolRegister.getAllTools().entrySet()) {
                String toolId = entry.getKey();
                ITool<?> tool = entry.getValue();

                if (tool == null || !tool.trigger(maid, chatCompletion)) {
                    continue;
                }

                String summary = tool.summary(maid);
                ObjectParameter root = ObjectParameter.create();
                Parameter parameter = tool.parameters(root, maid);
                chatCompletion.addTool(FunctionTool.create()
                        .setName(toolId)
                        .setDescription(summary)
                        .setParameters(parameter)
                        .build()
                );
            }
        }

        // 如果是 minimax 站点，它不支持输入多个 system 消息，所以需要将 system 消息合并到一起
        // https://github.com/MiniMax-AI/MiniMax-M2/issues/51#issuecomment-3570551456
        if (this.site.id().equals(DefaultLLMSite.MINIMAX.id())) {
            chatCompletion.mergeSystemMessages();
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .header(HttpHeaders.CONTENT_TYPE, MediaType.JSON_UTF_8.toString())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(chatCompletion)))
                .timeout(MAX_TIMEOUT).uri(url);

        if (TouhouLittleMaid.DEBUG) {
            TouhouLittleMaid.LOGGER.info(GSON.toJson(chatCompletion));
        }

        this.site.headers().forEach(builder::header);
        return builder.build();
    }

    /**
     * 用于添加额外的参数，主要用于一些非标准 OpenAI API 模型的额外参数添加
     *
     */
    protected ChatCompletion extraArgs(ChatCompletion chatCompletion) {
        // 部分国内模型站点会添加此字段
        if (this.site.hasThinkingField()) {
            return chatCompletion.disableThinking();
        }
        return chatCompletion;
    }

    protected void handle(LLMCallback callback, HttpResponse<String> response, Throwable throwable, HttpRequest request) {
        // HTTP 与 JSON 解析留在异步线程，实体状态和管理员命令在同一服务端线程更新。
        this.<ChatCompletionResponse>handleResponse(callback, response, throwable, request, chat -> callback.runOnServerThread(() -> {
            Usage usage = chat.getUsage();
            int totalTokens = usage == null ? 0 : usage.getTotalTokens();
            // 模型已消耗的额度归原连接，换主不能转嫁费用或借此免计。新主人不接收任何结果。
            long tokenCount = chargeUsage(callback, totalTokens);
            if (!callback.canContinue()) {
                return;
            }
            if (TouhouLittleMaid.DEBUG) {
                TouhouLittleMaid.LOGGER.info(GSON.toJson(chat));
            }

            if (totalTokens > 0 && callback.shouldCacheTokenUsage()) {
                callback.getChatManager().setLastChatTokenUsage(totalTokens);
            }
            int tokenLimit = AIConfig.MAX_TOKENS_PER_PLAYER.get();
            if (tokenCount > tokenLimit) {
                String message = "Token Limit Exceeded: %d tokens used, limit is %d".formatted(tokenCount, tokenLimit);
                callback.onFailure(request, new Throwable(message), ErrorCode.CHAT_TOKEN_LIMIT_EXCEEDED);
                return;
            }

            Message firstChoice = chat.getFirstChoice();
            if (firstChoice == null) {
                String message = "No Choice Found: %s".formatted(response);
                callback.onFailure(request, new Throwable(message), ErrorCode.CHAT_CHOICE_IS_EMPTY);
                return;
            }
            if (firstChoice.hasToolCall()) {
                callback.onFunctionCall(firstChoice, this);
            } else {
                this.onTextCall(callback, firstChoice);
            }
        }), ChatCompletionResponse.class);
    }

    private static long chargeUsage(LLMCallback callback, int totalTokens) {
        if (totalTokens <= 0) return 0;
        ServerPlayer player = callback.getUsagePlayer();
        if (player == null) return 0;
        int previous = player.getAttachedOrCreate(InitDataAttachment.CHAT_TOKENS).get();
        var updated = new ChatTokensAttachment(previous);
        updated.add(totalTokens);
        player.setAttached(InitDataAttachment.CHAT_TOKENS, updated);
        // 附件已按上限截断，必须用截断前的总量判断是否超限。
        return (long) previous + totalTokens;
    }

    protected void onTextCall(ResponseCallback<ResponseChat> callback, Message firstChoice) {
        String content = firstChoice.getContent();
        if (StringUtils.isBlank(content)) {
            callback.onSuccess(new ResponseChat(StringUtils.EMPTY, StringUtils.EMPTY));
            return;
        }
        callback.onSuccess(new ResponseChat(content));
    }
}
