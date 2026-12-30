package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.Role;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ToolCall;
import com.google.common.collect.Lists;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.List;

public class ChatCompletion {
    @SerializedName("model")
    private String model = "";

    @SerializedName("messages")
    private List<ChatMessage> messages = Lists.newArrayList();

    @SerializedName("tools")
    private List<Tool> tools = null;

    /**
     * 默认不发送。{@code {"type":"text"}} 是服务端的默认值，显式发送等于重复声明，
     * 而部分网关会把它计入缓存键，反而降低提示词缓存命中率，故仅在需要 JSON 模式时才设置。
     */
    @SerializedName("response_format")
    private ResponseFormat responseFormat = null;

    /**
     * 部分国内模型会添加此此段，故需要兼容
     */
    @SerializedName("thinking")
    private Thinking thinking = null;

    /**
     * OpenAI 旧式的顶层字符串，仅适用于原生 OpenAI 风格端点
     */
    @SerializedName("reasoning_effort")
    private String reasoningEffort = null;

    /**
     * OpenRouter 文档化的统一 reasoning 对象，适用于声明支持该形式的站点
     */
    @SerializedName("reasoning")
    private Reasoning reasoning = null;

    /**
     * 输出 token 上限。注意 reasoning token 也计入此预算，
     * 上限过低会导致模型把预算全部用于推理，返回 finish_reason=length 且 content 为空。
     */
    @SerializedName("max_completion_tokens")
    private Integer maxCompletionTokens = null;

    /**
     * 采样温度（0.0 ~ 2.0）。默认不发送，由模型服务端使用自身默认值。
     */
    @SerializedName("temperature")
    private Double temperature = null;

    /**
     * OpenAI / 兼容网关的联网搜索选项
     */
    @SerializedName("web_search_options")
    private JsonObject webSearchOptions = null;

    /**
     * OpenRouter 的插件列表（如 {@code [{"id": "web"}]}）
     */
    @SerializedName("plugins")
    private JsonArray plugins = null;

    /**
     * 阿里云百炼（DashScope）兼容模式的联网搜索开关
     */
    @SerializedName("enable_search")
    private Boolean enableSearch = null;

    /**
     * xAI Grok 的联网搜索参数
     */
    @SerializedName("search_parameters")
    private JsonObject searchParameters = null;

    @SerializedName("stream")
    private Boolean stream = null;

    @SerializedName("stream_options")
    private StreamOptions streamOptions = null;

    public static ChatCompletion create() {
        return new ChatCompletion();
    }

    public ChatCompletion model(String model) {
        this.model = model;
        return this;
    }

    public ChatCompletion systemChat(String message) {
        this.messages.add(ChatMessage.systemChat(message));
        return this;
    }

    public ChatCompletion userChat(String message) {
        this.messages.add(ChatMessage.userChat(message));
        return this;
    }

    public ChatCompletion assistantChat(String message) {
        this.messages.add(ChatMessage.assistantChat(message));
        return this;
    }

    public ChatCompletion assistantChat(String message, List<ToolCall> toolCalls) {
        this.messages.add(ChatMessage.assistantChat(message, toolCalls));
        return this;
    }

    public ChatCompletion assistantChat(String message, @Nullable List<ToolCall> toolCalls,
                                        @Nullable String reasoningContent, @Nullable JsonElement extraContent) {
        return this.assistantChat(message, toolCalls, reasoningContent, extraContent, null);
    }

    public ChatCompletion assistantChat(String message, @Nullable List<ToolCall> toolCalls,
                                        @Nullable String reasoningContent, @Nullable JsonElement extraContent,
                                        @Nullable JsonElement reasoningDetails) {
        this.messages.add(ChatMessage.assistantChat(message, toolCalls, reasoningContent, extraContent, reasoningDetails));
        return this;
    }

    public ChatCompletion toolChat(String message, String toolCallId) {
        this.messages.add(ChatMessage.toolChat(message, toolCallId));
        return this;
    }

