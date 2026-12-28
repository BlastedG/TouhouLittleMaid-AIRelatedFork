package com.github.tartaricacid.touhoulittlemaid.config.subconfig;

import javax.annotation.Nullable;

/**
 * Search engine passed in OpenRouter's {@code plugins: [{"id": "web", ...}]} payload.
 * {@link #AUTO} enables {@code "engine": "native"} for Google Gemini models (which OpenRouter
 * otherwise routes to Exa by default) and omits {@code engine} for other models, falling back
 * automatically if native search is rejected.
 */
public enum OpenRouterWebSearchEngine {
    AUTO(null),
    NATIVE("native"),
    EXA("exa"),
    PARALLEL("parallel"),
    FIRECRAWL("firecrawl");

    @Nullable
    private final String wire;

    OpenRouterWebSearchEngine(@Nullable String wire) {
        this.wire = wire;
    }

    @Nullable
    public String wire() {
        return this.wire;
    }
}
