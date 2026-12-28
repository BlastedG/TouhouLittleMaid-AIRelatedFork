package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.DefaultLLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.ChatCompletion;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.Tool;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * 各大语言模型站点在 {@code /chat/completions} 端点上的内置联网搜索适配策略。
 */
public enum WebSearchProvider {
    NONE {
        @Override
        public void apply(ChatCompletion chatCompletion) {
        }

        @Override
        public boolean isSupported(String currentModel) {
            return false;
        }
    },
    OPENAI {
        @Override
        public void apply(ChatCompletion chatCompletion) {
            chatCompletion.enableOpenAIWebSearch();
        }

        @Override
        public boolean isSupported(String currentModel) {
            String lower = StringUtils.defaultString(currentModel).toLowerCase(Locale.ROOT);
            return lower.contains("search");
        }
    },
    OPEN_ROUTER {
        @Override
        public void apply(ChatCompletion chatCompletion) {
            chatCompletion.enableOpenRouterWebSearch();
        }

        @Override
        public void apply(ChatCompletion chatCompletion, @Nullable String model, @Nullable String openRouterEngine) {
            chatCompletion.enableOpenRouterWebSearch(openRouterEngine);
        }
    },
    ALIYUN {
        @Override
        public void apply(ChatCompletion chatCompletion) {
            chatCompletion.setEnableSearch(true);
        }
    },
    ZHIPU {
        @Override
        public void apply(ChatCompletion chatCompletion) {
            chatCompletion.addTool(Tool.zhipuWebSearch());
        }
    },
    KIMI {
        @Override
        public void apply(ChatCompletion chatCompletion) {
            chatCompletion.addTool(Tool.kimiBuiltinWebSearch());
        }
    },
    GROK {
        @Override
        public void apply(ChatCompletion chatCompletion) {
            chatCompletion.enableGrokWebSearch();
        }
    },
    DOUBAO {
        @Override
        public void apply(ChatCompletion chatCompletion) {
            chatCompletion.addTool(Tool.builtinType("web_search"));
        }
    },
    /**
     * 用户新建的自定义 OpenAI 兼容站点（如 OneAPI / NewAPI / LiteLLM 等网关）。
     * 发送 {@code web_search_options} 以触发网关或上游模型的内置联网搜索能力。
     */
    CUSTOM {
        @Override
        public void apply(ChatCompletion chatCompletion) {
            chatCompletion.enableOpenAIWebSearch();
        }
    };

    public abstract void apply(ChatCompletion chatCompletion);

    public void apply(ChatCompletion chatCompletion, @Nullable String model, @Nullable String openRouterEngine) {
        this.apply(chatCompletion);
    }

    public static boolean prefersOpenRouterNativeEngine(@Nullable String model) {
        if (StringUtils.isBlank(model)) {
            return false;
        }
        String normalized = model.trim().toLowerCase(Locale.ROOT);
        int variantIdx = normalized.indexOf(':');
        if (variantIdx >= 0) {
            normalized = normalized.substring(0, variantIdx);
        }
        return normalized.startsWith("google/gemini-") || normalized.startsWith("gemini-");
    }

    public String resolveModel(String currentModel) {
        return currentModel;
    }

    public boolean isSupported() {
        return this != NONE;
    }

    public boolean isSupported(String currentModel) {
        return this != NONE;
    }

    public static WebSearchProvider fromSite(@Nullable LLMSite site) {
        if (!(site instanceof LLMOpenAISite openAISite) || openAISite.clientSide()) {
            return NONE;
        }
        String id = StringUtils.defaultString(openAISite.id()).toLowerCase(Locale.ROOT);
        String url = StringUtils.defaultString(openAISite.url()).toLowerCase(Locale.ROOT);

        if (id.equals(DefaultLLMSite.OPEN_ROUTER.id()) || url.contains("openrouter.ai")) {
            return OPEN_ROUTER;
        }
        if (id.equals(DefaultLLMSite.ALIYUN.id()) || url.contains("dashscope.aliyuncs.com")) {
            return ALIYUN;
        }
        if (id.equals(DefaultLLMSite.ZHIPU.id()) || url.contains("bigmodel.cn") || url.contains("api.z.ai")) {
            return ZHIPU;
        }
        if (id.equals(DefaultLLMSite.KIMI.id()) || url.contains("moonshot.cn") || url.contains("moonshot.ai")) {
            return KIMI;
        }
        if (id.equals(DefaultLLMSite.GROK.id()) || url.contains("api.x.ai")) {
            return GROK;
        }
        if (id.equals(DefaultLLMSite.DOUBAO.id()) || url.contains("volces.com")) {
            return DOUBAO;
        }
        if (id.equals(LLMOpenAISite.API_TYPE) || url.contains("api.openai.com")) {
            return OPENAI;
        }
        if (isKnownUnsupportedSite(id, url)) {
            return NONE;
        }
        return CUSTOM;
    }

    private static boolean isKnownUnsupportedSite(String id, String url) {
        return id.equals(DefaultLLMSite.DEEPSEEK.id()) || url.contains("deepseek.com")
               || id.equals(DefaultLLMSite.SILICONFLOW.id()) || url.contains("siliconflow.")
               || id.equals(DefaultLLMSite.MINIMAX.id()) || url.contains("minimaxi.com") || url.contains("minimax.io")
               || id.equals(DefaultLLMSite.GEMINI.id()) || url.contains("generativelanguage.googleapis.com")
               || id.equals(DefaultLLMSite.PLAYER2.id()) || url.contains("127.0.0.1") || url.contains("localhost");
    }
}
