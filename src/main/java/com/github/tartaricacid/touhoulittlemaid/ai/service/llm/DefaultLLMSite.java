package com.github.tartaricacid.touhoulittlemaid.ai.service.llm;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.site.AvailableSites;
import com.github.tartaricacid.touhoulittlemaid.ai.service.SerializableSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAISite;
import com.google.common.collect.Lists;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

public final class DefaultLLMSite {
    public static LLMOpenAISite DEEPSEEK = createSite("deepseek",
            "https://api.deepseek.com/chat/completions",
            true, true, Map.of(),
            "deepseek-v4-flash", "deepseek-v4-pro");

    public static LLMOpenAISite PLAYER2 = createPlayer2Site();

    private static LLMOpenAISite createPlayer2Site() {
        LLMOpenAISite site = createSite("player2",
                "http://127.0.0.1:4315/v1/chat/completions", false,
                Map.of("player2-game-key", "TouhouLittleMaid"),
                "default");
        // Player2 是运行在玩家本机的桌面应用，其 127.0.0.1 在专用服务器上指向服务器自身，
        // 因此必须由发起聊天的玩家客户端代为请求
        site.setClientSide(true);
        return site;
    }

    public static LLMOpenAISite ALIYUN = createSite("aliyun",
            "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
            "qwen3-max", "qwen3.5-plus", "qwen3.5-flash");

    public static LLMOpenAISite SILICONFLOW = createSite("siliconflow",
            "https://api.siliconflow.cn/v1/chat/completions",
            "Pro/MiniMaxAI/MiniMax-M2.5",
            "Pro/zai-org/GLM-5",
            "Pro/moonshotai/Kimi-K2.5",
            "Pro/deepseek-ai/DeepSeek-V3.2",
            "Qwen/Qwen3.5-397B-A17B"
    );

    public static LLMOpenAISite DOUBAO = createSite("doubao",
            "https://ark.cn-beijing.volces.com/api/v3/chat/completions", true,
            "doubao-seed-2-0-pro-260215",
            "doubao-seed-2-0-lite-260215",
            "doubao-seed-2-0-mini-260215"
    );

    public static LLMOpenAISite ZHIPU = createSite("zhipu",
            "https://open.bigmodel.cn/api/paas/v4/chat/completions", true,
            "glm-5", "glm-5-turbo", "glm-4.7", "glm-4.6"
    );

    public static LLMOpenAISite MINIMAX = createSite("minimax",
            "https://api.minimaxi.com/v1/chat/completions",
            "MiniMax-M2.7", "MiniMax-M2.7-highspeed", "MiniMax-M2.5", "MiniMax-M2.5-highspeed"
    );

    public static LLMOpenAISite KIMI = createSite("kimi",
            "https://api.moonshot.cn/v1/chat/completions", true,
            "kimi-k2.5", "kimi-k2-turbo-preview"
    );

    public static LLMOpenAISite GEMINI = createSite("gemini",
            "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
            "gemini-3.1-pro-preview", "gemini-3-flash-preview", "gemini-3.1-flash-lite-preview"
    );

    public static LLMOpenAISite GROK = createSite("grok",
            "https://api.x.ai/v1/chat/completions",
            "grok-4.20-0309-non-reasoning", "grok-4-1-fast-non-reasoning"
    );

    public static LLMOpenAISite OPEN_ROUTER = createOpenRouterSite();

    private static LLMOpenAISite createOpenRouterSite() {
        LLMOpenAISite site = createSite("openrouter",
                "https://openrouter.ai/api/v1/chat/completions", false,
                Map.of("HTTP-Referer", "https://github.com/TartaricAcid/TouhouLittleMaid",
                        "X-OpenRouter-Title", "Touhou Little Maid Mod (Minecraft)"
                ), "xiaomi/mimo-v2-flash", "google/gemini-3-flash-preview", "x-ai/grok-4.1-fast"
        );
        // OpenRouter 文档化的写法是嵌套 reasoning 对象，而非旧的顶层 reasoning_effort 字符串
        site.setUsesReasoningObject(true);
        return site;
    }

    public static Consumer<LLMSite> FIXED_DEEPSEEK = site -> {
        if (site instanceof LLMOpenAISite openAISite) {
            Map<String, String> models = openAISite.models();
            // DeepSeek 将于 2026/07/24 弃用这些模型名，需要修正
            openAISite.removeModel("deepseek-chat");
            openAISite.removeModel("deepseek-reasoner");
            if (!models.containsKey("deepseek-v4-flash")) {
                openAISite.models().put("deepseek-v4-flash", "deepseek-v4-flash");
                openAISite.modelEntries().put("deepseek-v4-flash", new LLMOpenAISite.ModelEntry("deepseek-v4-flash", true));
            }
            if (!models.containsKey("deepseek-v4-pro")) {
                openAISite.models().put("deepseek-v4-pro", "deepseek-v4-pro");
                openAISite.modelEntries().put("deepseek-v4-pro", new LLMOpenAISite.ModelEntry("deepseek-v4-pro", true));
            }
            openAISite.setHasThinkingField(true);
        }
    };