    public ChatCompletion developerChat(String message) {
        this.messages.add(ChatMessage.developerChat(message));
        return this;
    }

    public ChatCompletion addTool(Tool tool) {
        if (this.tools == null) {
            this.tools = Lists.newArrayList();
        }
        this.tools.add(tool);
        return this;
    }

    public ChatCompletion disableThinking() {
        this.thinking = Thinking.disabled();
        return this;
    }

    public ChatCompletion setThinking(Thinking thinking) {
        this.thinking = thinking;
        return this;
    }

    /**
     * 部分站点（比如 MiniMax）不支持多个 system / developer 消息，需要将头部的多条消息合并成一个消息发送
     */
    public ChatCompletion mergeSystemMessages() {
        boolean continuous = true;
        List<ChatMessage> copy = Lists.newArrayList();

        // 获取头部的 system / developer 消息
        for (ChatMessage msg : this.messages) {
            String role = msg.getRole();
            if (continuous && (Role.SYSTEM.getId().equals(role) || Role.DEVELOPER.getId().equals(role))) {
                // 如果没有消息，那么加入
                if (copy.isEmpty()) {
                    copy.add(msg);
                } else {
                    // 如果有消息了，那么合并到第一个消息中（保留首条消息的角色）
                    ChatMessage first = copy.get(0);
                    String mergedContent = first.getContent() + "\n" + msg.getContent();
                    first = Role.DEVELOPER.getId().equals(first.getRole())
                            ? ChatMessage.developerChat(mergedContent)
                            : ChatMessage.systemChat(mergedContent);
                    copy.set(0, first);
                }
            } else {
                continuous = false;
                copy.add(msg);
            }
        }

        this.messages = copy;
        return this;
    }

    public ChatCompletion setResponseFormat(ResponseFormat responseFormat) {
        this.responseFormat = responseFormat;
        return this;
    }

    public ChatCompletion setReasoningEffort(String effort) {
        this.reasoningEffort = effort;
        return this;
    }

    /**
     * 设置统一的 reasoning 对象，与 {@link #setReasoningEffort(String)} 互斥，不要同时发送
     */
    public ChatCompletion setReasoning(Reasoning reasoning) {
        this.reasoning = reasoning;
        return this;
    }

    public ChatCompletion setMaxCompletionTokens(int maxCompletionTokens) {
        this.maxCompletionTokens = maxCompletionTokens;
        return this;
    }

    public ChatCompletion setTemperature(@Nullable Double temperature) {
        this.temperature = temperature;
        return this;
    }

    public ChatCompletion enableOpenAIWebSearch() {
        this.webSearchOptions = new JsonObject();
        return this;
    }

    public ChatCompletion enableOpenRouterWebSearch() {
        return this.enableOpenRouterWebSearch(null);
    }

    public ChatCompletion enableOpenRouterWebSearch(@Nullable String engine) {
        JsonArray arr = new JsonArray();
        JsonObject plugin = new JsonObject();
        plugin.addProperty("id", "web");
        if (StringUtils.isNotBlank(engine)) {
            plugin.addProperty("engine", engine);
        }
        arr.add(plugin);
        this.plugins = arr;
        return this;
    }

    public ChatCompletion setEnableSearch(boolean enableSearch) {
        this.enableSearch = enableSearch;
        return this;
    }

    public ChatCompletion enableGrokWebSearch() {
        JsonObject params = new JsonObject();
        params.addProperty("mode", "on");
        this.searchParameters = params;
        return this;
    }

    public ChatCompletion setStream(boolean stream, boolean includeUsage) {
        this.stream = stream;
        this.streamOptions = (stream && includeUsage) ? new StreamOptions(true) : null;
        return this;
    }

    public static class StreamOptions {
        @SerializedName("include_usage")
        private final boolean includeUsage;

        public StreamOptions(boolean includeUsage) {
            this.includeUsage = includeUsage;
        }
    }
}