package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response;

import com.google.gson.annotations.SerializedName;

public class PromptTokensDetails {
    @SerializedName("cached_tokens")
    private int cachedTokens;

    /**
     * 命中提示词缓存的 token 数，用于观察缓存是否生效
     */
    public int getCachedTokens() {
        return cachedTokens;
    }
}