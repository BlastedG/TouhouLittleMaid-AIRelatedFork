package com.github.tartaricacid.touhoulittlemaid.ai.service.llm;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.site.AvailableSites;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAIClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAISite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.OpenAIStreamingHttp;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.ReasoningEffort;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.ClientLLMProgressPacket;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.ClientLLMResponsePacket;
import com.google.common.base.Utf8;
import com.google.common.net.HttpHeaders;
import com.google.common.net.MediaType;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.util.GsonHelper;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.PacketDistributor;
import org.apache.commons.lang3.StringUtils;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;

/**
 * 客户端侧执行器：代替服务端向运行在玩家本机的服务（如 Player2）发起请求。
 * <p>
 * 只做传输。响应体原样回传，由服务端解析——这样工具调用、历史写入与 token 统计
 * 仍然完全由服务端掌控，客户端不参与任何决策。
 */
@OnlyIn(Dist.CLIENT)
public final class ClientSideLLMExecutor {
    /**
     * 本机服务的请求超时。服务端的等待上限比这里更长，
     * 以便客户端先回传具体的失败原因，而不是让服务端先放弃。
     */
    private static final Duration TIMEOUT = Duration.ofSeconds(600);

    private ClientSideLLMExecutor() {
    }

    public static void execute(UUID requestId, String siteId, String body, boolean allowTemperature) {
        LLMSite site = AvailableSites.getLLMSite(siteId);
        if (site != null && !site.clientSide()) {
            TouhouLittleMaid.LOGGER.warn("Refused non-client-side LLM site on client: {}", siteId);
            reply(new ClientLLMResponsePacket(requestId, 0, null,
                    "Refused non-client-side LLM site on client: " + siteId));
            return;
        }
        if (!(site instanceof LLMOpenAISite openAISite) || !openAISite.enabled()) {
            // 玩家本机没有这个站点：明确告知，否则只会表现为女仆毫无反应
            reply(new ClientLLMResponsePacket(requestId, 0, null, """
                    This AI provider (%s) runs on the player's own computer, but your game has no \
                    enabled configuration for it. Add it in the maid AI settings on your own client.""".formatted(siteId)));
            return;
        }

        PreparedRequestBody prepared = prepareRequestBody(openAISite, body, allowTemperature);
        String effectiveBody = prepared.body();
        boolean streaming = prepared.streaming();

        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.JSON_UTF_8.toString())
                    .POST(HttpRequest.BodyPublishers.ofString(effectiveBody))
                    .uri(URI.create(openAISite.url()));
            if (streaming) {
                builder.header(HttpHeaders.ACCEPT, "text/event-stream");
            } else {
                builder.timeout(TIMEOUT);
            }
            String apiKey = openAISite.secretKey();
            if (StringUtils.isNotBlank(apiKey)) {
                builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
            }
            openAISite.headers().forEach(builder::header);
            request = builder.build();
        } catch (Throwable t) {
            reply(new ClientLLMResponsePacket(requestId, 0, null,
                    "Failed to build a request for %s: %s".formatted(siteId, t.getMessage())));
            return;
        }

        if (streaming) {
            boolean showPreview = AIConfig.isLLMShowReasoningPreview();
            OpenAIStreamingHttp.StreamListener listener = new OpenAIStreamingHttp.StreamListener() {
                @Override
                public void onReasoningSnippet(String snippet) {
                    sendProgress(requestId, snippet);
                }

                @Override
                public void onHeartbeat() {
                    sendProgress(requestId, "");
                }
            };
            OpenAIStreamingHttp.sendAsync(
                    LLMSite.LLM_HTTP_CLIENT,
                    request,
                    OpenAIStreamingHttp.DEFAULT_IDLE_TIMEOUT,
                    OpenAIStreamingHttp.MAX_TOTAL_DURATION,
                    showPreview,
                    listener,
                    () -> Minecraft.getInstance().player == null
            ).whenComplete((result, throwable) -> {
                if (throwable != null) {
                    Throwable cause = throwable instanceof CompletionException && throwable.getCause() != null
                            ? throwable.getCause()
                            : throwable;
                    if (cause instanceof CancellationException) {
                        return;
                    }
                    String errorMsg = StringUtils.isNotBlank(cause.getMessage())
                            ? cause.getMessage()
                            : cause.getClass().getSimpleName();
                    reply(new ClientLLMResponsePacket(requestId, 0, null,
                            "Request to %s failed: %s".formatted(siteId, errorMsg)));
                    return;
                }
                if (result.wasSse()
                    && !result.sawDataChunk()
                    && result.statusCode() >= 200
                    && result.statusCode() < 300) {
                    reply(new ClientLLMResponsePacket(requestId, 200, "", null));
                    return;
                }
                String responseBody = result.body();
                if (responseBody != null
                    && Utf8.encodedLength(responseBody) > ClientLLMResponsePacket.MAX_BODY_BYTES) {
                    reply(new ClientLLMResponsePacket(requestId, 0, null,
                            "The response from %s was too large to send back to the server".formatted(siteId)));
                    return;
                }
                reply(new ClientLLMResponsePacket(requestId, result.statusCode(), responseBody, null));
            });
            return;
        }

        LLMSite.LLM_HTTP_CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .whenComplete((response, throwable) -> {
                    if (throwable != null) {
                        reply(new ClientLLMResponsePacket(requestId, 0, null,
                                "Request to %s failed: %s".formatted(siteId, throwable.getMessage())));
                        return;
                    }
                    String responseBody = response.body();
                    // 超出上限就无法回传，用错误信息代替，避免编码阶段抛异常
                    if (responseBody != null
                        && Utf8.encodedLength(responseBody) > ClientLLMResponsePacket.MAX_BODY_BYTES) {
                        reply(new ClientLLMResponsePacket(requestId, 0, null,
                                "The response from %s was too large to send back to the server".formatted(siteId)));
                        return;
                    }
                    reply(new ClientLLMResponsePacket(requestId, response.statusCode(), responseBody, null));
                });
    }

    record PreparedRequestBody(String body, boolean streaming) {
    }

    /**
     * 仅解析一次请求体 JSON：同时读取 stream 标志并按客户端本地配置补齐 Reasoning 与 Temperature 参数。
     * <p>
     * 客户端侧站点的模型列表、Reasoning 开关与温度覆盖保存在玩家本地（{@code saveLocalLLMSite}），
     * 专用服务端构建请求体时可能看不到玩家在本地对这些属性的修改。
     */
    static PreparedRequestBody prepareRequestBody(LLMOpenAISite openAISite, String body, boolean allowTemperature) {
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (!parsed.isJsonObject()) {
                return new PreparedRequestBody(body, false);
            }
            JsonObject json = parsed.getAsJsonObject();
            boolean streaming = GsonHelper.getAsBoolean(json, "stream", false);
            String model = GsonHelper.getAsString(json, "model", StringUtils.EMPTY);
            boolean modified = false;

            if (openAISite.isReasoningModel(model)
                && !json.has("reasoning_effort")
                && !json.has("reasoning")
                && !json.has("thinking")) {
                ReasoningEffort effort = AIConfig.getReasoningEffort();
                if (effort != null && effort != ReasoningEffort.OMIT) {
                    if (openAISite.hasThinkingField()) {
                        JsonObject thinking = new JsonObject();
                        thinking.addProperty("type", effort == ReasoningEffort.NONE ? "disabled" : "enabled");
                        json.add("thinking", thinking);
                    } else if (openAISite.usesReasoningObject()) {
                        JsonObject reasoning = new JsonObject();
                        reasoning.addProperty("effort", effort.wire());
                        json.add("reasoning", reasoning);
                    } else {
                        json.addProperty("reasoning_effort", effort.wire());
                    }
                    modified = true;
                }
            }

            if (!allowTemperature) {
                if (json.has("temperature")) {
                    json.remove("temperature");
                    modified = true;
                }
            } else {
                Double localTemp = openAISite.getModelTemperature(model);
                if (localTemp != null) {
                    if (localTemp < AIConfig.TEMPERATURE_MIN) {
                        if (json.has("temperature")) {
                            json.remove("temperature");
                            modified = true;
                        }
                    } else {
                        json.addProperty("temperature", LLMOpenAIClient.normalizeTemperature(localTemp));
                        modified = true;
                    }
                }
            }

            return new PreparedRequestBody(modified ? LLMClient.GSON.toJson(json) : body, streaming);
        } catch (Exception ignored) {
            return new PreparedRequestBody(body, false);
        }
    }

    private static void sendProgress(UUID requestId, String snippet) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> {
            if (minecraft.getConnection() != null) {
                PacketDistributor.sendToServer(new ClientLLMProgressPacket(requestId, snippet));
            }
        });
    }

    private static void reply(ClientLLMResponsePacket packet) {
        // 回调可能落在 HTTP 线程上，发送数据包需要回到客户端主线程
        Minecraft.getInstance().execute(() -> {
            if (Minecraft.getInstance().getConnection() != null) {
                PacketDistributor.sendToServer(packet);
            }
        });
    }
}