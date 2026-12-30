package com.github.tartaricacid.touhoulittlemaid.config.subconfig;

import com.electronwill.nightconfig.core.EnumGetMethod;
import com.github.tartaricacid.touhoulittlemaid.ai.service.stt.STTApiType;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;

public class AIConfig {
    private static final String TRANSLATE_KEY = "config.touhou_little_maid.global_ai";
    private static final int TOKEN_LIMIT_K_UNIT = 1024;
    public static final double TEMPERATURE_OMIT = -1.0;
    public static final double TEMPERATURE_MIN = 0.0;
    public static final double TEMPERATURE_MAX = 2.0;

    public static ModConfigSpec.BooleanValue LLM_ENABLED;
    public static ModConfigSpec.BooleanValue AUTO_GEN_SETTING_ENABLED;
    public static ModConfigSpec.ConfigValue<String> LLM_PROXY_ADDRESS;
    public static ModConfigSpec.IntValue MAID_HISTORY_COMPRESS_TOKEN_LIMIT;
    public static ModConfigSpec.IntValue MAX_TOKENS_PER_PLAYER;

    public static ModConfigSpec.BooleanValue TTS_ENABLED;
    public static ModConfigSpec.ConfigValue<String> TTS_LANGUAGE;
    public static ModConfigSpec.ConfigValue<String> TTS_PROXY_ADDRESS;

    public static ModConfigSpec.BooleanValue STT_ENABLED;
    public static ModConfigSpec.EnumValue<STTApiType> STT_TYPE;
    public static ModConfigSpec.ConfigValue<String> STT_MICROPHONE;
    public static ModConfigSpec.IntValue MAID_CAN_CHAT_DISTANCE;
    public static ModConfigSpec.ConfigValue<String> STT_PROXY_ADDRESS;
    public static ModConfigSpec.EnumValue<ReasoningEffort> REASONING_EFFORT;
    public static ModConfigSpec.IntValue MAX_COMPLETION_TOKENS;
    public static ModConfigSpec.DoubleValue CHAT_TEMPERATURE;
    public static ModConfigSpec.BooleanValue LLM_STREAMING_ENABLED;
    public static ModConfigSpec.BooleanValue LLM_SHOW_REASONING_PREVIEW;
    public static ModConfigSpec.EnumValue<OpenRouterWebSearchEngine> OPEN_ROUTER_WEB_SEARCH_ENGINE;
    public static ModConfigSpec.EnumValue<UserInventoryContextMode> USER_INVENTORY_CONTEXT_MODE;

    public static ModConfigSpec.BooleanValue SELF_TALK_ENABLED;
    public static ModConfigSpec.BooleanValue SELF_TALK_FORCE_MAIN_LLM;
    public static ModConfigSpec.IntValue SELF_TALK_MIN_INTERVAL_SECONDS;
    public static ModConfigSpec.IntValue SELF_TALK_MAX_INTERVAL_SECONDS;
    public static ModConfigSpec.IntValue SELF_TALK_REACTIVE_COOLDOWN_SECONDS;
    public static ModConfigSpec.IntValue SELF_TALK_OWNER_COOLDOWN_SECONDS;
    public static ModConfigSpec.IntValue SELF_TALK_MAX_OWNER_DISTANCE;
    public static ModConfigSpec.BooleanValue SELF_TALK_BANTER_ENABLED;
    public static ModConfigSpec.BooleanValue SELF_TALK_BANTER_TOOLS_ENABLED;
    public static ModConfigSpec.IntValue SELF_TALK_BANTER_CHANCE;

