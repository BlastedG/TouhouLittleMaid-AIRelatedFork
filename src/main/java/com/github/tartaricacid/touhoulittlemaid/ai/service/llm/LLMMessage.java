package com.github.tartaricacid.touhoulittlemaid.ai.service.llm;


import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ToolCall;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.base.Utf8;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;

/**
 * 大语言模型消息
 *
 * @param role             消息角色
 * @param message          消息内容
 * @param gameTime         游戏时间，目前暂时没有用途
 * @param reasoningContent 当轮工具调用中模型返回的思维链（仅内存态，不写入 NBT）
 * @param extraContent     当轮工具调用中模型返回的附加签名信息（仅内存态，不写入 NBT）
 * @param reasoningDetails OpenRouter 返回的推理细节块（含加密签名，工具调用时持久化并在往返中透传）
 */
public record LLMMessage(Role role, String message, long gameTime, @Nullable List<ToolCall> toolCalls,
                         @Nullable String toolCallId, @Nullable String reasoningContent,
                         @Nullable JsonElement extraContent, @Nullable JsonElement reasoningDetails) {
    private static final int MAX_PERSISTED_REASONING_DETAILS_BYTES = 32_768;

    /**
     * OpenRouter reasoning_details 需要经 NBT 往返，故以 JSON 字符串形式存储
     */
    private static final Codec<JsonElement> REASONING_DETAILS_CODEC = Codec.STRING.xmap(
            LLMMessage::parseReasoningDetails,
            JsonElement::toString);

    public static Codec<LLMMessage> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Role.CODEC.fieldOf("role").forGetter(LLMMessage::role),
            Codec.STRING.optionalFieldOf("message").forGetter(s -> Optional.ofNullable(s.message)),
            Codec.LONG.fieldOf("game_time").forGetter(LLMMessage::gameTime),
            ToolCall.CODEC.listOf().optionalFieldOf("tool_calls").forGetter(s -> Optional.ofNullable(s.toolCalls)),
            Codec.STRING.optionalFieldOf("tool_call_id").forGetter(s -> Optional.ofNullable(s.toolCallId)),
            REASONING_DETAILS_CODEC.optionalFieldOf("reasoning_details").forGetter(s -> Optional.ofNullable(normalizeReasoningDetails(s.reasoningDetails)))
    ).apply(instance, (role, message, gameTime, toolCalls, toolCallId, reasoningDetails)
            -> new LLMMessage(role, message.orElse(StringUtils.EMPTY), gameTime, toolCalls.orElse(null),
            toolCallId.orElse(null), null, null, normalizeReasoningDetails(reasoningDetails.orElse(null)))));

    public LLMMessage(Role role, String message, long gameTime) {
        this(role, message, gameTime, null, null, null, null, null);
    }

    public LLMMessage(Role role, String message, long gameTime, @Nullable List<ToolCall> toolCalls,
                      @Nullable String toolCallId) {
        this(role, message, gameTime, toolCalls, toolCallId, null, null, null);
    }

    public LLMMessage(Role role, String message, long gameTime, @Nullable List<ToolCall> toolCalls,
                      @Nullable String toolCallId, @Nullable String reasoningContent,
                      @Nullable JsonElement extraContent) {
        this(role, message, gameTime, toolCalls, toolCallId, reasoningContent, extraContent, null);
    }

    public static LLMMessage userChat(EntityMaid maid, String message) {
        long time = maid.level.getGameTime();
        return new LLMMessage(Role.USER, message, time, null, null);
    }

    public static LLMMessage assistantChat(EntityMaid maid, String message) {
        long time = maid.level.getGameTime();
        return new LLMMessage(Role.ASSISTANT, message, time, null, null);
    }

    public static LLMMessage assistantChat(EntityMaid maid, String message, List<ToolCall> toolCalls) {
        long time = maid.level.getGameTime();
        return new LLMMessage(Role.ASSISTANT, message, time, toolCalls, null);
    }

    public static LLMMessage assistantChat(EntityMaid maid, String message, List<ToolCall> toolCalls,
                                           @Nullable JsonElement reasoningDetails) {
        long time = maid.level.getGameTime();
        return new LLMMessage(Role.ASSISTANT, message, time, toolCalls, null, null, null,
                sanitizePersistedReasoningDetails(reasoningDetails));
    }

    public static LLMMessage assistantChat(EntityMaid maid, @Nullable String message, @Nullable List<ToolCall> toolCalls,
                                           @Nullable String reasoningContent, @Nullable JsonElement extraContent) {
        return assistantChat(maid, message, toolCalls, reasoningContent, extraContent, null);
    }

    public static LLMMessage assistantChat(EntityMaid maid, @Nullable String message, @Nullable List<ToolCall> toolCalls,
                                           @Nullable String reasoningContent, @Nullable JsonElement extraContent,
                                           @Nullable JsonElement reasoningDetails) {
        long time = maid.level.getGameTime();
        return new LLMMessage(Role.ASSISTANT, message, time, toolCalls, null, reasoningContent, extraContent,
                normalizeReasoningDetails(reasoningDetails));
    }

    public static LLMMessage systemChat(EntityMaid maid, String message) {
        long time = maid.level.getGameTime();
        return new LLMMessage(Role.SYSTEM, message, time, null, null);
    }

    public static LLMMessage toolChat(EntityMaid maid, String message, String toolCallId) {
        long time = maid.level.getGameTime();
        return new LLMMessage(Role.TOOL, message, time, null, toolCallId);
    }

    private static JsonElement parseReasoningDetails(String raw) {
        try {
            return JsonParser.parseString(raw);
        } catch (JsonSyntaxException e) {
            return JsonNull.INSTANCE;
        }
    }

    @Nullable
    private static JsonElement normalizeReasoningDetails(@Nullable JsonElement raw) {
        if (raw == null || raw.isJsonNull()) {
            return null;
        }
        if (raw.isJsonArray() && raw.getAsJsonArray().size() == 0) {
            return null;
        }
        return raw;
    }

    @Nullable
    public static JsonElement sanitizePersistedReasoningDetails(@Nullable JsonElement raw) {
        JsonElement normalized = normalizeReasoningDetails(raw);
        if (normalized == null) {
            return null;
        }
        if (Utf8.encodedLength(normalized.toString()) <= MAX_PERSISTED_REASONING_DETAILS_BYTES) {
            return normalized;
        }
        if (normalized.isJsonArray()) {
            JsonArray encryptedOnly = new JsonArray();
            for (JsonElement element : normalized.getAsJsonArray()) {
                if (element.isJsonObject()) {
                    JsonObject obj = element.getAsJsonObject();
                    JsonElement type = obj.get("type");
                    if (type != null && type.isJsonPrimitive() && type.getAsJsonPrimitive().isString()
                        && "reasoning.encrypted".equals(type.getAsString())) {
                        encryptedOnly.add(obj);
                    }
                }
            }
            if (encryptedOnly.size() > 0
                && Utf8.encodedLength(encryptedOnly.toString()) <= MAX_PERSISTED_REASONING_DETAILS_BYTES) {
                return encryptedOnly;
            }
        }
        return null;
    }
}