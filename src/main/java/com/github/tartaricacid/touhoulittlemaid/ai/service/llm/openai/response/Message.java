package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.google.gson.annotations.SerializedName;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.regex.Pattern;

public class Message {
    private static final Pattern THINK_BLOCK_PATTERN = Pattern.compile("<think>[\\s\\S]*?</think>");
    private static final Pattern UNCLOSED_THINK_PATTERN = Pattern.compile("<think>[\\s\\S]*$");
    @SerializedName("role")
    private String role;

    @SerializedName("content")
    private String content;

    /**
     * 部分模型（DeepSeek、Qwen 等）把思维链单独放在这个字段，而不是内联在 content 里
     */
    @SerializedName("reasoning_content")
    private String reasoningContent;

    @SerializedName("tool_calls")
    private List<ToolCall> toolCalls;

    @SerializedName("extra_content")
    @Nullable
    private JsonElement extraContent;

    @SerializedName("reasoning")
    @Nullable
    private JsonElement reasoning;

    @SerializedName("reasoning_details")
    @Nullable
    private JsonElement reasoningDetails;

    public String getRole() {
        return role;
    }

    @Nullable
    public String getContent() {
        // 部分模型因为会带思维链，需要剔除 <think> 标签内的内容（含前导空白及因 length 截断未闭合的标签）
        if (content == null) {
            return null;
        }
        String trimmed = content.stripLeading();
        if (trimmed.startsWith("<think>")) {
            String cleaned = THINK_BLOCK_PATTERN.matcher(trimmed).replaceAll("");
            if (cleaned.contains("<think>")) {
                cleaned = UNCLOSED_THINK_PATTERN.matcher(cleaned).replaceFirst("");
            }
            return cleaned.trim();
        }
        int strayCloseIdx = trimmed.lastIndexOf("</think>");
        if (strayCloseIdx >= 0 && !trimmed.substring(0, strayCloseIdx).contains("<think>")) {
            return trimmed.substring(strayCloseIdx + "</think>".length()).trim();
        }
        return content;
    }

    /**
     * 思维链内容：在多轮工具调用期间需原样回传给 DeepSeek / Kimi 等思考模型，回复为空时也用于诊断
     */
    @Nullable
    public String getReasoningContent() {
        return reasoningContent;
    }

    @Nullable
    public JsonElement getExtraContent() {
        return extraContent;
    }

    @Nullable
    public JsonElement getReasoningDetails() {
        return isNonEmptyJson(this.reasoningDetails) ? this.reasoningDetails : null;
    }

    public boolean hasReasoningOutput() {
        return StringUtils.isNotBlank(this.reasoningContent)
               || isNonEmptyJson(this.reasoning)
               || isNonEmptyJson(this.reasoningDetails);
    }

    private static boolean isNonEmptyJson(@Nullable JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return false;
        }
        if (element.isJsonPrimitive()) {
            JsonPrimitive primitive = element.getAsJsonPrimitive();
            return !primitive.isString() || StringUtils.isNotBlank(primitive.getAsString());
        }
        if (element.isJsonArray()) {
            return element.getAsJsonArray().size() > 0;
        }
        if (element.isJsonObject()) {
            return element.getAsJsonObject().size() > 0;
        }
        return true;
    }

    public boolean hasToolCall() {
        return this.toolCalls != null && !this.toolCalls.isEmpty();
    }

    public List<ToolCall> getToolCalls() {
        return toolCalls;
    }
}