    public static void init(ModConfigSpec.Builder builder) {
        builder.push("ai");

        builder.comment("Whether or not to enable the AI LLM feature").translation(translateKey("llm_enabled"));
        LLM_ENABLED = builder.define("LLMEnabled", true);

        builder.comment("Whether to automatically generate the maid's settings");
        AUTO_GEN_SETTING_ENABLED = builder.define("AutoGenSettingEnabled", true);

        builder.comment("LLM AI Proxy Address, such as 127.0.0.1:1080, empty is no proxy, SOCKS proxies are not supported").translation(translateKey("llm_proxy_address"));
        LLM_PROXY_ADDRESS = builder.define("LLMProxyAddress", "");

        builder.comment("Compress the maid's LLM chat history before the next player message when the previous chat request reaches this token count, in K tokens (1K = 1024 tokens)");
        MAID_HISTORY_COMPRESS_TOKEN_LIMIT = builder.defineInRange("MaidHistoryCompressTokenLimit", 48, 8, 1024);

        builder.comment("The maximum tokens that a player can use").translation(translateKey("max_tokens_per_player"));
        MAX_TOKENS_PER_PLAYER = builder.defineInRange("MaxTokensPerPlayer", Integer.MAX_VALUE, 1, Integer.MAX_VALUE);

        builder.comment("Whether or not to enable the TTS feature").translation(translateKey("tts_enabled"));
        TTS_ENABLED = builder.define("TTSEnabled", true);

        builder.comment("The TTS language you intend to use, will be overridden by the maid's settings").translation(translateKey("tts_language"));
        TTS_LANGUAGE = builder.define("TTSLanguage", "en_us");

        builder.comment("TTS Proxy Address, such as 127.0.0.1:1080, empty is no proxy, SOCKS proxies are not supported").translation(translateKey("tts_proxy_address"));
        TTS_PROXY_ADDRESS = builder.define("TTSProxyAddress", "");

        builder.comment("Whether or not to enable the STT feature").translation(translateKey("stt_enabled"));
        STT_ENABLED = builder.define("STTEnabled", true);

        builder.comment("STT Type, currently support player2 app or aliyun").translation(translateKey("stt_type"));
        STT_TYPE = builder.defineEnum("STTType", STTApiType.PLAYER2, EnumGetMethod.NAME_IGNORECASE);

        builder.comment("The name of the microphone device, empty is default").translation(translateKey("stt_microphone"));
        STT_MICROPHONE = builder.define("STTMicrophone", StringUtils.EMPTY);

        builder.comment("The range of search when chatting with the maid").translation(translateKey("maid_can_chat_distance"));
        MAID_CAN_CHAT_DISTANCE = builder.defineInRange("MaidCanChatDistance", 12, 1, 256);

        builder.comment("STT Proxy Address, such as 127.0.0.1:1080, empty is no proxy, SOCKS proxies are not supported").translation(translateKey("stt_proxy_address"));
        STT_PROXY_ADDRESS = builder.define("STTProxyAddress", "");

        builder.comment("Reasoning effort sent to reasoning-capable models. "
                      + "OMIT sends no reasoning field at all; NONE disables reasoning where supported.")
                .translation(translateKey("reasoning_effort"));
        REASONING_EFFORT = builder.defineEnum("ReasoningEffort", ReasoningEffort.HIGH, EnumGetMethod.NAME_IGNORECASE);

        builder.comment("Upper bound on output tokens (max_completion_tokens). 0 means no limit is sent. "
                      + "Note that reasoning tokens are counted against this same budget, so a value that is too low "
                      + "can make the model spend everything on reasoning and return an empty reply.")
                .translation(translateKey("max_completion_tokens"));
        MAX_COMPLETION_TOKENS = builder.defineInRange("MaxCompletionTokens", 0, 0, Integer.MAX_VALUE);

        builder.comment("Sampling temperature for dialogue/roleplay LLM requests (player chat, self-talk, banter). "
                      + "Valid range is 0.0 to 2.0; any negative value (default -1.0) omits the temperature field so the provider default is used. "
                      + "Utility sub-agents (history summary, web search, grounded answers, auto-gen settings) do not send this value. "
                      + "Can be overridden per model in the LLM Site Editor.")
                .translation(translateKey("chat_temperature"));
        CHAT_TEMPERATURE = builder.defineInRange("ChatTemperature", TEMPERATURE_OMIT, TEMPERATURE_OMIT, TEMPERATURE_MAX);

        builder.comment("Whether to use OpenAI-compatible SSE streaming for LLM requests (resets timeout per received chunk and automatically falls back if a model rejects streaming)")
                .translation(translateKey("llm_streaming_enabled"));
        LLM_STREAMING_ENABLED = builder.define("LLMStreamingEnabled", true);

        builder.comment("Whether to show live rolling reasoning snippets in the maid's waiting chat bubble while streaming")
                .translation(translateKey("llm_show_reasoning_preview"));
        LLM_SHOW_REASONING_PREVIEW = builder.define("LLMShowReasoningPreview", true);

        builder.comment("Web search engine used for OpenRouter web search requests. "
                      + "AUTO uses native Google Search for Gemini models and OpenRouter's default auto routing for other models (falling back automatically if native search is rejected). "
                      + "NATIVE forces provider-native search on all OpenRouter models (with error fallback). "
                      + "EXA, PARALLEL, and FIRECRAWL pin that specific OpenRouter search backend.")
                .translation(translateKey("openrouter_web_search_engine"));
        OPEN_ROUTER_WEB_SEARCH_ENGINE = builder.defineEnum("OpenRouterWebSearchEngine", OpenRouterWebSearchEngine.AUTO, EnumGetMethod.NAME_IGNORECASE);

        builder.comment("How much of the player's inventory to include in each AI chat prompt context. "
                      + "NONE omits held items, armor, and inventory; "
                      + "BASIC includes held items and equipped armor; "
                      + "FULL also includes the rest of the player's inventory (item names and counts).")
                .translation(translateKey("user_inventory_context_mode"));
        USER_INVENTORY_CONTEXT_MODE = builder.defineEnum("UserInventoryContextMode", UserInventoryContextMode.BASIC, EnumGetMethod.NAME_IGNORECASE);

        builder.comment("Whether to enable maid autonomous self-talk (both periodic and reactive)")
                .translation(translateKey("self_talk_enabled"));
        SELF_TALK_ENABLED = builder.define("SelfTalkEnabled", true);

        builder.comment("When enabled, self-talk always uses each maid's main LLM site and model instead of her separate self-talk model selection")
                .translation(translateKey("self_talk_force_main_llm"));
        SELF_TALK_FORCE_MAIN_LLM = builder.define("SelfTalkForceMainLLM", false);

        builder.comment("Minimum interval in seconds between periodic self-talk triggers for a maid")
                .translation(translateKey("self_talk_min_interval_seconds"));
        SELF_TALK_MIN_INTERVAL_SECONDS = builder.defineInRange("SelfTalkMinIntervalSeconds", 300, 30, 3600);

        builder.comment("Maximum interval in seconds between periodic self-talk triggers for a maid")
                .translation(translateKey("self_talk_max_interval_seconds"));
        SELF_TALK_MAX_INTERVAL_SECONDS = builder.defineInRange("SelfTalkMaxIntervalSeconds", 600, 30, 7200);

        builder.comment("Per-maid cooldown in seconds between reactive self-talk triggers")
                .translation(translateKey("self_talk_reactive_cooldown_seconds"));
        SELF_TALK_REACTIVE_COOLDOWN_SECONDS = builder.defineInRange("SelfTalkReactiveCooldownSeconds", 60, 10, 3600);

        builder.comment("Global per-owner cooldown in seconds across all owned maids' self-talk triggers (0 disables)")
                .translation(translateKey("self_talk_owner_cooldown_seconds"));
        SELF_TALK_OWNER_COOLDOWN_SECONDS = builder.defineInRange("SelfTalkOwnerCooldownSeconds", 90, 0, 3600);

        builder.comment("Maximum distance in blocks from the owner within which a maid can trigger autonomous self-talk (periodic, reactive, and banter)")
                .translation(translateKey("self_talk_max_owner_distance"));
        SELF_TALK_MAX_OWNER_DISTANCE = builder.defineInRange("SelfTalkMaxOwnerDistance", 25, 1, 256);

        builder.comment("Whether nearby AI maids owned by the same player can initiate short maid-to-maid banter during self-talk")
                .translation(translateKey("self_talk_banter_enabled"));
        SELF_TALK_BANTER_ENABLED = builder.define("SelfTalkBanterEnabled", true);

        builder.comment("Whether maids can use safe interactive tools (approaching each other, sharing spare items, sitting, checking context) during maid-to-maid banter")
                .translation(translateKey("self_talk_banter_tools_enabled"));
        SELF_TALK_BANTER_TOOLS_ENABLED = builder.define("SelfTalkBanterToolsEnabled", true);

        builder.comment("Percentage chance (0-100) for a periodic self-talk trigger to become maid-to-maid banter when an eligible nearby maid is present")
                .translation(translateKey("self_talk_banter_chance"));
        SELF_TALK_BANTER_CHANCE = builder.defineInRange("SelfTalkBanterChance", 45, 0, 100);

        builder.pop();
    }

