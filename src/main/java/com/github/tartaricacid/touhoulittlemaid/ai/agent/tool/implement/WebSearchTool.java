package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.grounded.WebSearchCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.WebSearchProvider;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.ChatCompletion;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.serialization.Codec;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.apache.commons.lang3.StringUtils;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class WebSearchTool implements ITool<String> {
    public static final String TOOL_ID = "web_search";
    public static final String HISTORY_PLACEHOLDER = "[Web search result omitted]";

    private static final String QUERY_PARAMETER_ID = "query";
    private static final Codec<String> CODEC = Codec.STRING.fieldOf(QUERY_PARAMETER_ID).codec();
    private static final long TOTAL_TIMEOUT_SECONDS = 90;

    @Override
    public String id() {
        return TOOL_ID;
    }

    @Override
    public String summary(EntityMaid maid) {
        return "LOW PRIORITY web search for external, real-world, or non-vanilla info. Do not use for game state (`query_game_context`) or vanilla mechanics (`query_minecraft_wiki`). Max 2 attempts.";
    }

    @Override
    public Parameter parameters(ObjectParameter root, EntityMaid maid) {
        StringParameter query = StringParameter.create()
                .setDescription("Concise search keywords.")
                .setRange(1, 120);
        root.addProperties(QUERY_PARAMETER_ID, query);
        return root;
    }

    @Override
    public Codec<String> codec() {
        return CODEC;
    }

    @Override
    public boolean trigger(EntityMaid maid, ChatCompletion chatCompletion) {
        MaidAIChatManager chatManager = maid.getAiChatManager();
        LLMSite site = chatManager.getWebSearchLLMSite();
        String model = chatManager.getWebSearchLLMModel();
        if (site == null || StringUtils.isBlank(model)) {
            return false;
        }
        return WebSearchProvider.fromSite(site).isSupported(model);
    }

    @Override
    public String invocationSummary(String result) {
        return "%s { %s }".formatted(TOOL_ID, StringUtils.abbreviate(result, 40));
    }

    @Override
    public Component invocationSummaryComponent(String result) {
        return Component.translatable("ai.touhou_little_maid.chat.tool_call.web_search", result)
                .withStyle(ChatFormatting.GRAY);
    }

    @Override
    public LLMCallback onCall(String toolCallId, String result, LLMCallback callback) {
        // 异步触发的工具，不会调用此同步方法
        return callback;
    }

    @Override
    public CompletableFuture<LLMCallback> onCallAsync(String toolCallId, String result, LLMCallback callback, LLMClient client) {
        String query = StringUtils.trimToEmpty(result);
        if (StringUtils.isBlank(query)) {
            LLMCallback toolResult = callback.addToolResult("Error: query is blank", HISTORY_PLACEHOLDER, toolCallId);
            return CompletableFuture.completedFuture(toolResult);
        }

        MaidAIChatManager chatManager = callback.getChatManager();
        LLMSite site = chatManager.getWebSearchLLMSite();
        String model = chatManager.getWebSearchLLMModel();
        if (site == null || StringUtils.isBlank(model) || !WebSearchProvider.fromSite(site).isSupported(model)) {
            String unsupported = "Error: configured web search LLM site or model is unavailable or does not support built-in web search";
            LLMCallback toolResult = callback.addToolResult(unsupported, HISTORY_PLACEHOLDER, toolCallId);
            return CompletableFuture.completedFuture(toolResult);
        }

        return this.searchWithChildCallback(query, callback, site, model)
                .orTimeout(TOTAL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .handleAsync((summary, throwable) -> {
                    CompletableFuture<LLMCallback> finalResult = new CompletableFuture<>();
                    callback.runOnServerThread(() -> {
                        Component tip = Component.translatable("ai.touhou_little_maid.chat.tool_call.web_search.formulating")
                                .withStyle(ChatFormatting.GRAY);
                        callback.refreshWaitingChatBubble(tip);

                        if (throwable != null) {
                            String error = throwable instanceof TimeoutException
                                    ? "Error: timed out after %d seconds".formatted(TOTAL_TIMEOUT_SECONDS)
                                    : ITool.describeError(throwable);
                            finalResult.complete(callback.addToolResult(error, HISTORY_PLACEHOLDER, toolCallId));
                        } else {
                            // 完整联网搜索结果仅回传给当轮对话，持久化历史记录中仅写入占位符
                            String handleSummary = "Source: Web Search\nSummary: " + summary;
                            finalResult.complete(callback.addToolResult(handleSummary, HISTORY_PLACEHOLDER, toolCallId));
                        }
                    });
                    return finalResult;
                }, Runnable::run).thenCompose(f -> f);
    }

    private CompletableFuture<String> searchWithChildCallback(String query, LLMCallback parentCallback, LLMSite webSearchSite, String webSearchModel) {
        CompletableFuture<String> searchFuture = new CompletableFuture<>();
        MaidAIChatManager chatManager = parentCallback.getChatManager();
        long bubbleId = parentCallback.getWaitingChatBubbleId();
        WebSearchCallback callback = new WebSearchCallback(chatManager, webSearchModel, query, bubbleId, searchFuture);
        webSearchSite.client().chat(callback);
        return searchFuture;
    }
}

