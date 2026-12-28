package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response;

import com.google.gson.annotations.SerializedName;

public class Usage {
    @SerializedName("prompt_tokens")
    private int promptTokens;

    @SerializedName("completion_tokens")
    private int completionTokens;

    @SerializedName("total_tokens")
    private int totalTokens;

    @SerializedName("completion_tokens_details")
    private CompletionTokensDetails completionTokensDetails;

    @SerializedName("prompt_tokens_details")
    private PromptTokensDetails promptTokensDetails;

    public int getPromptTokens() {
        return promptTokens;
    }

    public int getCompletionTokens() {
        return completionTokens;
    }

    public int getTotalTokens() {
        return totalTokens;
    }

    public CompletionTokensDetails getCompletionTokensDetails() {
        return completionTokensDetails;
    }

    public PromptTokensDetails getPromptTokensDetails() {
        return promptTokensDetails;
    }

    /**
     * reasoning token 数量，也计入 total_tokens 与 max_completion_tokens。
     * 用于观察高 reasoning 档位对成本与压缩阈值的影响。
     */
    public int getReasoningTokens() {
        if (this.completionTokensDetails == null) {
            return 0;
        }
        return this.completionTokensDetails.getReasoningTokens();
    }

    /**
     * 命中提示词缓存的 token 数。为 0 说明缓存未生效，值得排查系统提示词是否每轮都在变。
     */
    public int getCachedTokens() {
        if (this.promptTokensDetails == null) {
            return 0;
        }
        return this.promptTokensDetails.getCachedTokens();
    }
}