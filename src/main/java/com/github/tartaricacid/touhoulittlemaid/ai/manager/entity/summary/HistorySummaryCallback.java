package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.summary;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.response.ResponseChat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Message;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Usage;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.net.http.HttpRequest;
import java.util.List;

public class HistorySummaryCallback extends LLMCallback {
    private final HistorySummaryManager summaryManager;
    private final List<LLMMessage> snapshot;
    private final @Nullable Runnable afterSummary;
    private volatile @Nullable String lastSiteId;
    private volatile @Nullable String lastModel;
    private volatile @Nullable String lastFinishReason;
    private volatile @Nullable Usage lastUsage;

    public HistorySummaryCallback(MaidAIChatManager manager, List<LLMMessage> messages,
                                  List<LLMMessage> snapshot, @Nullable Runnable afterSummary) {
        super(manager, messages, true);
        this.summaryManager = manager.getHistorySummaryManager();
        this.snapshot = snapshot;
        this.afterSummary = afterSummary;
        this.needAddTools = false;
    }

    @Override
    public boolean shouldCacheTokenUsage() {
        return false;
    }

    @Override
    public void onRequestDispatched(String siteId, String model) {
        this.lastSiteId = siteId;
        this.lastModel = model;
    }

    @Override
    public void onResponseMetadata(String siteId, String model, @Nullable String finishReason, @Nullable Usage usage) {
        this.lastSiteId = siteId;
        this.lastModel = model;
        this.lastFinishReason = finishReason;
        this.lastUsage = usage;
    }

    @Override
    public void onFunctionCall(Message choice, LLMClient client) {
        this.markFinished();
        this.summaryManager.stopHistorySummary();
        int toolCallCount = choice.getToolCalls() != null ? choice.getToolCalls().size() : 0;
        TouhouLittleMaid.LOGGER.warn(
                "History summary unexpectedly returned {} tool_call(s) on site={}, model={}, finishReason={}, usage={}; aborting summary",
                toolCallCount, this.displaySite(), this.displayModel(), this.displayFinishReason(), this.formatUsage());
        this.runAfterSummary();
    }

    @Override
    public void onFailure(@Nullable HttpRequest request, Throwable throwable, int errorCode) {
        this.markFinished();
        this.summaryManager.stopHistorySummary();
        String cause = LLMCallback.describeThrowable(throwable);
        TouhouLittleMaid.LOGGER.error(
                "Failed to compact maid AI history summary (site={}, model={}, errorCode={}, finishReason={}, usage={}, cause={})",
                this.displaySite(), this.displayModel(), errorCode, this.displayFinishReason(), this.formatUsage(), cause, throwable);
        this.runAfterSummary();
    }

    @Override
    public void onSuccess(ResponseChat response) {
        this.markFinished();
        String summary = response.getChatText();
        if (StringUtils.isBlank(summary)) {
            TouhouLittleMaid.LOGGER.warn(
                    "History summary returned blank text (site={}, model={}, finishReason={}, usage={})",
                    this.displaySite(), this.displayModel(), this.displayFinishReason(), this.formatUsage());
            this.summaryManager.stopHistorySummary();
            this.runAfterSummary();
            return;
        }
        if (this.summaryManager.completeHistorySummary(summary, this.snapshot)) {
            TouhouLittleMaid.LOGGER.info(
                    "Compacted {} maid AI history messages into {} chars (site={}, model={}, finishReason={}, usage={})",
                    this.snapshot.size(), summary.trim().length(),
                    this.displaySite(), this.displayModel(), this.displayFinishReason(), this.formatUsage());
        }
        this.runAfterSummary();
    }

    private String displaySite() {
        return StringUtils.defaultIfBlank(this.lastSiteId, "unknown");
    }

    private String displayModel() {
        return StringUtils.defaultIfBlank(this.lastModel, "unknown");
    }

    private String displayFinishReason() {
        return StringUtils.defaultIfBlank(this.lastFinishReason, "none");
    }

    private String formatUsage() {
        Usage usage = this.lastUsage;
        if (usage == null) {
            return "none";
        }
        return "prompt=%d/completion=%d/reasoning=%d/total=%d".formatted(
                usage.getPromptTokens(), usage.getCompletionTokens(),
                usage.getReasoningTokens(), usage.getTotalTokens());
    }

    private void runAfterSummary() {
        if (this.afterSummary != null) {
            this.runOnServerThread(this.afterSummary);
        }
    }
}