    public static Consumer<LLMSite> FIXED_THINKING = site -> {
        if (site instanceof LLMOpenAISite openAISite) {
            openAISite.setHasThinkingField(true);
        }
    };

    /**
     * 已保存的站点配置读回时 {@code uses_reasoning_object} 会缺失，重新补上
     */
    public static Consumer<LLMSite> FIXED_OPEN_ROUTER = site -> {
        if (site instanceof LLMOpenAISite openAISite) {
            openAISite.setUsesReasoningObject(true);
        }
    };

    /**
     * 已保存的站点配置读回时 {@code client_side} 会缺失，重新补上。
     * <p>
     * 缺少此修正的话，存档里既有的 Player2 站点会以 client_side=false 载入，
     * 从而静默地退回服务端请求，在专用服务器上表现为连接失败。
     */
    public static Consumer<LLMSite> FIXED_PLAYER2 = site -> {
        if (site instanceof LLMOpenAISite openAISite) {
            openAISite.setClientSide(true);
        }
    };

    public static LLMOpenAISite createSite(String name, String url, String... models) {
        return createSite(name, url, false, Map.of(), models);
    }

    public static LLMOpenAISite createSite(String name, String url, boolean hasThinkingField, String... models) {
        return createSite(name, url, false, hasThinkingField, Map.of(), models);
    }

    public static LLMOpenAISite createSite(String name, String url, boolean enabled, Map<String, String> header, String... models) {
        return createSite(name, url, enabled, false, header, models);
    }

    public static LLMOpenAISite createSite(String name, String url, boolean enabled, boolean hasThinkingField, Map<String, String> header, String... models) {
        List<LLMOpenAISite.ModelEntry> modelEntries = Lists.newArrayList();
        for (String modelName : models) {
            modelEntries.add(new LLMOpenAISite.ModelEntry(modelName, isDefaultReasoningModel(modelName)));
        }
        return new LLMOpenAISite(name, SerializableSite.defaultIcon(name), url, enabled, StringUtils.EMPTY, hasThinkingField, header, modelEntries);
    }

    public static boolean isDefaultReasoningModel(@Nullable String modelName) {
        if (StringUtils.isBlank(modelName)) {
            return false;
        }
        String lower = modelName.toLowerCase(Locale.ROOT);
        if (lower.contains("non-reasoning")) {
            return false;
        }
        int slash = lower.lastIndexOf('/');
        String bare = slash >= 0 ? lower.substring(slash + 1) : lower;
        return bare.equals("o4-mini")
               || bare.startsWith("o1")
               || bare.startsWith("o3")
               || bare.startsWith("gpt-5")
               || bare.startsWith("deepseek-reasoner")
               || bare.startsWith("deepseek-chat")
               || bare.startsWith("deepseek-v4")
               || bare.startsWith("deepseek-v3.2")
               || bare.startsWith("gemini-3")
               || bare.startsWith("gemini-4")
               || bare.startsWith("claude-")
               || bare.startsWith("grok-4-1-fast-reasoning")
               || bare.startsWith("doubao-seed")
               || bare.startsWith("glm-5")
               || bare.startsWith("kimi-k2.5")
               || bare.startsWith("qwen3.5")
               || bare.startsWith("qwen3-");
    }

    public static void addDefaultSites() {
        AvailableSites.LLM_SITES.put(DEEPSEEK.id(), DEEPSEEK);
        AvailableSites.LLM_SITES.put(PLAYER2.id(), PLAYER2);
        AvailableSites.LLM_SITES.put(ALIYUN.id(), ALIYUN);
        AvailableSites.LLM_SITES.put(SILICONFLOW.id(), SILICONFLOW);
        AvailableSites.LLM_SITES.put(DOUBAO.id(), DOUBAO);
        AvailableSites.LLM_SITES.put(ZHIPU.id(), ZHIPU);
        AvailableSites.LLM_SITES.put(MINIMAX.id(), MINIMAX);
        AvailableSites.LLM_SITES.put(KIMI.id(), KIMI);
        AvailableSites.LLM_SITES.put(GEMINI.id(), GEMINI);
        AvailableSites.LLM_SITES.put(GROK.id(), GROK);
        AvailableSites.LLM_SITES.put(OPEN_ROUTER.id(), OPEN_ROUTER);

        AvailableSites.FIXED_LLM_SITES.put(DEEPSEEK.id(), FIXED_DEEPSEEK);
        AvailableSites.FIXED_LLM_SITES.put(DOUBAO.id(), FIXED_THINKING);
        AvailableSites.FIXED_LLM_SITES.put(ZHIPU.id(), FIXED_THINKING);
        AvailableSites.FIXED_LLM_SITES.put(KIMI.id(), FIXED_THINKING);
        AvailableSites.FIXED_LLM_SITES.put(OPEN_ROUTER.id(), FIXED_OPEN_ROUTER);
        AvailableSites.FIXED_LLM_SITES.put(PLAYER2.id(), FIXED_PLAYER2);
    }
}