    private static String translateKey(String key) {
        return TRANSLATE_KEY + "." + key;
    }

    public static int getMaidHistoryCompressTokenLimit() {
        return MAID_HISTORY_COMPRESS_TOKEN_LIMIT.get() * TOKEN_LIMIT_K_UNIT;
    }

    public static ReasoningEffort getReasoningEffort() {
        return REASONING_EFFORT.get();
    }

    /**
     * @return 输出 token 上限；0 表示不发送该参数，交由服务端默认
     */
    public static int getMaxCompletionTokens() {
        return MAX_COMPLETION_TOKENS.get();
    }

    @Nullable
    public static Double getChatTemperature() {
        double value = CHAT_TEMPERATURE.get();
        if (!Double.isFinite(value) || value < TEMPERATURE_MIN) {
            return null;
        }
        double clamped = Math.min(TEMPERATURE_MAX, value);
        return clamped == 0.0 ? 0.0 : clamped;
    }

    public static boolean isLLMStreamingEnabled() {
        return LLM_STREAMING_ENABLED.get();
    }

    public static boolean isLLMShowReasoningPreview() {
        return LLM_SHOW_REASONING_PREVIEW.get();
    }

    public static OpenRouterWebSearchEngine getOpenRouterWebSearchEngine() {
        return OPEN_ROUTER_WEB_SEARCH_ENGINE.get();
    }

    public static UserInventoryContextMode getUserInventoryContextMode() {
        return USER_INVENTORY_CONTEXT_MODE.get();
    }
}
