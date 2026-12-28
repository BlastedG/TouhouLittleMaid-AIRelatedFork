package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.grounded;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.response.ResponseChat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.WebSearchProvider;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.FunctionToolCall;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Message;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ToolCall;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.grounded.WebSearchPrompts.WEB_SEARCH_INSTRUCTIONS;

public class WebSearchCallback extends LLMCallback {
    private static final int MAX_BUILTIN_SEARCH_TURNS = 3;
    private final String targetModel;
    private final CompletableFuture<String> resultFuture;

    public WebSearchCallback(MaidAIChatManager manager, String targetModel, String query, long waitingChatBubbleId, CompletableFuture<String> resultFuture) {
        super(manager, createWebSearchMessages(manager, query), true);
        this.targetModel = targetModel;
        this.waitingChatBubbleId = waitingChatBubbleId;
        this.needAddTools = false;
        this.resultFuture = resultFuture;
    }

    @Override
    public boolean needWebSearch() {
        return true;
    }

    @Override
    public boolean allowGeneralFallback() {
        return false;
    }

    @Override
    public String resolveModel(LLMSite site, String defaultModel) {
        String model = StringUtils.isNotBlank(this.targetModel) ? this.targetModel : defaultModel;
        return WebSearchProvider.fromSite(site).resolveModel(model);
    }

    @Override
    public boolean shouldCacheTokenUsage() {
        return false;
    }

    @Override
    public void onFunctionCall(Message choice, LLMClient client) {
        // 兼容 Kimi ($web_search builtin_function) 等需要多轮回传内置搜索工具参数的站点，
        // 仅在当前子 agent 的内存消息列表中完成握手，绝不写入女仆的持久化聊天历史
        List<ToolCall> toolCalls = choice.getToolCalls();
        if (toolCalls == null || toolCalls.isEmpty() || this.toolTurnCount >= MAX_BUILTIN_SEARCH_TURNS) {
            this.resultFuture.completeExceptionally(
                    new IllegalStateException("Web search sub-agent returned unexpected tool call")
            );
            return;
        }
        this.toolTurnCount++;
        this.messages.add(LLMMessage.assistantChat(
                this.maid,
                choice.getContent(),
                toolCalls,
                choice.getReasoningContent(),
                choice.getExtraContent()
        ));
        for (ToolCall toolCall : toolCalls) {
            FunctionToolCall fn = toolCall.getFunction();
            String args = fn != null && StringUtils.isNotBlank(fn.getArguments())
                    ? fn.getArguments()
                    : "{}";
            this.messages.add(LLMMessage.toolChat(this.maid, args, toolCall.getId()));
        }
        client.chat(this);
    }

    @Override
    public void onFailure(@Nullable HttpRequest request, Throwable throwable, int errorCode) {
        String message = "Web search request failed on model '%s', error code %s: %s"
                .formatted(this.targetModel, errorCode, throwable.getMessage());
        this.resultFuture.completeExceptionally(new IllegalStateException(message, throwable));
        TouhouLittleMaid.LOGGER.error(message);
    }

    @Override
    public void onSuccess(ResponseChat responseChat) {
        String text = responseChat.getChatText();
        if (StringUtils.isBlank(text)) {
            this.resultFuture.completeExceptionally(new IllegalStateException("Web search response is blank"));
            return;
        }
        this.resultFuture.complete(text.trim());
    }

    private static List<LLMMessage> createWebSearchMessages(MaidAIChatManager manager, String query) {
        EntityMaid maid = manager.getMaid();
        List<LLMMessage> msg = Lists.newArrayList();

        String resolvedQuestion = GroundedAnswerCallback.resolveUserQuestion(manager);
        String userPrompt = WebSearchPrompts.buildUserPrompt(query, resolvedQuestion);

        msg.add(LLMMessage.systemChat(maid, WEB_SEARCH_INSTRUCTIONS));
        msg.add(LLMMessage.userChat(maid, userPrompt));

        return msg;
    }
}
