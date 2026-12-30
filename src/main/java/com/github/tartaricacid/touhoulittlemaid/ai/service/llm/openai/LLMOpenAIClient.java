package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;


import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ToolRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.AutoGenSettingCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.response.ResponseChat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ErrorCode;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ResponseCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.FunctionTool;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.ClientSideLLMRequests;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.DefaultLLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.Role;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.ChatCompletion;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.Reasoning;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.Thinking;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ChatCompletionResponse;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Choice;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Message;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Usage;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.OpenRouterWebSearchEngine;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.google.common.net.HttpHeaders;
import com.google.common.net.MediaType;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.apache.commons.lang3.StringUtils;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.ReasoningEffort;

import javax.annotation.Nullable;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public class LLMOpenAIClient implements LLMClient {
    /**
     * 与客户端侧执行器对齐的单次请求超时上限（600 秒）。
     */
    protected static final Duration MAX_TIMEOUT = Duration.ofSeconds(600);
    private static final long RETRY_DELAY_SECONDS = 5L;
    private static final Pattern CONTROL_WHITESPACE_PATTERN = Pattern.compile("[\\r\\n\\t]+");
    private static final Pattern MULTI_SPACE_PATTERN = Pattern.compile(" {2,}");
    private static final Set<String> STREAM_OPTIONS_UNSUPPORTED = ConcurrentHashMap.newKeySet();
    private static final Set<String> STREAMING_UNSUPPORTED = ConcurrentHashMap.newKeySet();
    private static final Set<String> OPENROUTER_NATIVE_SEARCH_UNSUPPORTED = ConcurrentHashMap.newKeySet();
    private static final Set<String> TEMPERATURE_UNSUPPORTED = ConcurrentHashMap.newKeySet();
    private static final List<String> TEMPERATURE_REJECTION_INDICATORS = List.of(
            "unsupported",
            "not support",
            "does not support",
            "not allowed",
            "only",
            "invalid",
            "must be",
            "cannot",
            "can't",
            "may only",
            "should be",
            "out of range",
            "between",
            "less than",
            "greater than",
            "expected",
            "rejected",
            "forbidden",
            "unknown field",
            "unrecognized",
            "unexpected",
            "\"param\":\"temperature\"",
            "\"param\": \"temperature\"",
            "thinking"
    );

    protected final HttpClient httpClient;
    protected final LLMOpenAISite site;

    public LLMOpenAIClient(HttpClient httpClient, LLMOpenAISite site) {
        this.httpClient = httpClient;
        this.site = site;
    }

    @Override
    public void chat(LLMCallback callback) {
        EntityMaid maid = callback.getMaid();

        // 模型站点信息获取
        URI url = URI.create(this.site.url());
        String apiKey = this.site.secretKey();
        String model = callback.resolveEffectiveModel(this.site, maid.getAiChatManager().getLLMModel());
        callback.onRequestDispatched(this.site.id(), model);
        boolean isReasoningModel = this.site.isReasoningModel(model);

        // 构建对话
        // 不再显式发送 response_format：{"type":"text"} 是服务端默认值，显式声明会被部分网关
        // 计入缓存键，反而降低提示词缓存命中率
        ChatCompletion chatCompletion = ChatCompletion.create().model(model);

        // 添加额外参数
        chatCompletion = this.extraArgs(chatCompletion, model, isReasoningModel, callback.isSubagent());

        // 输出上限，0 表示不设置（交由服务端默认）
        int maxCompletionTokens = AIConfig.getMaxCompletionTokens();
        if (maxCompletionTokens > 0) {
            chatCompletion.setMaxCompletionTokens(maxCompletionTokens);
        }

        boolean allowClientTemperature = this.applyTemperature(chatCompletion, model, callback);

        boolean supportsReasoningDetails = this.supportsReasoningDetails();

        // 添加消息
        for (LLMMessage message : callback.getMessages()) {
            if (message.role() == Role.USER) {
                chatCompletion.userChat(message.message());
            } else if (message.role() == Role.ASSISTANT) {
                chatCompletion.assistantChat(
                        message.message(),
                        message.toolCalls(),
                        message.reasoningContent(),
                        message.extraContent(),
                        supportsReasoningDetails ? message.reasoningDetails() : null
                );
            } else if (message.role() == Role.SYSTEM) {
                // 仅原生 OpenAI 推理模型使用 developer 角色；
                // Player2、OpenRouter 及其他兼容网关/模型在收到 developer 角色时常会报 400/500 错误
                if (isReasoningModel && this.isNativeOpenAISite()) {
                    chatCompletion.developerChat(message.message());
                } else {
                    chatCompletion.systemChat(message.message());
                }
            } else if (message.role() == Role.TOOL) {
                chatCompletion.toolChat(message.message(), message.toolCallId());
            }
        }

        // 添加所有 tools
        if (callback.needAddTools) {
            for (var entry : ToolRegister.getAllTools().entrySet()) {
                String toolId = entry.getKey();
                ITool<?> tool = entry.getValue();

                if (tool == null || !callback.allowTool(toolId) || !tool.trigger(maid, chatCompletion)) {
                    continue;
                }

                String summary = tool.summary(maid);
                ObjectParameter root = ObjectParameter.create();
                Parameter parameter = tool.parameters(root, maid);
                chatCompletion.addTool(FunctionTool.create()
                        .setName(toolId)
                        .setDescription(summary)
                        .setParameters(parameter)
                        .build()
                );
            }
        }

        if (callback.needWebSearch()) {
            this.applyWebSearch(chatCompletion, model, callback);
        } else {
            callback.markRequestOpenRouterNativeWebSearch(false);
        }

        // 如果是 minimax 站点，它不支持输入多个 system 消息，所以需要将 system 消息合并到一起
        // https://github.com/MiniMax-AI/MiniMax-M2/issues/51#issuecomment-3570551456
        if (this.site.id().equals(DefaultLLMSite.MINIMAX.id())) {
            chatCompletion.mergeSystemMessages();
        }

        String cacheKey = streamCacheKey(this.site.id(), model);
        boolean useStreaming = AIConfig.isLLMStreamingEnabled()
                               && !callback.isStreamingDisabledForAttempt()
                               && !STREAMING_UNSUPPORTED.contains(cacheKey);
        boolean includeUsage = useStreaming && !STREAM_OPTIONS_UNSUPPORTED.contains(cacheKey);
        if (useStreaming) {
            chatCompletion.setStream(true, includeUsage);
        }
        callback.markRequestStreamingState(useStreaming, includeUsage);

        String requestBody = GSON.toJson(chatCompletion);
        if (TouhouLittleMaid.DEBUG) {
            TouhouLittleMaid.LOGGER.info("LLM request: {}", requestBody);
        }

        // client_side 站点（例如 Player2）的地址指向玩家本机，服务端无法访问，
        // 因此把请求交给女仆主人所在的客户端执行，响应回来后再由服务端解析
        if (this.site.clientSide()) {
            if (maid.getOwner() instanceof ServerPlayer owner) {
                // 这条日志是排查"请求到底走了服务端还是客户端"的唯一线索：
                // 生产环境下 DEBUG 为 false，其余请求内容都不会被打印
                TouhouLittleMaid.LOGGER.info(
                        "Dispatching LLM request to the client of {} for site {} (maid {})",
                        owner.getScoreboardName(), this.site.id(), maid.getId());
                ClientSideLLMRequests.dispatch(owner, this.site.id(), requestBody, useStreaming, allowClientTemperature, callback, this);
                return;
            }
            // 没有在线的主人可以代劳，退回服务端直接请求。
            // 集成服务器（单人 / LAN 主机）上 127.0.0.1 正是玩家本机，因此仍然可用；
            // 专用服务器上通常会连接失败并如实报错，这是预期行为。
            TouhouLittleMaid.LOGGER.info(
                    "No online owner to run the client-side request for site {}; attempting a server-side request instead",
                    this.site.id());
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .header(HttpHeaders.CONTENT_TYPE, MediaType.JSON_UTF_8.toString())
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .uri(url);
        if (useStreaming) {
            builder.header(HttpHeaders.ACCEPT, "text/event-stream");
        } else {
            builder.timeout(MAX_TIMEOUT);
        }
        if (StringUtils.isNotBlank(apiKey)) {
            builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
        }

        this.site.headers().forEach(builder::header);
        HttpRequest httpRequest = builder.build();
        if (useStreaming) {
            boolean trackPreview = !callback.isSubagent() && AIConfig.isLLMShowReasoningPreview();
            OpenAIStreamingHttp.StreamListener listener = trackPreview ? new OpenAIStreamingHttp.StreamListener() {
                @Override
                public void onReasoningSnippet(String snippet) {
                    callback.updateReasoningPreview(snippet);
                }
            } : null;
            OpenAIStreamingHttp.sendAsync(
                    httpClient,
                    httpRequest,
                    OpenAIStreamingHttp.DEFAULT_IDLE_TIMEOUT,
                    OpenAIStreamingHttp.MAX_TOTAL_DURATION,
                    trackPreview,
                    listener,
                    () -> this.shouldStopChat(maid) || callback.isFinished()
            ).whenComplete((streamResult, throwable) -> {
                if (throwable != null) {
                    Throwable cause = throwable instanceof CompletionException && throwable.getCause() != null
                            ? throwable.getCause()
                            : throwable;
                    if (cause instanceof CancellationException && (this.shouldStopChat(maid) || callback.isFinished())) {
                        return;
                    }
                    this.handleResult(callback, 0, null, cause, httpRequest);
                    return;
                }
                if (streamResult.wasSse()
                    && !streamResult.sawDataChunk()
                    && streamResult.statusCode() >= 200
                    && streamResult.statusCode() < 300) {
                    this.handleResult(callback, 200, "", null, httpRequest);
                    return;
                }
                this.handleResult(callback, streamResult.statusCode(), streamResult.body(), null, httpRequest);
            });
        } else {
            httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .whenComplete((response, throwable) ->
                            handle(callback, response, throwable, httpRequest));
        }
    }

    /**
     * 用于添加额外的参数，主要用于一些非标准 OpenAI API 模型的额外参数添加
     */
    protected ChatCompletion extraArgs(ChatCompletion chatCompletion, String model) {
        return this.extraArgs(chatCompletion, model, this.site.isReasoningModel(model), false);
    }

    protected ChatCompletion extraArgs(ChatCompletion chatCompletion, String model, boolean isReasoningModel, boolean isSubagent) {
        String effort = this.resolveReasoningEffort(model);

        // 三种形式互斥，只发其中一种。同时发送会让部分网关（如 OpenRouter）返回 400。
        // 站点通过 has_thinking_field / uses_reasoning_object 声明自己接受哪种形式。
        if (this.site.hasThinkingField()) {
            if (!isReasoningModel || effort == null) {
                return chatCompletion;
            }
            return ReasoningEffort.NONE.wire().equals(effort)
                    ? chatCompletion.disableThinking()
                    : chatCompletion.setThinking(Thinking.enabled());
        }

        if ((!isReasoningModel && !isGpt56Model(model)) || effort == null) {
            return chatCompletion;
        }
        if (this.site.usesReasoningObject()) {
            return chatCompletion.setReasoning(Reasoning.effort(effort));
        }
        return chatCompletion.setReasoningEffort(effort);
    }

    protected boolean supportsReasoningDetails() {
        if (this.site.usesReasoningObject()) {
            return true;
        }
        String url = this.site.url();
        return url != null && url.toLowerCase(Locale.ROOT).contains("openrouter.ai");
    }

    protected boolean isNativeOpenAISite() {
        if (this.site.id().equalsIgnoreCase(LLMOpenAISite.API_TYPE)) {
            return true;
        }
        String url = this.site.url();
        return url != null && url.toLowerCase(Locale.ROOT).contains("api.openai.com");
    }

    protected static boolean isGpt56Model(@Nullable String model) {
        if (model == null) {
            return false;
        }
        String normalized = model.toLowerCase(Locale.ROOT);
        return normalized.startsWith("gpt-5.6") || normalized.contains("/gpt-5.6");
    }

    /**
     * 解析本次请求应当使用的 reasoning 档位。
     *
     * @return 档位字符串；返回 null 表示完全不发送该参数（配置为 OMIT）
     */
    @Nullable
    protected String resolveReasoningEffort(@Nullable String model) {
        // Hard platform constraint, not a preference: GPT-5.6 with function tools over
        // /v1/chat/completions accepts reasoning_effort = "none" and nothing else.
        if (isGpt56Model(model)) {
            return "none";
        }

        ReasoningEffort effort = AIConfig.getReasoningEffort();
        if (effort == ReasoningEffort.OMIT) {
            return null;
        }
        return effort.wire();
    }

    public static double normalizeTemperature(double value) {
        double clamped = Math.max(AIConfig.TEMPERATURE_MIN, Math.min(AIConfig.TEMPERATURE_MAX, value));
        return clamped == 0.0 ? 0.0 : clamped;
    }

    public static boolean isTemperatureRejection(int statusCode, @Nullable String body) {
        if ((statusCode != 400 && statusCode != 422) || body == null) {
            return false;
        }
        String lower = body.toLowerCase(Locale.ROOT);
        if (!lower.contains("temperature")) {
            return false;
        }
        for (String indicator : TEMPERATURE_REJECTION_INDICATORS) {
            if (lower.contains(indicator)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    protected Double getGlobalChatTemperature() {
        return AIConfig.getChatTemperature();
    }

    @Nullable
    protected Double resolveTemperature(@Nullable String model, boolean allowTemperature) {
        if (!allowTemperature) {
            return null;
        }
        Double modelOverride = model == null ? null : this.site.getModelTemperature(model);
        if (modelOverride != null) {
            return modelOverride < AIConfig.TEMPERATURE_MIN ? null : normalizeTemperature(modelOverride);
        }
        Double global = this.getGlobalChatTemperature();
        if (global == null || !Double.isFinite(global) || global < AIConfig.TEMPERATURE_MIN) {
            return null;
        }
        return normalizeTemperature(global);
    }

    protected boolean applyTemperature(ChatCompletion chatCompletion, String model, LLMCallback callback) {
        Double resolved = this.resolveTemperature(model, callback.allowTemperature());
        if (resolved == null) {
            callback.markRequestTemperatureState(null, null);
            return callback.allowTemperature() && !callback.isTemperatureDisabledForAttempt();
        }
        String cacheKey = this.temperatureCacheKey(model, resolved);
        if (callback.isTemperatureDisabledForAttempt() || TEMPERATURE_UNSUPPORTED.contains(cacheKey)) {
            callback.markRequestTemperatureState(null, null);
            return false;
        }
        chatCompletion.setTemperature(resolved);
        callback.markRequestTemperatureState(resolved, cacheKey);
        return true;
    }

    private String temperatureCacheKey(@Nullable String model, double temperature) {
        String effectiveReasoningKey = (this.site.isReasoningModel(model) || isGpt56Model(model))
                ? StringUtils.defaultString(this.resolveReasoningEffort(model), "omit")
                : "";
        return StringUtils.defaultString(this.site.id()).toLowerCase(Locale.ROOT)
               + "\0"
               + StringUtils.defaultString(model).toLowerCase(Locale.ROOT)
               + "\0"
               + effectiveReasoningKey.toLowerCase(Locale.ROOT)
               + "\0"
               + Double.doubleToLongBits(temperature);
    }

    protected OpenRouterWebSearchEngine getOpenRouterWebSearchEngine() {
        return AIConfig.getOpenRouterWebSearchEngine();
    }

    protected void applyWebSearch(ChatCompletion chatCompletion, String model, LLMCallback callback) {
        WebSearchProvider provider = WebSearchProvider.fromSite(this.site);
        if (provider == WebSearchProvider.OPEN_ROUTER) {
            String engine = this.resolveOpenRouterWebSearchEngine(model, callback);
            callback.markRequestOpenRouterNativeWebSearch(engine != null && engine.equals(OpenRouterWebSearchEngine.NATIVE.wire()));
            provider.apply(chatCompletion, model, engine);
        } else {
            callback.markRequestOpenRouterNativeWebSearch(false);
            provider.apply(chatCompletion);
        }
    }

    @Nullable
    protected String resolveOpenRouterWebSearchEngine(String model, LLMCallback callback) {
        OpenRouterWebSearchEngine configured = this.getOpenRouterWebSearchEngine();
        if (configured == null) {
            configured = OpenRouterWebSearchEngine.AUTO;
        }
        if (configured == OpenRouterWebSearchEngine.EXA
            || configured == OpenRouterWebSearchEngine.PARALLEL
            || configured == OpenRouterWebSearchEngine.FIRECRAWL) {
            return configured.wire();
        }
        boolean wantNative = configured == OpenRouterWebSearchEngine.NATIVE
                             || WebSearchProvider.prefersOpenRouterNativeEngine(model);
        if (!wantNative) {
            return null;
        }
        String cacheKey = streamCacheKey(this.site.id(), model);
        if (callback.isOpenRouterNativeWebSearchDisabledForAttempt()
            || OPENROUTER_NATIVE_SEARCH_UNSUPPORTED.contains(cacheKey)) {
            return null;
        }
        return OpenRouterWebSearchEngine.NATIVE.wire();
    }

    protected void handle(LLMCallback callback, HttpResponse<String> response, Throwable throwable, HttpRequest request) {
        if (throwable != null) {
            this.handleResult(callback, 0, null, throwable, request);
            return;
        }
        this.handleResult(callback, response.statusCode(), response.body(), null, request);
    }

    /**
     * 处理一次已完成的请求，与传输方式无关。
     * <p>
     * 无论是本进程直接发起的 HTTP 请求，还是由玩家客户端代为执行后回传的响应，
     * 都汇聚到这里，共用同一套解析、工具调用、历史写入与 token 统计逻辑。
     *
     * @param request 由客户端代为执行时没有对应的本地请求，可为 null
     */
    public void handleResult(LLMCallback callback, int statusCode, @Nullable String body,
                                @Nullable Throwable throwable, @Nullable HttpRequest request) {
        EntityMaid maid = callback.getMaid();
        if (maid != null && maid.level.getServer() != null && !maid.level.getServer().isSameThread()) {
            maid.level.getServer().execute(() -> this.handleResult(callback, statusCode, body, throwable, request));
            return;
        }

        // 优先检查女仆是否存在
        if (this.shouldStopChat(maid)) {
            callback.markFinished();
            callback.getChatManager().getHistorySummaryManager().stopHistorySummary();
            callback.getChatManager().endChat();
            return;
        }

        if (throwable == null && callback.wasLastRequestStreaming()) {
            String currentModel = callback.resolveEffectiveModel(this.site, callback.getChatManager().getLLMModel());
            String cacheKey = streamCacheKey(this.site.id(), currentModel);
            if (statusCode < 200 || statusCode >= 300) {
                if (callback.wasLastRequestStreamOptions()
                    && OpenAIStreamingHttp.isStreamOptionsRejection(statusCode, body)) {
                    STREAM_OPTIONS_UNSUPPORTED.add(cacheKey);
                    TouhouLittleMaid.LOGGER.warn(
                            "LLM endpoint {}/{} rejected stream_options; retrying streaming without include_usage",
                            this.site.id(), currentModel);
                    this.chat(callback);
                    return;
                }
                if (OpenAIStreamingHttp.isStreamingRejection(statusCode, body)) {
                    this.disableStreamingAndRetry(callback, formatHttpFailureReason(statusCode, body));
                    return;
                }
            } else if (StringUtils.isBlank(body)) {
                this.disableStreamingAndRetry(callback, "empty SSE stream");
                return;
            }
        }

        if (throwable == null
            && callback.needWebSearch()
            && callback.wasLastRequestOpenRouterNativeWebSearch()
            && isOpenRouterNativeWebSearchFallbackStatus(statusCode)) {
            String currentModel = callback.resolveEffectiveModel(this.site, callback.getChatManager().getLLMModel());
            callback.disableOpenRouterNativeWebSearchForAttempt();
            TouhouLittleMaid.LOGGER.warn(
                    "OpenRouter web search on {}/{} rejected native engine ({}); retrying with OpenRouter default web search",
                    this.site.id(), currentModel, formatHttpFailureReason(statusCode, body));
            this.chat(callback);
            return;
        }

        if (throwable == null
            && !callback.isTemperatureDisabledForAttempt()
            && (callback.wasLastRequestTemperatureSent() || (this.site.clientSide() && callback.allowTemperature()))
            && isTemperatureRejection(statusCode, body)) {
            this.disableTemperatureAndRetry(callback, formatHttpFailureReason(statusCode, body));
            return;
        }

        if (throwable != null) {
            String reason = StringUtils.isNotBlank(throwable.getMessage())
                    ? throwable.getMessage()
                    : throwable.getClass().getSimpleName();
            if (this.tryFallbackModel(callback, "network error: " + reason)) {
                return;
            }
        } else if (statusCode < 200 || statusCode >= 300) {
            String reason = formatHttpFailureReason(statusCode, body);
            if (isRetryThenFallbackStatus(statusCode)) {
                if (this.tryRetryOrFallback(callback, reason)) {
                    return;
                }
            } else if (isImmediateFallbackStatus(statusCode) || statusCode >= 400) {
                if (this.tryFallbackModel(callback, reason)) {
                    return;
                }
            }
        }

        this.<ChatCompletionResponse>handleResponse(callback, statusCode, body, throwable, request, chat -> {
            if (TouhouLittleMaid.DEBUG) {
                TouhouLittleMaid.LOGGER.info("LLM response: {}", GSON.toJson(chat));
            }

            Usage usage = chat.getUsage();
            Choice firstChoiceRef = chat.getFirstChoiceRef();
            String effectiveModel = callback.resolveEffectiveModel(this.site, callback.getChatManager().getLLMModel());
            String finishReason = firstChoiceRef == null ? null : firstChoiceRef.getFinishReason();
            callback.onResponseMetadata(this.site.id(), effectiveModel, finishReason, usage);

            if (usage != null) {
                // TOKEN 计数
                int totalTokens = usage.getTotalTokens();
                if (totalTokens > 0 && callback.shouldCacheTokenUsage()) {
                    callback.getMaid().getAiChatManager().setLastChatTokenUsage(totalTokens);
                }
                this.logUsage(usage);
                if (totalTokens > 0 && callback.getMaid().getOwner() instanceof ServerPlayer serverPlayer) {
                    var tokensData = serverPlayer.getData(InitDataAttachment.CHAT_TOKENS);
                    tokensData.add(totalTokens);
                    int tokenCount = tokensData.get();

                    // 如果此时 token 超过配置，那么就触发回调失败
                    int tokenLimit = AIConfig.MAX_TOKENS_PER_PLAYER.get();
                    if (tokenCount > tokenLimit) {
                        String message = "Token Limit Exceeded: %d tokens used, limit is %d".formatted(tokenCount, tokenLimit);
                        callback.onFailure(request, new Throwable(message), ErrorCode.CHAT_TOKEN_LIMIT_EXCEEDED);
                        return;
                    }
                }
            }

            Message firstChoice = firstChoiceRef == null ? null : firstChoiceRef.getMessage();
            if (firstChoice == null) {
                String detail = extractErrorDetail(body);
                String reason = StringUtils.isNotBlank(detail) ? detail : "empty choices in response";
                if (this.tryFallbackModel(callback, reason)) {
                    return;
                }
                String message = "No Choice Found: %s".formatted(body);
                callback.onFailure(request, new Throwable(message), ErrorCode.CHAT_CHOICE_IS_EMPTY);
                return;
            }
            if (callback.needWebSearch()
                && callback.isOpenRouterNativeWebSearchDisabledForAttempt()
                && !callback.wasLastRequestOpenRouterNativeWebSearch()
                && !"error".equals(finishReason)
                && (firstChoice.hasToolCall() || StringUtils.isNotBlank(firstChoice.getContent()))) {
                OPENROUTER_NATIVE_SEARCH_UNSUPPORTED.add(streamCacheKey(this.site.id(), effectiveModel));
            }
            if (callback.isTemperatureDisabledForAttempt()
                && !callback.wasLastRequestTemperatureSent()
                && !"error".equals(finishReason)
                && (firstChoice.hasToolCall() || StringUtils.isNotBlank(firstChoice.getContent()))) {
                String rejectedKey = callback.getRejectedTemperatureCacheKey();
                if (StringUtils.isNotBlank(rejectedKey)) {
                    TEMPERATURE_UNSUPPORTED.add(rejectedKey);
                }
            }
            if (firstChoice.hasToolCall()) {
                callback.onFunctionCall(firstChoice, this);
            } else {
                this.onTextCall(callback, firstChoice, firstChoiceRef.getFinishReason(), body);
            }
            if (callback instanceof AutoGenSettingCallback) {
                callback.getChatManager().endChat();
            }
        }, ChatCompletionResponse.class);
    }

    /**
     * 记录 token 构成，便于排查缓存命中率与 reasoning 档位带来的成本。
     */
    private void logUsage(Usage usage) {
        if (!TouhouLittleMaid.DEBUG) {
            return;
        }
        TouhouLittleMaid.LOGGER.info("LLM token usage: prompt={}, completion={}, reasoning={}, cached={}, total={}",
                usage.getPromptTokens(), usage.getCompletionTokens(), usage.getReasoningTokens(),
                usage.getCachedTokens(), usage.getTotalTokens());
    }

    /**
     * @param finishReason 服务端给出的结束原因，{@code length} 表示输出被 max_completion_tokens 截断
     */
    protected void onTextCall(ResponseCallback<ResponseChat> callback, Message firstChoice, @Nullable String finishReason) {
        this.onTextCall(callback, firstChoice, finishReason, null);
    }

    protected void onTextCall(ResponseCallback<ResponseChat> callback, Message firstChoice,
                              @Nullable String finishReason, @Nullable String rawBody) {
        String content = firstChoice.getContent();
        if (StringUtils.isBlank(content)) {
            // 网关层失败、预算被截断、只出思维链、真空回复是四种不同的问题，分开报错便于定位
            if ("error".equals(finishReason)) {
                String detail = extractErrorDetail(rawBody);
                String reason = StringUtils.isNotBlank(detail)
                        ? "provider error: " + detail
                        : "provider error (finish_reason=error)";
                if (callback instanceof LLMCallback llmCallback
                    && this.tryRetryOrFallback(llmCallback, reason)) {
                    return;
                }
                // OpenRouter 等网关会用 HTTP 200 + finish_reason=error + usage 全 0 表达上游失败，
                // 这既不是模型的问题也不是提示词的问题，通常是暂时性的，重试即可
                String message = "Provider returned a body-level error "
                        + "(HTTP 200, finish_reason=error, zero usage). This is usually upstream and transient; retry the message.";
                TouhouLittleMaid.LOGGER.warn(message);
                callback.onFailure(null, new IllegalStateException(message), ErrorCode.LLM_PROVIDER_ERROR);
                return;
            }
            if ("length".equals(finishReason)) {
                String message = "LLM returned no visible content with finish_reason=length. "
                        + "The output budget was consumed, most likely by reasoning tokens. "
                        + "Raise MaxCompletionTokens or lower ReasoningEffort.";
                TouhouLittleMaid.LOGGER.warn(message);
                callback.onFailure(null, new IllegalStateException(message), ErrorCode.CHAT_TEXT_IS_EMPTY);
                return;
            }
            if (firstChoice.hasReasoningOutput()) {
                String message = "LLM returned reasoning but no visible content. "
                        + "The model may need a higher MaxCompletionTokens budget.";
                TouhouLittleMaid.LOGGER.warn(message);
                callback.onFailure(null, new IllegalStateException(message), ErrorCode.CHAT_TEXT_IS_EMPTY);
                return;
            }
            callback.onFailure(null, new IllegalStateException("LLM returned an empty response"), ErrorCode.CHAT_TEXT_IS_EMPTY);
            return;
        }
        boolean parseAsDialogue = !(callback instanceof LLMCallback llmCallback) || llmCallback.parseResponseAsDialogue();
        callback.onSuccess(parseAsDialogue ? new ResponseChat(content) : ResponseChat.raw(content));
    }

    private static boolean isRetryThenFallbackStatus(int statusCode) {
        return statusCode == 502 || statusCode == 503 || statusCode == 504 || statusCode == 529;
    }

    private static boolean isImmediateFallbackStatus(int statusCode) {
        return statusCode == 400 || statusCode == 401 || statusCode == 402
               || statusCode == 403 || statusCode == 404 || statusCode == 420
               || statusCode == 422 || statusCode == 429 || statusCode == 500;
    }

    private static boolean isOpenRouterNativeWebSearchFallbackStatus(int statusCode) {
        return statusCode == 400 || statusCode == 404 || statusCode == 422;
    }

    public boolean tryClientSideFallback(LLMCallback callback, String reason) {
        EntityMaid maid = callback.getMaid();
        if (maid != null && maid.level.getServer() != null && !maid.level.getServer().isSameThread()) {
            maid.level.getServer().execute(() -> {
                if (!this.tryFallbackModel(callback, reason)) {
                    callback.onFailure(null, new Throwable(reason), ErrorCode.CLIENT_SIDE_ERROR);
                }
            });
            return true;
        }
        return this.tryFallbackModel(callback, reason);
    }

    private static String formatHttpFailureReason(int statusCode, @Nullable String body) {
        String detail = extractErrorDetail(body);
        if (StringUtils.isBlank(detail)) {
            return "HTTP " + statusCode;
        }
        return "HTTP %d: %s".formatted(statusCode, detail);
    }

    private static String extractErrorDetail(@Nullable String body) {
        if (StringUtils.isBlank(body)) {
            return StringUtils.EMPTY;
        }
        String trimmed = body.trim();
        try {
            JsonElement parsed = JsonParser.parseString(trimmed);
            if (parsed.isJsonObject()) {
                String extracted = extractErrorFromJsonObject(parsed.getAsJsonObject());
                if (StringUtils.isNotBlank(extracted)) {
                    return normalizeErrorText(extracted);
                }
            }
        } catch (Exception ignored) {
            // 非 JSON 响应体，退回纯文本提取
        }
        return normalizeErrorText(trimmed);
    }

    private static String extractErrorFromJsonObject(JsonObject obj) {
        if (obj.has("error") && !obj.get("error").isJsonNull()) {
            JsonElement errEl = obj.get("error");
            if (errEl.isJsonPrimitive()) {
                return errEl.getAsString();
            }
            if (errEl.isJsonObject()) {
                JsonObject errObj = errEl.getAsJsonObject();
                String message = getJsonString(errObj, "message");
                String code = getJsonString(errObj, "code");
                String type = getJsonString(errObj, "type");
                String rawDetail = extractMetadataRaw(errObj);

                StringBuilder sb = new StringBuilder();
                if (StringUtils.isNotBlank(code)) {
                    sb.append('[').append(code).append("] ");
                } else if (StringUtils.isNotBlank(type)) {
                    sb.append('[').append(type).append("] ");
                }
                if (StringUtils.isNotBlank(message)) {
                    sb.append(message);
                }
                if (StringUtils.isNotBlank(rawDetail)
                    && (StringUtils.isBlank(message) || !message.contains(rawDetail))) {
                    if (sb.length() > 0) {
                        sb.append(" - ");
                    }
                    sb.append(rawDetail);
                }
                if (sb.length() > 0) {
                    return sb.toString();
                }
            }
        }
        if (obj.has("detail") && !obj.get("detail").isJsonNull()) {
            JsonElement detailEl = obj.get("detail");
            if (detailEl.isJsonPrimitive()) {
                return detailEl.getAsString();
            }
            if (detailEl.isJsonArray()) {
                JsonArray arr = detailEl.getAsJsonArray();
                StringBuilder sb = new StringBuilder();
                for (JsonElement item : arr) {
                    if (item.isJsonObject()) {
                        JsonObject itemObj = item.getAsJsonObject();
                        String msg = getJsonString(itemObj, "msg");
                        if (StringUtils.isNotBlank(msg)) {
                            if (sb.length() > 0) {
                                sb.append("; ");
                            }
                            sb.append(msg);
                        }
                    } else if (item.isJsonPrimitive()) {
                        if (sb.length() > 0) {
                            sb.append("; ");
                        }
                        sb.append(item.getAsString());
                    }
                }
                if (sb.length() > 0) {
                    return sb.toString();
                }
            }
            if (detailEl.isJsonObject()) {
                String nested = extractErrorFromJsonObject(detailEl.getAsJsonObject());
                if (StringUtils.isNotBlank(nested)) {
                    return nested;
                }
            }
        }
        for (String key : new String[]{"message", "msg", "error_msg", "reason"}) {
            String val = getJsonString(obj, key);
            if (StringUtils.isNotBlank(val)) {
                return val;
            }
        }
        return StringUtils.EMPTY;
    }

    private static String extractMetadataRaw(JsonObject errObj) {
        if (!errObj.has("metadata") || !errObj.get("metadata").isJsonObject()) {
            return StringUtils.EMPTY;
        }
        JsonObject meta = errObj.getAsJsonObject("metadata");
        String provider = getJsonString(meta, "provider_name");
        String raw = getJsonString(meta, "raw");
        String inner = StringUtils.EMPTY;
        if (StringUtils.isNotBlank(raw)) {
            try {
                JsonElement parsedRaw = JsonParser.parseString(raw.trim());
                if (parsedRaw.isJsonObject()) {
                    inner = extractErrorFromJsonObject(parsedRaw.getAsJsonObject());
                }
            } catch (Exception ignored) {
            }
            if (StringUtils.isBlank(inner)) {
                inner = raw;
            }
        }
        if (StringUtils.isNotBlank(provider) && StringUtils.isNotBlank(inner)) {
            return provider + ": " + inner;
        }
        return StringUtils.isNotBlank(inner) ? inner : provider;
    }

    private static String getJsonString(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return StringUtils.EMPTY;
        }
        JsonElement el = obj.get(key);
        if (el.isJsonPrimitive()) {
            return el.getAsString();
        }
        return StringUtils.EMPTY;
    }

    private static String normalizeErrorText(String text) {
        String singleLine = MULTI_SPACE_PATTERN.matcher(
                CONTROL_WHITESPACE_PATTERN.matcher(text).replaceAll(" ")
        ).replaceAll(" ").trim();
        return StringUtils.abbreviate(singleLine, 180);
    }

    private boolean tryRetryOrFallback(LLMCallback callback, String reason) {
        EntityMaid maid = callback.getMaid();
        String safeReason = StringUtils.defaultString(reason, "unknown error");
        if (callback.canRetryCurrentAttempt() && maid != null && maid.level.getServer() != null) {
            callback.markRetriedCurrentAttempt();
            String currentModel = callback.resolveEffectiveModel(this.site, callback.getChatManager().getLLMModel());
            TouhouLittleMaid.LOGGER.warn("LLM request on {}/{} failed ({}); retrying in {}s",
                    this.site.id(), currentModel, safeReason, RETRY_DELAY_SECONDS);
            if (!callback.isSubagent()) {
                callback.refreshWaitingChatBubble(Component.translatable("ai.touhou_little_maid.chat.llm.retrying", safeReason)
                        .withStyle(ChatFormatting.GRAY));
            }
            var server = maid.level.getServer();
            CompletableFuture.delayedExecutor(RETRY_DELAY_SECONDS, TimeUnit.SECONDS).execute(() -> server.execute(() -> {
                if (this.shouldStopChat(maid)) {
                    callback.getChatManager().getHistorySummaryManager().stopHistorySummary();
                    callback.getChatManager().endChat();
                    return;
                }
                this.chat(callback);
            }));
            return true;
        }
        return this.tryFallbackModel(callback, safeReason + " after retry");
    }

    private boolean tryFallbackModel(LLMCallback callback, String reason) {
        if (!callback.allowGeneralFallback() || callback.isUsingFallback()) {
            return false;
        }
        MaidAIChatManager chatManager = callback.getChatManager();
        LLMSite fallbackSite = chatManager.getFallbackLLMSite();
        String fallbackModel = chatManager.getFallbackLLMModel();
        if (fallbackSite == null || StringUtils.isBlank(fallbackModel) || chatManager.isDeepSeekSecretKeyMissing(fallbackSite)) {
            return false;
        }
        String currentModel = callback.resolveEffectiveModel(this.site, chatManager.getLLMModel());
        if (fallbackSite.id().equals(this.site.id()) && fallbackModel.equals(currentModel)) {
            return false;
        }
        String safeSiteId = StringUtils.defaultString(this.site.id());
        String safeCurrentModel = StringUtils.defaultString(currentModel);
        String safeReason = StringUtils.defaultString(reason, "unknown error");
        String safeFallbackSiteId = StringUtils.defaultString(fallbackSite.id());
        String safeFallbackModel = StringUtils.defaultString(fallbackModel);
        TouhouLittleMaid.LOGGER.warn("LLM request on {}/{} failed ({}); falling back to {}/{}",
                safeSiteId, safeCurrentModel, safeReason, safeFallbackSiteId, safeFallbackModel);
        if (!callback.isSubagent()) {
            callback.refreshWaitingChatBubble(Component.translatable("ai.touhou_little_maid.chat.llm.fallback",
                    safeFallbackSiteId, safeFallbackModel).withStyle(ChatFormatting.GRAY));
        }
        if (callback.getMaid().getOwner() instanceof ServerPlayer owner) {
            owner.sendSystemMessage(Component.translatable(
                    "ai.touhou_little_maid.chat.llm.fallback_notice",
                    safeSiteId, safeCurrentModel, safeReason, safeFallbackSiteId, safeFallbackModel
            ).withStyle(ChatFormatting.YELLOW));
        }
        callback.activateFallback(fallbackModel);
        fallbackSite.client().chat(callback);
        return true;
    }

    private void disableStreamingAndRetry(LLMCallback callback, String reason) {
        String currentModel = callback.resolveEffectiveModel(this.site, callback.getChatManager().getLLMModel());
        String safeSiteId = StringUtils.defaultString(this.site.id());
        String safeCurrentModel = StringUtils.defaultString(currentModel);
        String safeReason = StringUtils.defaultString(reason, "unknown error");
        STREAMING_UNSUPPORTED.add(streamCacheKey(safeSiteId, safeCurrentModel));
        callback.disableStreamingForCurrentAttempt();
        TouhouLittleMaid.LOGGER.warn("LLM request on {}/{} rejected streaming ({}); retrying with streaming disabled",
                safeSiteId, safeCurrentModel, safeReason);
        if (!callback.isSubagent()) {
            callback.refreshWaitingChatBubble(Component.translatable("ai.touhou_little_maid.chat.llm.stream_fallback", safeReason)
                    .withStyle(ChatFormatting.GRAY));
        }
        if (callback.getMaid().getOwner() instanceof ServerPlayer owner) {
            owner.sendSystemMessage(Component.translatable(
                    "ai.touhou_little_maid.chat.llm.stream_fallback_notice",
                    safeSiteId, safeCurrentModel, safeReason
            ).withStyle(ChatFormatting.YELLOW));
        }
        this.chat(callback);
    }

    private void disableTemperatureAndRetry(LLMCallback callback, String reason) {
        String currentModel = callback.resolveEffectiveModel(this.site, callback.getChatManager().getLLMModel());
        String safeSiteId = StringUtils.defaultString(this.site.id());
        String safeCurrentModel = StringUtils.defaultString(currentModel);
        String safeReason = StringUtils.defaultString(reason, "unknown error");
        @Nullable Double rejectedTemp = callback.getLastRequestTemperature();
        @Nullable String rejectedCacheKey = callback.getLastTemperatureCacheKey();
        callback.disableTemperatureForCurrentAttempt(rejectedCacheKey);
        TouhouLittleMaid.LOGGER.warn("LLM endpoint {}/{} rejected temperature={} ({}); retrying without temperature",
                safeSiteId, safeCurrentModel, rejectedTemp, safeReason);
        EntityMaid maid = callback.getMaid();
        if (!callback.isSubagent() && maid != null && maid.getOwner() instanceof ServerPlayer owner) {
            owner.sendSystemMessage(Component.translatable(
                    "ai.touhou_little_maid.chat.llm.temperature_fallback_notice",
                    safeSiteId, safeCurrentModel, safeReason
            ).withStyle(ChatFormatting.YELLOW));
        }
        this.chat(callback);
    }

    private static String streamCacheKey(@Nullable String siteId, @Nullable String model) {
        return StringUtils.defaultString(siteId).toLowerCase(Locale.ROOT)
               + "\0"
               + StringUtils.defaultString(model).toLowerCase(Locale.ROOT);
    }

    static void clearOpenRouterNativeSearchCacheForTest() {
        OPENROUTER_NATIVE_SEARCH_UNSUPPORTED.clear();
    }

    static void clearTemperatureUnsupportedCacheForTest() {
        TEMPERATURE_UNSUPPORTED.clear();
    }
}