package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.Role;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ToolCall;
import com.google.gson.annotations.SerializedName;
import com.google.gson.JsonElement;

import javax.annotation.Nullable;
import java.util.List;

public class ChatMessage {
    @SerializedName("role")
    private String role;

    @SerializedName("content")
    private String content;

    @SerializedName("tool_calls")
    @Nullable
    private List<ToolCall> toolCalls = null;

    @SerializedName("tool_call_id")
    @Nullable
    private String toolCallId = null;

    @SerializedName("reasoning_content")
    @Nullable
    private String reasoningContent = null;

    // Added to preserve Gemini 3.1+ reasoning state (thought_signature)
    // Sometimes Gemini attaches the signature directly to the assistant message.
    @SerializedName("extra_content")
    @Nullable
    private JsonElement extraContent = null;

    // Added for OpenRouter Gemini reasoning blocks and thought_signature round-tripping
    @SerializedName("reasoning_details")
    @Nullable
    private JsonElement reasoningDetails = null;

    private ChatMessage(String role, String content) {
        this.role = role;
        this.content = content;
    }

    public String getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    @Nullable
    public String getReasoningContent() {
        return reasoningContent;
    }

    public void setReasoningContent(@Nullable String reasoningContent) {
        this.reasoningContent = reasoningContent;
    }

    public JsonElement getExtraContent() {
        return extraContent;
    }

    public void setExtraContent(JsonElement extraContent) {
        this.extraContent = extraContent;
    }

    @Nullable
    public JsonElement getReasoningDetails() {
        return reasoningDetails;
    }

    public void setReasoningDetails(@Nullable JsonElement reasoningDetails) {
        this.reasoningDetails = reasoningDetails;
    }

    public static ChatMessage systemChat(String content) {
        return new ChatMessage(Role.SYSTEM.getId(), content);
    }

    public static ChatMessage userChat(String content) {
        return new ChatMessage(Role.USER.getId(), content);
    }

    public static ChatMessage assistantChat(String content) {
        return new ChatMessage(Role.ASSISTANT.getId(), content);
    }

    public static ChatMessage developerChat(String content) {
        return new ChatMessage(Role.DEVELOPER.getId(), content);
    }

    public static ChatMessage assistantChat(String content, List<ToolCall> toolCalls) {
        ChatMessage chatMessage = new ChatMessage(Role.ASSISTANT.getId(), content);
        chatMessage.toolCalls = toolCalls;
        return chatMessage;
    }

    public static ChatMessage assistantChat(String content, @Nullable List<ToolCall> toolCalls,
                                            @Nullable String reasoningContent, @Nullable JsonElement extraContent) {
        return assistantChat(content, toolCalls, reasoningContent, extraContent, null);
    }

    public static ChatMessage assistantChat(String content, @Nullable List<ToolCall> toolCalls,
                                            @Nullable String reasoningContent, @Nullable JsonElement extraContent,
                                            @Nullable JsonElement reasoningDetails) {
        ChatMessage chatMessage = new ChatMessage(Role.ASSISTANT.getId(), content);
        if (toolCalls != null && !toolCalls.isEmpty()) {
            chatMessage.toolCalls = toolCalls;
        }
        chatMessage.reasoningContent = reasoningContent;
        chatMessage.extraContent = extraContent;
        chatMessage.reasoningDetails = reasoningDetails;
        return chatMessage;
    }

    public static ChatMessage toolChat(String content, String toolCallId) {
        ChatMessage chatMessage = new ChatMessage(Role.TOOL.getId(), content);
        chatMessage.toolCallId = toolCallId;
        return chatMessage;
    }
}